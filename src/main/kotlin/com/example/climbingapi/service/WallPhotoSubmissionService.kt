package com.example.climbingapi.service

import com.example.climbingapi.dto.PagedResponse
import com.example.climbingapi.exception.ConflictException
import com.example.climbingapi.exception.NotFoundException
import com.example.climbingapi.exception.PayloadTooLargeException
import com.example.climbingapi.model.User
import com.example.climbingapi.model.Wall
import com.example.climbingapi.model.WallPhotoSubmission
import com.example.climbingapi.model.WallPhotoSubmission.Companion.APPROVED
import com.example.climbingapi.model.WallPhotoSubmission.Companion.PENDING
import com.example.climbingapi.model.WallPhotoSubmission.Companion.REJECTED
import com.example.climbingapi.repository.ClimbingAreaRepository
import com.example.climbingapi.repository.WallPhotoSubmissionRepository
import com.example.climbingapi.repository.WallRepository
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile

/**
 * Photo Submissions (CONTEXT.md): climbers send in a picture of a crag Wall, an admin approves or rejects it.
 * Nothing waiting for review is ever part of a WallResponse; only an approved photo becomes the wall's picture.
 */
@Service
class WallPhotoSubmissionService(
    private val submissionRepository: WallPhotoSubmissionRepository,
    private val wallRepository: WallRepository,
    private val climbingAreaRepository: ClimbingAreaRepository,
    private val userService: UserService,
    private val wallService: WallService,
    private val storageService: StorageService,
    private val imageVariantService: ImageVariantService
) {

    fun submit(auth0Id: String, wallId: Int, photo: MultipartFile, rightsConfirmed: Boolean): WallPhotoSubmission {
        val caller = requireCaller(auth0Id)
        require(rightsConfirmed) { "Confirm that you took the photo and that it may be shown with your name." }
        val wall = wallRepository.getById(wallId) ?: throw NotFoundException("Wall not found: $wallId")
        val area = climbingAreaRepository.getById(wall.areaId!!)
            ?: throw NotFoundException("Climbing area not found: ${wall.areaId}")
        require(area.type == "crag") { "Photos can only be sent in for walls at a crag." }
        if (submissionRepository.countPendingByUser(caller.id!!) >= MAX_PENDING_PER_CLIMBER) {
            throw ConflictException("You already have $MAX_PENDING_PER_CLIMBER photos waiting for review.")
        }
        val key = storePhoto(photo)
        return try {
            submissionRepository.create(wallId, caller.id, key)
        } catch (e: DuplicateKeyException) {
            storageService.delete(key)
            throw ConflictException("You already have a photo of this wall waiting for review.")
        } catch (e: Exception) {
            storageService.delete(key)
            throw e
        }
    }

    fun mine(auth0Id: String): List<WallPhotoSubmission> =
        submissionRepository.findByUser(requireCaller(auth0Id).id!!, MINE_LIMIT)

    /** The climber takes back a photo that hasn't been reviewed yet. Someone else's is a 404. */
    @Transactional
    fun withdraw(auth0Id: String, id: Int) {
        val caller = requireCaller(auth0Id)
        val submission = submissionRepository.findByIdForUpdate(id)
            ?.takeIf { it.userId == caller.id }
            ?: throw NotFoundException("Photo Submission not found: $id")
        requirePending(submission)
        submissionRepository.deleteById(id)
        submission.photoKey?.let { storageService.delete(it) }
    }

    fun pending(page: Int, size: Int): PagedResponse<WallPhotoSubmission> {
        val effectiveSize = size.coerceIn(1, 100)
        return PagedResponse(
            submissionRepository.findPending(page, effectiveSize), page, effectiveSize, submissionRepository.countPending()
        )
    }

    /** Makes the photo the wall's picture (replacing any current one), credited to the climber. */
    @Transactional
    fun approve(reviewerAuth0Id: String, id: Int): Wall {
        val submission = lockPending(id)
        val key = submission.photoKey!!
        val wall = wallService.replaceImageFromSubmission(
            submission.wallId, storageService.get(key), submission.userDisplayName?.trim()?.take(MAX_CREDIT_LENGTH)
        )
        submissionRepository.markReviewed(id, APPROVED, userService.getByAuth0Id(reviewerAuth0Id)?.id)
        storageService.delete(key)
        return wall
    }

    @Transactional
    fun reject(reviewerAuth0Id: String, id: Int): WallPhotoSubmission {
        val submission = lockPending(id)
        val reviewed = submissionRepository.markReviewed(id, REJECTED, userService.getByAuth0Id(reviewerAuth0Id)?.id)
            ?: throw NotFoundException("Photo Submission not found: $id")
        storageService.delete(submission.photoKey!!)
        return reviewed
    }

    private fun lockPending(id: Int): WallPhotoSubmission {
        val submission = submissionRepository.findByIdForUpdate(id)
            ?: throw NotFoundException("Photo Submission not found: $id")
        requirePending(submission)
        return submission
    }

    private fun requirePending(submission: WallPhotoSubmission) {
        if (submission.status != PENDING) throw ConflictException("This photo has already been ${submission.status}.")
    }

    private fun requireCaller(auth0Id: String): User =
        userService.getByAuth0Id(auth0Id) ?: throw NotFoundException("User not found")

    /**
     * Keeps only the re-encoded JPEG from ImageVariantService. Re-encoding drops all metadata, so a phone's
     * GPS position and camera details never reach storage. WebP is refused because it can't be re-encoded here.
     */
    private fun storePhoto(photo: MultipartFile): String {
        if (photo.isEmpty) throw IllegalArgumentException("Photo file is empty.")
        val contentType = photo.contentType
        if (contentType == null || contentType !in ALLOWED_PHOTO_TYPES) {
            throw IllegalArgumentException("Unsupported image type. Allowed: image/jpeg, image/png.")
        }
        if (photo.size > MAX_PHOTO_BYTES) throw PayloadTooLargeException("Photo exceeds the maximum size of 5 MB.")
        val variants = imageVariantService.generate(photo.bytes, contentType)
        return storageService.upload(variants.optimized, variants.contentType, KEY_PREFIX)
    }

    companion object {
        const val KEY_PREFIX = "submissions"
        const val MAX_PENDING_PER_CLIMBER = 10
        private const val MINE_LIMIT = 50
        private const val MAX_CREDIT_LENGTH = 100
        private const val MAX_PHOTO_BYTES = 5L * 1024 * 1024
        private val ALLOWED_PHOTO_TYPES = setOf("image/jpeg", "image/png")
    }
}
