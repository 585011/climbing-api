package com.example.climbingapi.exception

/** A request that clashes with the current state (e.g. reviewing a Photo Submission twice); mapped to 409. */
class ConflictException(message: String) : RuntimeException(message)
