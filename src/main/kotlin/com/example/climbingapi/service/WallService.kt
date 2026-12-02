package com.example.climbingapi.service

import com.example.climbingapi.dto.CreateWallRequest
import com.example.climbingapi.dto.PagedResponse
import com.example.climbingapi.dto.UpdateWallRequest
import com.example.climbingapi.exception.NotFoundException
import com.example.climbingapi.exception.PayloadTooLargeException
import com.example.climbingapi.model.Wall
import com.example.climbingapi.model.Route
import com.example.climbingapi.repository.ActivityRepository
import com.example.climbingapi.repository.WallRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile

@Service
class WallService(
    private val wallRepository: WallRepository,
    private val routeService: RouteService,
    private val storageService: StorageService,
    private val imageVariantService: ImageVariantService,
    private val activityRepository: ActivityRepository
) {

    fun getAll(page: Int, size: Int): PagedResponse<Wall> {
        val effectiveSize = size.coerceIn(1, 100)
        val data = wallRepository.getAll(page, effectiveSize)
        val total = wallRepository.count()
        return PagedResponse(data, page, effectiveSize, total)
    }

    fun getById(id: Int): Wall {
        return wallRepository.getById(id)
            ?: throw NotFoundException("Wall not found: $id")
    }

    fun getByAreaId(areaId: Int): List<Wall> {
        return wallRepository.findByAreaId(areaId)
    }

    fun getRoutes(wallId: Int, includeRetired: Boolean = false): List<Route> {
        getById(wallId)
        return routeService.getByWallId(wallId, includeRetired)
    }

    /** The wall's routes and Ticks go with it (DB cascade), so their Sessions are cleaned up like on a Tick delete. */
    @Transactional
    fun delete(id: Int) {
        val sessionIds = activityRepository.findSessionIdsByWallId(id)
        if (!wallRepository.deleteById(id)) throw NotFoundException("Wall not found: $id")
        activityRepository.deleteOrRefreshSessions(sessionIds)
    }

    fun update(id: Int, request: UpdateWallRequest): Wall {
        return wallRepository.update(id, Wall(
            id = null,
            areaId = request.areaId,
            name = request.name?.trim(),
            description = request.description,
            latitude = request.latitude,
            longitude = request.longitude,
            approachInfo = request.approachInfo,
            imageKey = null,
            createdAt = null
        )) ?: throw NotFoundException("Wall not found: $id")
    }

    fun create(request: CreateWallRequest, image: MultipartFile? = null): Wall {
        val stored = image?.let { uploadImage(it) }
        val wall = Wall(
            id = null,
            areaId = request.areaId,
            name = request.name?.trim(),
            description = request.description,
            latitude = request.latitude,
            longitude = request.longitude,
            approachInfo = request.approachInfo,
            imageKey = stored?.originalKey,
            createdAt = null,
            optimizedKey = stored?.optimizedKey,
            thumbnailKey = stored?.thumbnailKey
        )
        return try {
            wallRepository.create(wall)
        } catch (e: Exception) {
            stored?.let { deleteAll(it) }
            throw e
        }
    }

    /** An admin's own upload: replaces the picture and clears any credit. */
    @Transactional
    fun replaceImage(id: Int, image: MultipartFile): Wall {
        val existing = getById(id)
        return replaceImage(existing, uploadImage(image), credit = null)
    }

    /**
     * Makes an approved Photo Submission the wall's picture, credited to the climber who took it.
     * The bytes are the submission's re-encoded JPEG, so they carry no EXIF.
     */
    @Transactional
    fun replaceImageFromSubmission(id: Int, jpeg: ByteArray, credit: String?): Wall {
        val existing = getById(id)
        return replaceImage(existing, storeImage(jpeg, "image/jpeg"), credit)
    }

    private fun replaceImage(existing: Wall, stored: StoredImage, credit: String?): Wall {
        val id = existing.id!!
        val updated = try {
            wallRepository.updateImageKeys(id, stored.originalKey, stored.optimizedKey, stored.thumbnailKey, credit)
                ?: throw NotFoundException("Wall not found: $id")
        } catch (e: Exception) {
            deleteAll(stored)
            throw e
        }
        listOfNotNull(existing.imageKey, existing.optimizedKey, existing.thumbnailKey)
            .forEach { storageService.delete(it) }
        return updated
    }

    /** Removes the wall's image; its objects are deleted best-effort. Idempotent. */
    @Transactional
    fun deleteImage(id: Int): Wall {
        val existing = getById(id)
        val updated = wallRepository.updateImageKeys(id, null, null, null)
            ?: throw NotFoundException("Wall not found: $id")
        listOfNotNull(existing.imageKey, existing.optimizedKey, existing.thumbnailKey)
            .forEach { storageService.delete(it) }
        return updated
    }

    fun backfillImages(): BackfillResult {
        var processed = 0
        var failed = 0
        for (wall in wallRepository.findWallsNeedingBackfill()) {
            val originalKey = wall.imageKey ?: continue
            var optimizedKey: String? = null
            try {
                val bytes = storageService.get(originalKey)
                val variants = imageVariantService.generate(bytes, contentTypeForKey(originalKey))
                optimizedKey = storageService.upload(variants.optimized, variants.contentType)
                val thumbnailKey = storageService.upload(variants.thumbnail, variants.contentType)
                wallRepository.updateImageKeys(wall.id!!, originalKey, optimizedKey, thumbnailKey, wall.imageCredit)
                processed++
            } catch (e: Exception) {
                optimizedKey?.let { storageService.delete(it) }
                logger.warn("Backfill failed for wall {}: {}", wall.id, e.message)
                failed++
            }
        }
        return BackfillResult(processed, failed)
    }

    private fun contentTypeForKey(key: String): String = when {
        key.endsWith(".png") -> "image/png"
        key.endsWith(".webp") -> "image/webp"
        else -> "image/jpeg"
    }

    data class BackfillResult(val processed: Int, val failed: Int)

    private data class StoredImage(val originalKey: String, val optimizedKey: String, val thumbnailKey: String)

    private fun uploadImage(image: MultipartFile): StoredImage {
        if (image.isEmpty) throw IllegalArgumentException("Image file is empty.")
        val contentType = image.contentType
        if (contentType == null || contentType !in ALLOWED_IMAGE_TYPES) {
            throw IllegalArgumentException("Unsupported image type. Allowed: image/jpeg, image/png, image/webp.")
        }
        if (image.size > MAX_IMAGE_BYTES) {
            throw PayloadTooLargeException("Image exceeds the maximum size of 20 MB.")
        }
        return storeImage(image.bytes, contentType)
    }

    private fun storeImage(bytes: ByteArray, contentType: String): StoredImage {
        val variants = imageVariantService.generate(bytes, contentType)
        val uploaded = mutableListOf<String>()
        try {
            val originalKey = storageService.upload(bytes, contentType).also { uploaded += it }
            val optimizedKey = storageService.upload(variants.optimized, variants.contentType).also { uploaded += it }
            val thumbnailKey = storageService.upload(variants.thumbnail, variants.contentType).also { uploaded += it }
            return StoredImage(originalKey, optimizedKey, thumbnailKey)
        } catch (e: Exception) {
            uploaded.forEach { storageService.delete(it) }
            throw e
        }
    }

    private fun deleteAll(s: StoredImage) {
        storageService.delete(s.originalKey)
        storageService.delete(s.optimizedKey)
        storageService.delete(s.thumbnailKey)
    }

    companion object {
        private val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        private const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
        private val logger = LoggerFactory.getLogger(WallService::class.java)
    }
}
