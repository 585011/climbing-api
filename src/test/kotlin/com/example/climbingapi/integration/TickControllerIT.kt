package com.example.climbingapi.integration

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@Import(WallControllerIT.FakeStorageConfig::class)
class TickControllerIT : IntegrationTestBase() {

    private var userId = 0
    private var routeId = 0

    @BeforeEach
    fun setup() {
        userId = extractId(postJson("/api/users/me", """{"displayName":"Alex","email":"test@example.com"}"""))
        val areaId = extractId(postJson("/api/climbing-areas", """{"name":"Test Area"}"""))
        val wallId = extractId(postJson("/api/walls", """{"areaId":$areaId,"name":"Test Wall"}"""))
        routeId = extractId(postJson("/api/routes", """{"wallId":$wallId,"name":"Test Route"}"""))
    }

    private fun ticksUrl(uid: Int = userId) = "/api/users/$uid/ticks"

    @Test
    fun `POST tick returns 201 with Location header`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"style":"onsight","rating":4}""")
        )
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", org.hamcrest.Matchers.containsString("/api/users/$userId/ticks/")))
            .andExpect(jsonPath("$.userId").value(userId))
            .andExpect(jsonPath("$.routeId").value(routeId))
            .andExpect(jsonPath("$.style").value("onsight"))
            .andExpect(jsonPath("$.rating").value(4))
    }

    @Test
    fun `POST tick without JWT returns 401`() {
        mockMvc.perform(
            post(ticksUrl()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId}""")
        )
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `POST tick with different user returns 403`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt(sub = "google-oauth2|other-999")).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId}""")
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `POST tick with routeId zero returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":0}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST tick with non-existent routeId returns 404`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":9999}""")
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"))
    }

    @Test
    fun `POST tick for non-existent user returns 404`() {
        mockMvc.perform(
            post(ticksUrl(9999)).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId}""")
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"))
    }

    @Test
    fun `POST duplicate tick returns 409`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId}""")
        )
            .andExpect(status().isConflict)
    }

    @Test
    fun `GET tick by id returns 200`() {
        postJson(ticksUrl(), """{"routeId":$routeId,"style":"flash"}""")

        mockMvc.perform(get("${ticksUrl()}/1").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.style").value("flash"))
    }

    @Test
    fun `GET tick by unknown id returns 404`() {
        mockMvc.perform(get("${ticksUrl()}/999").with(testJwt()))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"))
    }

    @Test
    fun `GET tick with different user returns 403`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(get("${ticksUrl()}/1").with(testJwt(sub = "google-oauth2|other-999")))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `GET ticks for unknown user returns 404`() {
        mockMvc.perform(get("${ticksUrl(9999)}/1").with(testJwt()))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `PUT tick returns updated tick`() {
        postJson(ticksUrl(), """{"routeId":$routeId,"style":"onsight","rating":3}""")

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"style":"redpoint","rating":5,"personalNote":"Finally!"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.style").value("redpoint"))
            .andExpect(jsonPath("$.rating").value(5))
            .andExpect(jsonPath("$.personalNote").value("Finally!"))
    }

    @Test
    fun `PUT tick with rating above max returns 400`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"rating":6}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `DELETE tick returns 204`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(delete("${ticksUrl()}/1").with(testJwt()))
            .andExpect(status().isNoContent)
    }

    @Test
    fun `DELETE tick with unknown id returns 404`() {
        mockMvc.perform(delete("${ticksUrl()}/999").with(testJwt()))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `GET user ticks returns paged response`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(get(ticksUrl()).with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].routeId").value(routeId))
    }

    @Test
    fun `POST tick with invalid style returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"style":"invalid-style"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST tick with control character in personalNote returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"personalNote":"bad\u0000note"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST tick with personalNote of 500 chars succeeds and persists full note`() {
        val maxNote = "a".repeat(500)
        val json = mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"personalNote":"$maxNote"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.personalNote").value(maxNote))
            .andReturn().response.contentAsString
        val tickId = extractId(json)

        mockMvc.perform(get("${ticksUrl()}/$tickId").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.personalNote").value(maxNote))
    }

    @Test
    fun `PUT tick with personalNote of 500 chars succeeds and persists full note`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")
        val maxNote = "b".repeat(500)

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"personalNote":"$maxNote"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.personalNote").value(maxNote))
    }

    @Test
    fun `POST tick with personalNote over 500 chars returns 400`() {
        val longNote = "a".repeat(501)
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"personalNote":"$longNote"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `PUT tick with personalNote over 500 chars returns 400`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")
        val longNote = "a".repeat(501)

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"personalNote":"$longNote"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `PUT tick with control character in personalNote returns 400`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"personalNote":"bad\u0007note"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST and PUT tick accept smart punctuation, grades, symbols, and emojis in personalNote`() {
        val note = "Don’t miss the “crux” on ÆØÅæøå: 6+/7- (6b+) left/right & 20° 🧗‍♂️🔥\nLine 2"
        val body = objectMapper.writeValueAsString(mapOf("routeId" to routeId, "personalNote" to note))
        val json = mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON).content(body)
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.personalNote").value(note))
            .andReturn().response.contentAsString
        val tickId = extractId(json)

        val updatedNote = "“Sent” it! 7a/7a+ — don’t skip clip #3; feels 15° overhang 💪"
        val updateBody = objectMapper.writeValueAsString(mapOf("personalNote" to updatedNote))
        mockMvc.perform(
            put("${ticksUrl()}/$tickId").with(testJwt()).contentType(MediaType.APPLICATION_JSON).content(updateBody)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.personalNote").value(updatedNote))
    }

    @Test
    fun `POST and PUT tick accept top-rope style and expose it in feed and activity`() {
        val json = mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"style":"Top-Rope"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.style").value("top-rope"))
            .andReturn().response.contentAsString
        val tickId = extractId(json)
        val activityId = objectMapper.readTree(json).get("activityId").asInt()

        mockMvc.perform(get("/api/feed").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].id").value(activityId))
            .andExpect(jsonPath("$.data[0].ticks[0].style").value("top-rope"))

        mockMvc.perform(get("/api/activities/$activityId").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.ticks[0].style").value("top-rope"))

        mockMvc.perform(
            put("${ticksUrl()}/$tickId").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"style":"top-rope","rating":4}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.style").value("top-rope"))
    }

    @Test
    fun `POST tick with free solo style returns 201`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"style":"free solo"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.style").value("free solo"))
    }

    @Test
    fun `POST tick with capitalized style is normalized to lowercase`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"style":"Free Solo"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.style").value("free solo"))
    }

    @Test
    fun `POST tick with Norwegian characters in personalNote returns 201`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"personalNote":"Rå økt på Ærfuglveggen"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.personalNote").value("Rå økt på Ærfuglveggen"))
    }

    @Test
    fun `PUT tick with Norwegian characters in personalNote returns 200`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""")

        mockMvc.perform(
            put("${ticksUrl()}/1").with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"personalNote":"Løs stein øverst, sjekk før du går"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.personalNote").value("Løs stein øverst, sjekk før du går"))
    }

    private fun gymWall(): Int {
        val gymId = extractId(postJson("/api/climbing-areas", """{"name":"BKS Laksevåg","type":"gym"}"""))
        return extractId(postJson("/api/walls", """{"areaId":$gymId,"name":"Buldring"}"""))
    }

    @Test
    fun `POST tick with newRoute on gym wall creates route and tick`() {
        val gymWallId = gymWall()
        val json = mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"style":"flash","newRoute":{"wallId":$gymWallId,"grade":"6B","style":"boulder","holdColor":"Gul"}}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.style").value("flash"))
            .andReturn().response.contentAsString
        val newRouteId = objectMapper.readTree(json).get("routeId").asInt()

        mockMvc.perform(get("/api/routes/$newRouteId").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.wallId").value(gymWallId))
            .andExpect(jsonPath("$.grade").value("6B"))
            .andExpect(jsonPath("$.style").value("boulder"))
            .andExpect(jsonPath("$.holdColor").value("Gul"))
        val createdBy = jdbcTemplate.queryForObject("SELECT created_by FROM routes WHERE id = ?", Int::class.java, newRouteId)
        org.junit.jupiter.api.Assertions.assertEquals(userId, createdBy)
    }

    @Test
    fun `POST tick with newRoute keeps the gradeBand next to the exact grade`() {
        val json = postJson(
            ticksUrl(),
            """{"newRoute":{"wallId":${gymWall()},"grade":"6","style":"sport","gradeBand":" Yellow "}}""",
            testJwt()
        )
        val newRouteId = objectMapper.readTree(json).get("routeId").asInt()
        mockMvc.perform(get("/api/routes/$newRouteId").with(testJwt()))
            .andExpect(jsonPath("$.grade").value("6"))
            .andExpect(jsonPath("$.gradeBand").value("Yellow"))
    }

    @Test
    fun `POST tick with newRoute without gradeBand leaves it null`() {
        val json = postJson(
            ticksUrl(), """{"newRoute":{"wallId":${gymWall()},"grade":"6","style":"sport"}}""", testJwt()
        )
        val newRouteId = objectMapper.readTree(json).get("routeId").asInt()
        mockMvc.perform(get("/api/routes/$newRouteId").with(testJwt()))
            .andExpect(jsonPath("$.gradeBand").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    fun `POST tick with invalid gradeBand returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"newRoute":{"wallId":${gymWall()},"grade":"6","style":"sport","gradeBand":"<b>"}}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST tick with newRoute on crag wall returns 400 and creates nothing`() {
        val cragWallId = jdbcTemplate.queryForObject("SELECT wall_id FROM routes WHERE id = ?", Int::class.java, routeId)
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"newRoute":{"wallId":$cragWallId,"grade":"6a","style":"sport"}}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
        val routes = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes", Int::class.java)
        org.junit.jupiter.api.Assertions.assertEquals(1, routes)
    }

    @Test
    fun `POST tick with both routeId and newRoute returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"routeId":$routeId,"newRoute":{"wallId":${gymWall()},"grade":"6B","style":"boulder"}}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `POST tick with neither routeId nor newRoute returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON).content("""{"style":"flash"}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `POST tick with invalid newRoute returns 400`() {
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON)
                .content("""{"newRoute":{"wallId":${gymWall()},"grade":"","style":"alpine"}}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `POST tick on a retired route is allowed`() {
        jdbcTemplate.update("UPDATE routes SET retired_at = now() WHERE id = ?", routeId)
        mockMvc.perform(
            post(ticksUrl()).with(testJwt()).contentType(MediaType.APPLICATION_JSON).content("""{"routeId":$routeId}""")
        )
            .andExpect(status().isCreated)
    }

    @Test
    fun `GET ticks filters by areaType`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""", testJwt())
        postJson(ticksUrl(), """{"newRoute":{"wallId":${gymWall()},"grade":"6B","style":"boulder"}}""", testJwt())

        mockMvc.perform(get(ticksUrl()).with(testJwt()))
            .andExpect(jsonPath("$.total").value(2))
        mockMvc.perform(get("${ticksUrl()}?areaType=gym").with(testJwt()))
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].routeId").value(org.hamcrest.Matchers.not(routeId)))
        mockMvc.perform(get("${ticksUrl()}?areaType=crag").with(testJwt()))
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].routeId").value(routeId))
        mockMvc.perform(get("${ticksUrl()}?areaType=indoor").with(testJwt()))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `ticks survive when their gym route is retired`() {
        postJson(ticksUrl(), """{"routeId":$routeId}""", testJwt())
        jdbcTemplate.update("UPDATE routes SET retired_at = now() WHERE id = ?", routeId)

        mockMvc.perform(get(ticksUrl()).with(testJwt()))
            .andExpect(jsonPath("$.total").value(1))
    }

    private fun gymTick(): Int = extractId(postJson(
        ticksUrl(), """{"style":"flash","newRoute":{"wallId":${gymWall()},"grade":"6B","style":"boulder"}}""", testJwt()
    ))

    private fun photoUrl(tickId: Int) = "${ticksUrl()}/$tickId/photo"

    private fun photoPart(): MockMultipartFile {
        val img = java.awt.image.BufferedImage(160, 120, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(img, "jpg", out)
        return MockMultipartFile("image", "route.jpg", "image/jpeg", out.toByteArray())
    }

    @Test
    fun `PUT photo on a gym tick stores it and exposes a presigned photoUrl`() {
        val tickId = gymTick()
        val presigned = org.hamcrest.Matchers.startsWith("https://fake-r2.local/ticks/")

        mockMvc.perform(multipart(HttpMethod.PUT, photoUrl(tickId)).file(photoPart()).with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(tickId))
            .andExpect(jsonPath("$.photoUrl").value(presigned))

        mockMvc.perform(get("${ticksUrl()}/$tickId").with(testJwt()))
            .andExpect(jsonPath("$.photoUrl").value(presigned))
    }

    @Test
    fun `PUT photo on a crag tick returns 400`() {
        val tickId = extractId(postJson(ticksUrl(), """{"routeId":$routeId}""", testJwt()))

        mockMvc.perform(multipart(HttpMethod.PUT, photoUrl(tickId)).file(photoPart()).with(testJwt()))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `PUT photo with a non-image file returns 400`() {
        val text = MockMultipartFile("image", "note.txt", "text/plain", "hi".toByteArray())

        mockMvc.perform(multipart(HttpMethod.PUT, photoUrl(gymTick())).file(text).with(testJwt()))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
    }

    @Test
    fun `PUT photo on another user's tick returns 403`() {
        val tickId = gymTick()

        mockMvc.perform(
            multipart(HttpMethod.PUT, photoUrl(tickId)).file(photoPart()).with(testJwt(sub = "google-oauth2|other-999"))
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `DELETE photo removes it and keeps the tick`() {
        val tickId = gymTick()
        mockMvc.perform(multipart(HttpMethod.PUT, photoUrl(tickId)).file(photoPart()).with(testJwt()))
            .andExpect(status().isOk)

        mockMvc.perform(delete(photoUrl(tickId)).with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(tickId))
            .andExpect(jsonPath("$.photoUrl").doesNotExist())

        mockMvc.perform(get("${ticksUrl()}/$tickId").with(testJwt()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.photoUrl").doesNotExist())
    }

    @Test
    fun `DELETE photo on a tick without one returns 200`() {
        mockMvc.perform(delete(photoUrl(gymTick())).with(testJwt()))
            .andExpect(status().isOk)
    }

    @Test
    fun `DELETE photo on another user's tick returns 403`() {
        val tickId = gymTick()

        mockMvc.perform(delete(photoUrl(tickId)).with(testJwt(sub = "google-oauth2|other-999")))
            .andExpect(status().isForbidden)
    }
}
