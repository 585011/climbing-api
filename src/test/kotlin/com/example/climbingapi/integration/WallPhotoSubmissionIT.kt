package com.example.climbingapi.integration

import com.example.climbingapi.service.StorageService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpMethod
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

@Import(WallPhotoSubmissionIT.InMemoryStorageConfig::class)
class WallPhotoSubmissionIT : IntegrationTestBase() {

    /** Keeps the bytes, so approving can read the submitted photo back, and deletes can be checked. */
    class InMemoryStorage : StorageService {
        val objects = ConcurrentHashMap<String, ByteArray>()
        override fun upload(bytes: ByteArray, contentType: String, prefix: String): String =
            "$prefix/${UUID.randomUUID()}.jpg".also { objects[it] = bytes }
        override fun delete(key: String) { objects.remove(key) }
        override fun presignGet(key: String): String = "https://fake-r2.local/$key?signed=true"
        override fun get(key: String): ByteArray = objects[key] ?: error("No object $key")
    }

    @TestConfiguration
    class InMemoryStorageConfig {
        @Bean
        @Primary
        fun inMemoryStorage(): InMemoryStorage = InMemoryStorage()
    }

    @Autowired lateinit var storage: InMemoryStorage

    private val climber = testJwt(sub = "auth0|kari", email = "kari@example.com")
    private val otherClimber = testJwt(sub = "auth0|ola", email = "ola@example.com")
    private val admin = adminJwt()
    private var cragWallId = 0
    private var gymWallId = 0

    @BeforeEach
    fun setup() {
        storage.objects.clear()
        postJson("/api/users/me", """{"displayName":"Admin","email":"test@example.com"}""", admin)
        postJson("/api/users/me", """{"displayName":"Kari","email":"kari@example.com"}""", climber)
        postJson("/api/users/me", """{"displayName":"Ola","email":"ola@example.com"}""", otherClimber)
        val crag = extractId(postJson("/api/climbing-areas", """{"name":"Fjellsiden"}"""))
        val gym = extractId(postJson("/api/climbing-areas", """{"name":"Klatrehallen","type":"gym"}"""))
        cragWallId = extractId(postJson("/api/walls", """{"areaId":$crag,"name":"Hovedveggen"}"""))
        gymWallId = extractId(postJson("/api/walls", """{"areaId":$gym,"name":"Buldre"}"""))
    }

    private fun jpeg(): ByteArray {
        val image = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    private fun submit(
        wallId: Int = cragWallId,
        who: RequestPostProcessor = climber,
        rightsConfirmed: String? = "true",
        file: MockMultipartFile = MockMultipartFile("image", "wall.jpg", "image/jpeg", jpeg())
    ): ResultActions {
        val request = multipart("/api/walls/$wallId/photo-submissions").file(file).with(who)
        rightsConfirmed?.let { request.param("rightsConfirmed", it) }
        return mockMvc.perform(request)
    }

    private fun submittedId(): Int = extractId(
        submit().andExpect(status().isCreated).andReturn().response.contentAsString
    )

    @Test
    fun `a climber sends in a photo and it waits, unseen on the wall`() {
        submit()
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("pending"))
            .andExpect(jsonPath("$.wallName").value("Hovedveggen"))
            .andExpect(jsonPath("$.areaName").value("Fjellsiden"))
            .andExpect(jsonPath("$.submittedBy.displayName").value("Kari"))
            .andExpect(jsonPath("$.photoUrl", containsString("/submissions/")))

        mockMvc.perform(get("/api/walls/$cragWallId").with(climber))
            .andExpect(jsonPath("$.imageUrl").value(nullValue()))
            .andExpect(jsonPath("$.imageCredit").value(nullValue()))
        assertTrue(storage.objects.keys.all { it.startsWith("submissions/") })
    }

    @Test
    fun `the climber must confirm the rights`() {
        submit(rightsConfirmed = null).andExpect(status().isBadRequest)
        submit(rightsConfirmed = "false").andExpect(status().isBadRequest)
        assertTrue(storage.objects.isEmpty())
    }

    @Test
    fun `gym walls take no photo submissions`() {
        submit(wallId = gymWallId).andExpect(status().isBadRequest)
    }

    @Test
    fun `unknown wall is a 404`() {
        submit(wallId = 9999).andExpect(status().isNotFound)
    }

    @Test
    fun `WebP is refused because it can't be re-encoded without metadata`() {
        submit(file = MockMultipartFile("image", "wall.webp", "image/webp", byteArrayOf(1, 2, 3)))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `one waiting photo per climber per wall`() {
        submittedId()
        submit().andExpect(status().isConflict)
            .andExpect(jsonPath("$.message", containsString("already have a photo of this wall")))
        assertEquals(1, storage.objects.size)
        // Someone else can still send one in.
        submit(who = otherClimber).andExpect(status().isCreated)
    }

    @Test
    fun `the queue is admin only`() {
        submittedId()
        mockMvc.perform(get("/api/photo-submissions").with(climber)).andExpect(status().isForbidden)
        mockMvc.perform(get("/api/photo-submissions").with(admin))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].submittedBy.displayName").value("Kari"))
    }

    @Test
    fun `climbers can't review`() {
        val id = submittedId()
        mockMvc.perform(post("/api/photo-submissions/$id/approve").with(climber)).andExpect(status().isForbidden)
        mockMvc.perform(post("/api/photo-submissions/$id/reject").with(climber)).andExpect(status().isForbidden)
    }

    @Test
    fun `approving makes it the wall's picture, credited to the climber`() {
        val id = submittedId()
        val submissionKey = storage.objects.keys.single()

        mockMvc.perform(post("/api/photo-submissions/$id/approve").with(admin))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(cragWallId))
            .andExpect(jsonPath("$.imageUrl", containsString("/walls/")))
            .andExpect(jsonPath("$.thumbnailUrl", containsString("/walls/")))
            .andExpect(jsonPath("$.imageCredit").value("Kari"))

        assertFalse(storage.objects.containsKey(submissionKey))
        assertEquals(3, storage.objects.keys.count { it.startsWith("walls/") })
        mockMvc.perform(get("/api/photo-submissions/mine").with(climber))
            .andExpect(jsonPath("$[0].status").value("approved"))
            .andExpect(jsonPath("$[0].photoUrl").value(nullValue()))
        mockMvc.perform(post("/api/photo-submissions/$id/approve").with(admin)).andExpect(status().isConflict)
        mockMvc.perform(get("/api/photo-submissions").with(admin)).andExpect(jsonPath("$.total").value(0))
    }

    @Test
    fun `an admin's own upload clears the credit`() {
        mockMvc.perform(post("/api/photo-submissions/${submittedId()}/approve").with(admin))
        mockMvc.perform(
            multipart(HttpMethod.PUT, "/api/walls/$cragWallId/image")
                .file(MockMultipartFile("image", "own.jpg", "image/jpeg", jpeg()))
                .with(admin)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.imageCredit").value(nullValue()))
    }

    @Test
    fun `rejecting deletes the photo and leaves the wall alone`() {
        val id = submittedId()
        mockMvc.perform(post("/api/photo-submissions/$id/reject").with(admin))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("rejected"))
            .andExpect(jsonPath("$.photoUrl").value(nullValue()))
        assertTrue(storage.objects.isEmpty())
        mockMvc.perform(get("/api/walls/$cragWallId").with(climber))
            .andExpect(jsonPath("$.imageUrl").value(nullValue()))
        // After a rejection the climber may try again.
        submit().andExpect(status().isCreated)
    }

    @Test
    fun `a climber can withdraw their own waiting photo, not someone else's`() {
        val id = submittedId()
        mockMvc.perform(delete("/api/photo-submissions/$id").with(otherClimber)).andExpect(status().isNotFound)
        mockMvc.perform(delete("/api/photo-submissions/$id").with(climber)).andExpect(status().isNoContent)
        assertTrue(storage.objects.isEmpty())
        mockMvc.perform(get("/api/photo-submissions/mine").with(climber)).andExpect(jsonPath("$.length()").value(0))
    }

    @Test
    fun `a reviewed photo can't be withdrawn`() {
        val id = submittedId()
        mockMvc.perform(post("/api/photo-submissions/$id/reject").with(admin))
        mockMvc.perform(delete("/api/photo-submissions/$id").with(climber)).andExpect(status().isConflict)
    }
}
