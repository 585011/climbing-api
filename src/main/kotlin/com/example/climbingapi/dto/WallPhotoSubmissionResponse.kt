package com.example.climbingapi.dto

import java.time.OffsetDateTime

/** A Photo Submission as its climber or an admin sees it. Never part of WallResponse. */
data class WallPhotoSubmissionResponse(
    val id: Int,
    val wallId: Int,
    val wallName: String,
    val areaId: Int,
    val areaName: String,
    val submittedBy: PublicUserResponse,
    /** pending | approved | rejected */
    val status: String,
    /** Presigned URL of the photo while it is pending; null once reviewed (approved photos are the wall's picture). */
    val photoUrl: String?,
    val createdAt: OffsetDateTime,
    val reviewedAt: OffsetDateTime?
)
