package com.example.climbingapi.mapper

import com.example.climbingapi.dto.PublicUserResponse
import com.example.climbingapi.dto.WallPhotoSubmissionResponse
import com.example.climbingapi.model.WallPhotoSubmission
import com.example.climbingapi.service.StorageService
import org.springframework.stereotype.Component

@Component
class WallPhotoSubmissionMapper(
    private val storageService: StorageService
) {

    fun toResponse(submission: WallPhotoSubmission): WallPhotoSubmissionResponse =
        WallPhotoSubmissionResponse(
            id = submission.id,
            wallId = submission.wallId,
            wallName = submission.wallName,
            areaId = submission.areaId,
            areaName = submission.areaName,
            submittedBy = PublicUserResponse(id = submission.userId, displayName = submission.userDisplayName ?: ""),
            status = submission.status,
            photoUrl = submission.photoKey?.let { storageService.presignGet(it) },
            createdAt = submission.createdAt,
            reviewedAt = submission.reviewedAt
        )
}
