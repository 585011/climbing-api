package com.example.climbingapi.exception

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.validation.FieldError
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import software.amazon.awssdk.core.exception.SdkException
import java.time.OffsetDateTime

@RestControllerAdvice
class GlobalExceptionHandler {

    @ExceptionHandler(NotFoundException::class)
    fun handleNotFound(exception: NotFoundException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.message ?: "Not found", request)
    }

    @ExceptionHandler(ForbiddenException::class)
    fun handleForbidden(exception: ForbiddenException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.message ?: "Access denied", request)
    }

    @ExceptionHandler(
        MethodArgumentNotValidException::class,
        MethodArgumentTypeMismatchException::class,
        HttpMessageNotReadableException::class,
        IllegalArgumentException::class
    )
    fun handleBadRequest(exception: Exception, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        val message = extractBadRequestMessage(exception)
        return buildResponse(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message, request)
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolation(exception: ConstraintViolationException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        val message = exception.constraintViolations.joinToString("; ") { cv ->
            "${cv.propertyPath}: ${cv.message}"
        }
        return buildResponse(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message, request)
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotAllowed(exception: HttpRequestMethodNotSupportedException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", exception.message ?: "Method not allowed", request)
    }

    @ExceptionHandler(PayloadTooLargeException::class, MaxUploadSizeExceededException::class)
    fun handlePayloadTooLarge(exception: Exception, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        val message = if (exception is PayloadTooLargeException) exception.message ?: "Payload too large"
        else "Uploaded file exceeds the maximum allowed size."
        return buildResponse(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", message, request)
    }

    @ExceptionHandler(SdkException::class)
    fun handleStorageError(exception: SdkException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.BAD_GATEWAY, "STORAGE_ERROR", "Image storage is unavailable.", request)
    }

    @ExceptionHandler(ConflictException::class)
    fun handleStateConflict(exception: ConflictException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.CONFLICT, "CONFLICT", exception.message ?: "Conflict", request)
    }

    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleConflict(exception: DataIntegrityViolationException, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.CONFLICT, "CONFLICT", "Database constraint violation.", request)
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(exception: Exception, request: HttpServletRequest): ResponseEntity<ErrorResponse> {
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred.", request)
    }

    private fun buildResponse(
        status: HttpStatus,
        errorCode: String,
        message: String,
        request: HttpServletRequest
    ): ResponseEntity<ErrorResponse> {
        val response = ErrorResponse(
            timestamp = OffsetDateTime.now(),
            status = status.value(),
            error = status.reasonPhrase,
            errorCode = errorCode,
            message = message,
            path = request.requestURI
        )
        return ResponseEntity.status(status).body(response)
    }

    private fun extractBadRequestMessage(exception: Exception): String {
        return when (exception) {
            is MethodArgumentNotValidException -> {
                exception.bindingResult.allErrors.joinToString("; ") { error ->
                    if (error is FieldError) "${error.field}: ${error.defaultMessage}"
                    else error.defaultMessage ?: "Invalid value"
                }
            }
            is MethodArgumentTypeMismatchException -> "Invalid value for parameter: ${exception.name}"
            is HttpMessageNotReadableException -> "Request body is missing or invalid."
            else -> exception.message ?: "Bad request"
        }
    }
}
