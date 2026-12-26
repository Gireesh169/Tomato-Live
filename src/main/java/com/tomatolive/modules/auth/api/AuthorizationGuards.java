package com.tomatolive.modules.auth.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reusable ownership guards preventing horizontal privilege escalation (IDOR) across customers,
 * restaurants, and riders. Usable both in {@code @PreAuthorize} SpEL expressions and in services.
 */
@Component("authz")
public class AuthorizationGuards {

    public boolean canAccessCustomerOrder(Authentication authentication, UUID orderCustomerId) {
        AuthenticatedUser user = extractUser(authentication);
        if (user == null || orderCustomerId == null) {
            return false;
        }
        return user.role() == UserRole.ADMIN
                || (user.role() == UserRole.CUSTOMER && user.id().equals(orderCustomerId));
    }

    public boolean canAcceptRiderOffer(Authentication authentication, UUID offerRiderId) {
        AuthenticatedUser user = extractUser(authentication);
        if (user == null || offerRiderId == null) {
            return false;
        }
        return user.role() == UserRole.ADMIN
                || (user.role() == UserRole.RIDER && user.id().equals(offerRiderId));
    }

    public boolean canAccessRestaurantResource(Authentication authentication, UUID restaurantOwnerId) {
        AuthenticatedUser user = extractUser(authentication);
        if (user == null || restaurantOwnerId == null) {
            return false;
        }
        return user.role() == UserRole.ADMIN
                || (user.role() == UserRole.RESTAURANT && user.id().equals(restaurantOwnerId));
    }

    public void assertCustomerOrderAccess(AuthenticatedUser user, UUID orderCustomerId) {
        if (user == null || orderCustomerId == null
                || (user.role() != UserRole.ADMIN
                && !(user.role() == UserRole.CUSTOMER && user.id().equals(orderCustomerId)))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot access another customer's order");
        }
    }

    public void assertRiderOfferAccess(AuthenticatedUser user, UUID offerRiderId) {
        if (user == null || offerRiderId == null
                || (user.role() != UserRole.ADMIN
                && !(user.role() == UserRole.RIDER && user.id().equals(offerRiderId)))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot accept another rider's delivery offer");
        }
    }

    public void assertRestaurantOwnerAccess(AuthenticatedUser user, UUID restaurantOwnerId) {
        if (user == null || restaurantOwnerId == null
                || (user.role() != UserRole.ADMIN
                && !(user.role() == UserRole.RESTAURANT && user.id().equals(restaurantOwnerId)))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot access another restaurant's resources");
        }
    }

    private AuthenticatedUser extractUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        return authentication.getPrincipal() instanceof AuthenticatedUser user ? user : null;
    }
}
