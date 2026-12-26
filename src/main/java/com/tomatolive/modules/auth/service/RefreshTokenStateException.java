package com.tomatolive.modules.auth.service;

import com.tomatolive.common.exception.AppException;
import org.springframework.http.HttpStatus;

/**
 * Thrown when a refresh token check fails after persisting a revocation state change.
 * Marked {@code noRollbackFor} on {@link AuthService#refresh} so revocations commit durably.
 */
public class RefreshTokenStateException extends AppException {

    public RefreshTokenStateException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }
}
