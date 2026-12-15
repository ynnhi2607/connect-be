package com.connect.core.shared.error;

/**
 * Base class for expected business failures. The web layer maps {@link ErrorCategory} to an HTTP
 * status and exposes {@link #code()} as a stable, machine-readable problem property, so domain code
 * stays free of HTTP concerns.
 */
public abstract class DomainException extends RuntimeException {

    private final ErrorCategory category;
    private final String code;

    protected DomainException(ErrorCategory category, String code, String message) {
        super(message);
        this.category = category;
        this.code = code;
    }

    public ErrorCategory category() {
        return category;
    }

    public String code() {
        return code;
    }
}
