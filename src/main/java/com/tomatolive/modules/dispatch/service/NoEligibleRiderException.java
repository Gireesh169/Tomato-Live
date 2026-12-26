package com.tomatolive.modules.dispatch.service;

public class NoEligibleRiderException extends RuntimeException {

    public NoEligibleRiderException(String message) {
        super(message);
    }
}
