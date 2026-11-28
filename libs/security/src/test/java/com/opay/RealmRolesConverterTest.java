package com.opay;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RealmRolesConverterTest {

    private final RealmRolesConverter converter = new RealmRolesConverter();

    private static Jwt jwtWith(Map<String, Object> claims) {
        return new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), claims);
    }

    @Test
    void realmRolesBecomeUpperCaseRoleAuthorities() {
        Jwt jwt = jwtWith(Map.of("sub", "u1",
                "realm_access", Map.of("roles", List.of("merchant", "admin"))));

        assertThat(converter.convert(jwt))
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_MERCHANT", "ROLE_ADMIN");
    }

    @Test
    void tokenWithoutRealmAccessGivesNoAuthorities() {
        assertThat(converter.convert(jwtWith(Map.of("sub", "u1")))).isEmpty();
    }

    @Test
    void realmAccessWithoutRolesGivesNoAuthorities() {
        Jwt jwt = jwtWith(Map.of("sub", "u1", "realm_access", Map.of("other", "x")));
        assertThat(converter.convert(jwt)).isEmpty();
    }
}
