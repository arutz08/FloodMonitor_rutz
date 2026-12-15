package com.example.floodmonitor.exception;

// Thrown for invalid parameters such as from > to or limit <= 0 (REST: 400, gRPC: INVALID_ARGUMENT)
public class InvalidInputException extends RuntimeException {
    public InvalidInputException(String message) {
        super(message);
    }
}