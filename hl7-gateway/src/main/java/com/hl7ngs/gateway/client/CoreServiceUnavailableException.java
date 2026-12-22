package com.hl7ngs.gateway.client;

public class CoreServiceUnavailableException extends RuntimeException {

    public CoreServiceUnavailableException(String sanitizedMessage, Throwable cause) {
        super(sanitizedMessage, cause);
    }

    public CoreServiceUnavailableException(String sanitizedMessage) {
        super(sanitizedMessage);
    }
}
