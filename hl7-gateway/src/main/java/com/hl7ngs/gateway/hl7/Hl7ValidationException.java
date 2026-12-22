package com.hl7ngs.gateway.hl7;

public class Hl7ValidationException extends RuntimeException {

    public Hl7ValidationException(String sanitizedMessage) {
        super(sanitizedMessage);
    }
}
