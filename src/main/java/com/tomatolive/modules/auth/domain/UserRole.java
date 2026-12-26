package com.tomatolive.modules.auth.domain;

public enum UserRole {
    CUSTOMER,
    RESTAURANT,
    RIDER,
    ADMIN;

    public String asAuthority() {
        return "ROLE_" + name();
    }
}
