package com.sleepsense.analysis.ml;

/**
 * Base type for non-2xx ML responses. Subclasses distinguish client errors
 * (do not retry, do not open the circuit) from server errors (retryable).
 */
public class MlClientException extends RuntimeException {

    private final int status;

    public MlClientException(int status, String message) {
        super(message);
        this.status = status;
    }

    public MlClientException(int status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
