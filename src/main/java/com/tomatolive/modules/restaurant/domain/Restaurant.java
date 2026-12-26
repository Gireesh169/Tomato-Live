package com.tomatolive.modules.restaurant.domain;

import com.tomatolive.modules.auth.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "restaurants")
public class Restaurant {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_user_id", nullable = false)
    private User ownerUser;

    @Column(name = "slug", nullable = false, unique = true, length = 120)
    private String slug;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Column(name = "phone", length = 32)
    private String phone;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "address_line", nullable = false, length = 255)
    private String addressLine;

    @Column(name = "city", nullable = false, length = 100)
    private String city;

    @Column(name = "postal_code", nullable = false, length = 32)
    private String postalCode;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "country_code", nullable = false, length = 2, columnDefinition = "char(2)")
    private String countryCode;

    @Column(name = "latitude", nullable = false)
    private double latitude;

    @Column(name = "longitude", nullable = false)
    private double longitude;

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RestaurantStatus status;

    @Column(name = "prep_time_minutes", nullable = false)
    private short prepTimeMinutes = 20;

    @Column(name = "accepting_orders", nullable = false)
    private boolean acceptingOrders;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Restaurant() {
    }

    public static Restaurant active(
            User ownerUser,
            String slug,
            String name,
            String addressLine,
            String city,
            String postalCode,
            String countryCode,
            double latitude,
            double longitude,
            String timezone,
            short prepTimeMinutes) {
        Restaurant r = new Restaurant();
        r.ownerUser = ownerUser;
        r.slug = slug;
        r.name = name;
        r.addressLine = addressLine;
        r.city = city;
        r.postalCode = postalCode;
        r.countryCode = countryCode;
        r.latitude = latitude;
        r.longitude = longitude;
        r.timezone = timezone;
        r.status = RestaurantStatus.ACTIVE;
        r.prepTimeMinutes = prepTimeMinutes;
        r.acceptingOrders = true;
        return r;
    }

    public static Restaurant create(
            User ownerUser,
            String slug,
            String name,
            String description,
            String phone,
            String email,
            String addressLine,
            String city,
            String postalCode,
            String countryCode,
            double latitude,
            double longitude,
            String timezone,
            RestaurantStatus status,
            short prepTimeMinutes,
            boolean acceptingOrders) {
        Restaurant r = new Restaurant();
        r.ownerUser = ownerUser;
        r.slug = slug;
        r.name = name;
        r.description = description;
        r.phone = phone;
        r.email = email;
        r.addressLine = addressLine;
        r.city = city;
        r.postalCode = postalCode;
        r.countryCode = countryCode;
        r.latitude = latitude;
        r.longitude = longitude;
        r.timezone = timezone;
        r.status = status;
        r.prepTimeMinutes = prepTimeMinutes;
        r.acceptingOrders = acceptingOrders;
        return r;
    }

    public void updateDetails(
            String slug,
            String name,
            String description,
            String phone,
            String email,
            String addressLine,
            String city,
            String postalCode,
            String countryCode,
            double latitude,
            double longitude,
            String timezone,
            short prepTimeMinutes,
            boolean acceptingOrders) {
        this.slug = slug;
        this.name = name;
        this.description = description;
        this.phone = phone;
        this.email = email;
        this.addressLine = addressLine;
        this.city = city;
        this.postalCode = postalCode;
        this.countryCode = countryCode;
        this.latitude = latitude;
        this.longitude = longitude;
        this.timezone = timezone;
        this.prepTimeMinutes = prepTimeMinutes;
        this.acceptingOrders = acceptingOrders;
    }

    public void setStatus(RestaurantStatus status) {
        this.status = status;
    }

    public void setAcceptingOrders(boolean acceptingOrders) {
        this.acceptingOrders = acceptingOrders;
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

    public User getOwnerUser() {
        return ownerUser;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getPhone() {
        return phone;
    }

    public String getEmail() {
        return email;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public String getCity() {
        return city;
    }

    public String getPostalCode() {
        return postalCode;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }

    public String getTimezone() {
        return timezone;
    }

    public RestaurantStatus getStatus() {
        return status;
    }

    public short getPrepTimeMinutes() {
        return prepTimeMinutes;
    }

    public boolean isAcceptingOrders() {
        return acceptingOrders;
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
