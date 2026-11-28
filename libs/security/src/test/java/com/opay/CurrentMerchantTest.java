package com.opay;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CurrentMerchantTest {

    private static final UUID OWN = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final CurrentMerchant currentMerchant = new CurrentMerchant();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String role, String merchantIdClaim) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("sub", "user-1");
        if (merchantIdClaim != null) {
            claims.put("merchant_id", merchantIdClaim);
        }
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), claims);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    // ---- merchant ----

    @Test
    void merchantActsOnOwnDataWhenRequestNamesNobody() {
        loginAs("MERCHANT", OWN.toString());
        assertThat(currentMerchant.merchantForAction(null)).isEqualTo(OWN);
        assertThat(currentMerchant.merchantFilter(null)).isEqualTo(OWN);
    }

    @Test
    void merchantNamingOwnIdIsFine() {
        loginAs("MERCHANT", OWN.toString());
        assertThat(currentMerchant.merchantForAction(OWN)).isEqualTo(OWN);
    }

    @Test
    void merchantNamingAnotherMerchantIsForbidden() {
        loginAs("MERCHANT", OWN.toString());
        assertThatThrownBy(() -> currentMerchant.merchantForAction(OTHER))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> currentMerchant.merchantFilter(OTHER))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void merchantTokenWithoutMerchantIdIsForbidden() {
        loginAs("MERCHANT", null);
        assertThatThrownBy(() -> currentMerchant.merchantForAction(null))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(currentMerchant.canAccess(OWN)).isFalse();
    }

    @Test
    void merchantTokenWithBrokenMerchantIdIsForbidden() {
        loginAs("MERCHANT", "not-a-uuid");
        assertThatThrownBy(() -> currentMerchant.merchantForAction(null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void merchantCanAccessOnlyOwnResources() {
        loginAs("MERCHANT", OWN.toString());
        assertThat(currentMerchant.canAccess(OWN)).isTrue();
        assertThat(currentMerchant.canAccess(OTHER)).isFalse();
        assertThat(currentMerchant.canAccess(null)).isFalse();
    }

    // ---- admin ----

    @Test
    void adminMustNameTheMerchantForActions() {
        loginAs("ADMIN", null);
        assertThat(currentMerchant.isAdmin()).isTrue();
        assertThat(currentMerchant.merchantForAction(OTHER)).isEqualTo(OTHER);
        assertThatThrownBy(() -> currentMerchant.merchantForAction(null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void adminFilterIsWhatWasAskedOrAll() {
        loginAs("ADMIN", null);
        assertThat(currentMerchant.merchantFilter(OTHER)).isEqualTo(OTHER);
        assertThat(currentMerchant.merchantFilter(null)).isNull();
    }

    @Test
    void adminCanAccessEverything() {
        loginAs("ADMIN", null);
        assertThat(currentMerchant.canAccess(OWN)).isTrue();
        assertThat(currentMerchant.canAccess(OTHER)).isTrue();
    }

    // ---- nobody logged in ----

    @Test
    void withoutAuthenticationNothingIsAllowed() {
        assertThat(currentMerchant.isAdmin()).isFalse();
        assertThat(currentMerchant.merchantIdFromToken()).isEmpty();
        assertThat(currentMerchant.canAccess(OWN)).isFalse();
    }
}
