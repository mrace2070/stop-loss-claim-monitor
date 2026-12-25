package com.stoploss.monitor.ingest;

/**
 * Thrown by the ingest service when no registered parser can read the uploaded
 * file's header. Mapped to HTTP 400 by the global exception handler.
 */
public class UnknownLayoutException extends RuntimeException {
    public UnknownLayoutException(String message) {
        super(message);
    }
}
