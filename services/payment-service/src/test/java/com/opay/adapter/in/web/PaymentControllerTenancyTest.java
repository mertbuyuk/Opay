package com.opay.adapter.in.web;

import com.opay.application.PaymentProcessingService;
import com.opay.domain.Payment;
import com.opay.domain.PaymentNotFoundException;
import com.opay.CurrentMerchant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Phase 6: a merchant reads only their own payments. Plain Mockito, no Spring context. */
class PaymentControllerTenancyTest {

    private static final UUID MERCHANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MERCHANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private PaymentProcessingService service;
    private PaymentController controller;

    @BeforeEach
    void setUp() {
        service = mock(PaymentProcessingService.class);
        controller = new PaymentController(service, new CurrentMerchant());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String role, UUID merchantId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("sub", "user-1");
        if (merchantId != null) {
            claims.put("merchant_id", merchantId.toString());
        }
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), claims);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static Payment paymentOf(UUID orderId, UUID merchantId) {
        return Payment.completed(orderId, merchantId, new BigDecimal("20.00"), "ref-1");
    }

    @Test
    void merchantReadsOwnPayment() {
        loginAs("MERCHANT", MERCHANT_A);
        UUID orderId = UUID.randomUUID();
        when(service.getByOrderId(orderId)).thenReturn(paymentOf(orderId, MERCHANT_A));

        PaymentResponse response = controller.getPayment(orderId);

        assertThat(response.getOrderId()).isEqualTo(orderId);
        assertThat(response.getMerchantId()).isEqualTo(MERCHANT_A);
    }

    @Test
    void anotherMerchantsPaymentLooksLikeItDoesNotExist() {
        loginAs("MERCHANT", MERCHANT_A);
        UUID orderId = UUID.randomUUID();
        when(service.getByOrderId(orderId)).thenReturn(paymentOf(orderId, MERCHANT_B));

        assertThatThrownBy(() -> controller.getPayment(orderId)).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void paymentsWithoutMerchantAreHiddenFromMerchants() {
        loginAs("MERCHANT", MERCHANT_A);
        UUID orderId = UUID.randomUUID();
        when(service.getByOrderId(orderId)).thenReturn(paymentOf(orderId, null));

        assertThatThrownBy(() -> controller.getPayment(orderId)).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void adminReadsAnyPayment() {
        loginAs("ADMIN", null);
        UUID orderId = UUID.randomUUID();
        when(service.getByOrderId(orderId)).thenReturn(paymentOf(orderId, MERCHANT_B));

        assertThat(controller.getPayment(orderId).getMerchantId()).isEqualTo(MERCHANT_B);
    }
}
