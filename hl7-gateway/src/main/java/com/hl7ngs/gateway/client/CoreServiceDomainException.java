package com.hl7ngs.gateway.client;

public class CoreServiceDomainException extends RuntimeException {

    private final String errorCode;

    public CoreServiceDomainException(String errorCode, String sanitizedMessage) {
        super(sanitizedMessage);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
