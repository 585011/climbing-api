package com.example.climbingapi.controller

import com.example.climbingapi.dto.PagedResponse
import com.example.climbingapi.dto.WallPhotoSubmissionResponse
import com.example.climbingapi.dto.WallResponse
import com.example.climbingapi.exception.ErrorResponse
import com.example.climbingapi.mapper.WallMapper
import com.example.climbingapi.mapper.WallPhotoSubmissionMapper
import com.example.climbingapi.service.WallPhotoSubmissionService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

@Tag(name = "Photo Submissions", description = "Climbers send in pictures of crag walls; admins approve them")
@Validated
@RestController
class WallPhotoSubmissionController(
    private val submissionService: WallPhotoSubmissionService,
    private val submissionMapper: WallPhotoSubmissionMapper,
    private val wallMapper: WallMapper
) {

    @Operation(
        summary = "Send in a photo of a crag wall",
        description = "multipart/form-data with an 'image' file part (JPEG or PNG, max 5 MB) and rightsConfirmed=true: " +
            "the climber took the photo and lets it be shown with their name. Stored as a re-encoded JPEG without metadata."
    )
    @ApiResponse(responseCode = "201", description = "Waiting for review")
    @ApiResponse(responseCode = "400", description = "Not a crag wall, rights not confirmed, or invalid image",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "404", description = "Wall or caller not found",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "409", description = "Already waiting for this wall, or too many waiting",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "413", description = "Photo larger than 5 MB",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @PostMapping("/api/walls/{wallId}/photo-submissions", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun submit(
        @PathVariable wallId: Int,
        @RequestPart("image") image: MultipartFile,
        @RequestParam(defaultValue = "false") rightsConfirmed: Boolean,
        jwt: JwtAuthenticationToken
    ): WallPhotoSubmissionResponse =
        submissionMapper.toResponse(submissionService.submit(jwt.token.subject, wallId, image, rightsConfirmed))

    @Operation(summary = "The caller's own Photo Submissions, newest first (at most 50)")
    @GetMapping("/api/photo-submissions/mine")
    fun mine(jwt: JwtAuthenticationToken): List<WallPhotoSubmissionResponse> =
        submissionService.mine(jwt.token.subject).map { submissionMapper.toResponse(it) }

    @Operation(summary = "Take back one of your own photos that hasn't been reviewed yet")
    @ApiResponse(responseCode = "204", description = "Withdrawn and deleted")
    @ApiResponse(responseCode = "404", description = "Not found, or not yours",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "409", description = "Already reviewed",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @DeleteMapping("/api/photo-submissions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun withdraw(@PathVariable id: Int, jwt: JwtAuthenticationToken) =
        submissionService.withdraw(jwt.token.subject, id)

    @Operation(summary = "Photos waiting for review, oldest first (admin only)")
    @GetMapping("/api/photo-submissions")
    fun pending(
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int
    ): PagedResponse<WallPhotoSubmissionResponse> {
        val paged = submissionService.pending(page, size)
        return PagedResponse(paged.data.map { submissionMapper.toResponse(it) }, paged.page, paged.pageSize, paged.total)
    }

    @Operation(summary = "Approve: the photo becomes the wall's picture, credited to the climber (admin only)")
    @ApiResponse(responseCode = "404", description = "Not found",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "409", description = "Already reviewed",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @PostMapping("/api/photo-submissions/{id}/approve")
    fun approve(@PathVariable id: Int, jwt: JwtAuthenticationToken): WallResponse =
        wallMapper.toResponse(submissionService.approve(jwt.token.subject, id))

    @Operation(summary = "Reject: the photo is deleted (admin only)")
    @ApiResponse(responseCode = "404", description = "Not found",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @ApiResponse(responseCode = "409", description = "Already reviewed",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))])
    @PostMapping("/api/photo-submissions/{id}/reject")
    fun reject(@PathVariable id: Int, jwt: JwtAuthenticationToken): WallPhotoSubmissionResponse =
        submissionMapper.toResponse(submissionService.reject(jwt.token.subject, id))
}
