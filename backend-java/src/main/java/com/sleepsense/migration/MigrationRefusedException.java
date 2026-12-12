package com.sleepsense.migration;

/** A safety condition was not met. The message is safe to print. */
public class MigrationRefusedException extends RuntimeException {

    public MigrationRefusedException(String message) {
        super(message);
    }
}
