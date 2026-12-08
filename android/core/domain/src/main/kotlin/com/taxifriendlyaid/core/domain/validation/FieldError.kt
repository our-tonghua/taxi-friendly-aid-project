package com.taxifriendlyaid.core.domain.validation

/** Why a form field was rejected. Screens turn these into messages. */
enum class FieldError {
    REQUIRED,
    INVALID,
    TOO_SHORT,
    TOO_LONG,
    MISMATCH,
    NOT_IN_FUTURE,
    OUT_OF_RANGE,
    UNSUPPORTED_TYPE,
    TOO_LARGE,
}
