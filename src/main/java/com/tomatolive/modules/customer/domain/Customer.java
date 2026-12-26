package com.tomatolive.modules.customer.domain;

import com.tomatolive.modules.auth.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "customers")
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "phone", length = 32)
    private String phone;

    @Column(name = "default_address_line", length = 255)
    private String defaultAddressLine;

    @Column(name = "default_city", length = 100)
    private String defaultCity;

    @Column(name = "default_postal_code", length = 32)
    private String defaultPostalCode;

    @Column(name = "default_latitude")
    private Double defaultLatitude;

    @Column(name = "default_longitude")
    private Double defaultLongitude;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Customer() {
    }

    public Customer(User user) {
        this.user = user;
    }

    public static Customer withLocation(User user, Double defaultLatitude, Double defaultLongitude) {
        Customer customer = new Customer(user);
        customer.defaultLatitude = defaultLatitude;
        customer.defaultLongitude = defaultLongitude;
        return customer;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getPhone() {
        return phone;
    }

    public String getDefaultAddressLine() {
        return defaultAddressLine;
    }

    public String getDefaultCity() {
        return defaultCity;
    }

    public String getDefaultPostalCode() {
        return defaultPostalCode;
    }

    public Double getDefaultLatitude() {
        return defaultLatitude;
    }

    public Double getDefaultLongitude() {
        return defaultLongitude;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
