package com.hl7ngs.gateway.hl7;

public class UnsupportedHl7MessageException extends RuntimeException {

    public UnsupportedHl7MessageException(String sanitizedMessage) {
        super(sanitizedMessage);
    }
}
