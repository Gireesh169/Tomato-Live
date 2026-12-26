package com.tomatolive.modules.evaluation.service;

import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.customer.repository.CustomerRepository;
import com.tomatolive.modules.evaluation.api.dto.EvalActorsRequest;
import com.tomatolive.modules.evaluation.api.dto.EvalActorsResponse;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.domain.RiderAvailability;
import com.tomatolive.modules.rider.domain.VehicleType;
import com.tomatolive.modules.rider.repository.RiderAvailabilityRepository;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Provisions real persisted evaluation actors (users, riders + availability, restaurants, customers)
 * with valid signed JWT tokens. Active ONLY when {@code EVAL_ACTORS_ENABLED=true}.
 */
@Service
@ConditionalOnProperty(prefix = "app.eval", name = "actors-enabled", havingValue = "true")
public class EvalActorsService {

    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RiderAvailabilityRepository riderAvailabilityRepository;
    private final RestaurantRepository restaurantRepository;
    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final Clock clock;

    public EvalActorsService(
            UserRepository userRepository,
            RiderRepository riderRepository,
            RiderAvailabilityRepository riderAvailabilityRepository,
            RestaurantRepository restaurantRepository,
            CustomerRepository customerRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            Clock clock) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.riderAvailabilityRepository = riderAvailabilityRepository;
        this.restaurantRepository = restaurantRepository;
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.clock = clock;
    }

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest request) {
        Instant now = clock.instant();
        String batchId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String numericBatchDigits = String.format("%06d", Math.abs(batchId.hashCode()) % 1_000_000);
        String randomPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        double baseLat = request.near().lat();
        double baseLng = request.near().lng();

        List<EvalActorsResponse.RiderActor> riders = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            String email = "eval-rider-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = userRepository.save(new User(email, randomPasswordHash, "Eval Rider " + i, UserRole.RIDER));
            String phone = "+19" + numericBatchDigits + String.format("%04d", i);
            Rider rider = riderRepository.save(Rider.active(
                    user, phone, VehicleType.SCOOTER, (short) request.riderCapacity()));
            riderAvailabilityRepository.save(RiderAvailability.online(rider, now));
            String token = jwtService.generateAccessToken(user).token();
            riders.add(new EvalActorsResponse.RiderActor(rider.getId(), token, rider.getMaxConcurrentOrders()));
        }

        List<EvalActorsResponse.SimpleActor> restaurants = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            String email = "eval-rest-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = userRepository.save(new User(email, randomPasswordHash, "Eval Restaurant " + i, UserRole.RESTAURANT));
            double offset = i * 0.0005;
            Restaurant restaurant = restaurantRepository.save(Restaurant.active(
                    user,
                    "eval-rest-" + batchId + "-" + i,
                    "Eval Restaurant " + i,
                    "Eval St " + i,
                    "EvalCity",
                    "00000",
                    "IN",
                    baseLat + offset,
                    baseLng + offset,
                    "UTC",
                    (short) 20));
            String token = jwtService.generateAccessToken(user).token();
            restaurants.add(new EvalActorsResponse.SimpleActor(restaurant.getId(), token));
        }

        List<EvalActorsResponse.SimpleActor> customers = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            String email = "eval-cust-" + batchId + "-" + i + "@eval.tomatolive.local";
            User user = userRepository.save(new User(email, randomPasswordHash, "Eval Customer " + i, UserRole.CUSTOMER));
            double offset = i * 0.0004;
            Customer customer = customerRepository.save(
                    Customer.withLocation(user, baseLat + offset, baseLng + offset));
            String token = jwtService.generateAccessToken(user).token();
            customers.add(new EvalActorsResponse.SimpleActor(customer.getId(), token));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }
}
