package com.tomatolive.modules.order.domain;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    @Test
    void allowsValidLifecycleTransitions() {
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.PENDING_PAYMENT, OrderStatus.CONFIRMED))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.CONFIRMED, OrderStatus.PREPARING))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.PREPARING, OrderStatus.READY_FOR_PICKUP))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.READY_FOR_PICKUP, OrderStatus.OUT_FOR_DELIVERY))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DELIVERED))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.PENDING_PAYMENT, OrderStatus.FAILED))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsIllegalAndTerminalTransitions() {
        assertThatThrownBy(() -> OrderStateMachine.assertCanTransition(OrderStatus.DELIVERED, OrderStatus.PREPARING))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.INVALID_ORDER_TRANSITION);
                });

        assertThat(OrderStateMachine.canTransition(OrderStatus.CANCELLED, OrderStatus.CONFIRMED)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.REJECTED, OrderStatus.READY_FOR_PICKUP)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.FAILED, OrderStatus.OUT_FOR_DELIVERY)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.PENDING_PAYMENT, OrderStatus.DELIVERED)).isFalse();
        assertThat(OrderStateMachine.canTransition(null, OrderStatus.CONFIRMED)).isFalse();
    }
}
