package com.tomatolive.modules.rider.location;

import java.util.UUID;

public record NearbyRider(
        UUID riderId,
        double latitude,
        double longitude,
        double distanceMeters
) {
}
