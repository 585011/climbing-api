package com.example.climbingapi.model

import java.time.OffsetDateTime

/** A climber's photo of a crag Wall, waiting for (or past) an admin's review. See CONTEXT.md, Photo Submission. */
data class WallPhotoSubmission(
    val id: Int,
    val wallId: Int,
    val wallName: String,
    val areaId: Int,
    val areaName: String,
    val userId: Int,
    val userDisplayName: String?,
    val photoKey: String?,
    val status: String,
    val rightsConfirmedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
    val reviewedAt: OffsetDateTime?
) {
    companion object {
        const val PENDING = "pending"
        const val APPROVED = "approved"
        const val REJECTED = "rejected"
    }
}
