package com.sleepsense.analysis.ml;

/**
 * A 5xx or otherwise transient ML failure. Safe to retry because prediction is
 * read-only.
 */
public class MlServerException extends MlClientException {

    public MlServerException(int status, String message) {
        super(status, message);
    }

    public MlServerException(int status, String message, Throwable cause) {
        super(status, message, cause);
    }
}
