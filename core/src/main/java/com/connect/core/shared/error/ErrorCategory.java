package com.connect.core.shared.error;

public enum ErrorCategory {
    VALIDATION,
    UNAUTHENTICATED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    /** A required precondition header (e.g. If-Match) is missing: HTTP 428. */
    PRECONDITION_REQUIRED
}
