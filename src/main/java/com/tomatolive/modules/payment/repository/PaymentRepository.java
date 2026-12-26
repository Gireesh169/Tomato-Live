package com.tomatolive.modules.payment.repository;

import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByProviderAndProviderPaymentId(String provider, String providerPaymentId);

    Optional<Payment> findByProviderAndProviderOrderId(String provider, String providerOrderId);

    Optional<Payment> findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(UUID orderId, List<PaymentStatus> statuses);

    List<Payment> findByOrderIdOrderByCreatedAtDesc(UUID orderId);
}
