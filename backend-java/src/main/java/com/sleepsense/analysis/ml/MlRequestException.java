package com.sleepsense.analysis.ml;

/**
 * A 4xx ML failure, such as an unreadable recording. Retrying cannot help, and
 * a malformed file must not trip the circuit breaker for every other user.
 */
public class MlRequestException extends MlClientException {

    public MlRequestException(int status, String message) {
        super(status, message);
    }
}
