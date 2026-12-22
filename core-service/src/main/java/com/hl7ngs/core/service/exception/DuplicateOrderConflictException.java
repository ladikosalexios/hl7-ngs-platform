package com.hl7ngs.core.service.exception;

public class DuplicateOrderConflictException extends RuntimeException {

    public DuplicateOrderConflictException(String message) {
        super(message);
    }
}
