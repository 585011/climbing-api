package com.example.climbingapi.dto

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.OffsetDateTime

/** Exactly one of [routeId] (tick an existing route) or [newRoute] (create a gym route and tick it). */
data class CreateTickRequest(
    @field:Min(1) val routeId: Int?,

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
    val personalNote: String?,

    @field:Valid
    val newRoute: NewGymRouteRequest? = null,

    /**
     * When the climber ticked it, for clients that log offline and upload later. Defaults to now; a time in the
     * future is taken as now. It also decides which Session (Norwegian calendar day) the Tick joins.
     */
    val tickedAt: OffsetDateTime? = null
)
