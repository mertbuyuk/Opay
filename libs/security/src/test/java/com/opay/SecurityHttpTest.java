package com.opay;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks the shared filter chain over HTTP, without Keycloak: a stub JwtDecoder replaces the real
 * one, and the {@code jwt()} post-processor puts a ready-made authentication in the request.
 */
@SpringJUnitWebConfig(SecurityHttpTest.TestApp.class)
class SecurityHttpTest {

    @Configuration
    @EnableWebMvc
    @EnableOrbitPaySecurity
    static class TestApp {

        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                throw new org.springframework.security.oauth2.jwt.BadJwtException("test: no real tokens");
            };
        }

        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    @RestController
    static class TestController {

        @GetMapping("/things")
        String things() {
            return "things";
        }

        @GetMapping("/admin-things")
        @PreAuthorize("hasRole('ADMIN')")
        String adminThings() {
            return "admin-things";
        }

        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void noTokenGives401ProblemJson() throws Exception {
        mockMvc.perform(get("/things"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void merchantRoleCanCallNormalEndpoints() throws Exception {
        mockMvc.perform(get("/things")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MERCHANT"))))
                .andExpect(status().isOk())
                .andExpect(content().string("things"));
    }

    @Test
    void tokenWithUnknownRoleGets403ProblemJson() throws Exception {
        mockMvc.perform(get("/things")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SOMETHING_ELSE"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void merchantCannotCallAdminOnlyMethod() throws Exception {
        mockMvc.perform(get("/admin-things")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MERCHANT"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanCallAdminOnlyMethod() throws Exception {
        mockMvc.perform(get("/admin-things")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void healthIsOpenWithoutToken() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }
}
