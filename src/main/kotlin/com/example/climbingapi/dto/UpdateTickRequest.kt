package com.example.climbingapi.dto

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class UpdateTickRequest(
    @field:Pattern(
        regexp = "^(onsight|flash|redpoint|top-rope|free solo)$",
        flags = [Pattern.Flag.CASE_INSENSITIVE],
        message = "style must be one of: onsight, flash, redpoint, top-rope, free solo."
    )
    val style: String?,

    @field:Min(1) @field:Max(5) val rating: Int?,

    @field:Size(max = 500, message = "personalNote must be at most 500 characters.")
    @field:Pattern(
        regexp = "^[^\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]*$",
        message = "personalNote contains invalid control characters."
    )
    val personalNote: String?
)