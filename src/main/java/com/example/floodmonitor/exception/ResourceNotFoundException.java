package com.example.floodmonitor.exception;

// Thrown when a resource does not exist (REST: 404, gRPC: NOT_FOUND)
public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}