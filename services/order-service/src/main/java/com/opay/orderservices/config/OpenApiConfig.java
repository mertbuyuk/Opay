package com.opay.orderservices.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearer-jwt";
    private static final String KEYCLOAK = "keycloak-login";
    // Tarayicinin erisecegi Keycloak adresi (container ici "keycloak:8180" degil).
    private static final String REALM_URL = "http://localhost:8180/realms/opay/protocol/openid-connect";

    @Bean
    public OpenAPI orderServiceOpenApi(){
        return  new OpenAPI().info(new Info()
                .title("Opay -- Order Service API")
                .description(
                        "Order lifecycle management for Opay's embedded payments & order "
                                + "orchestration platform. This is one service in a larger planned "
                                + "microservices system"
                )
                .version("v0.1 (Phase 2 -- Production Backend)"))
        // Every call needs a Keycloak access token ("Authorize" button in Swagger UI).
                .components(new Components().addSecuritySchemes(BEARER,
                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"))
                        .addSecuritySchemes(KEYCLOAK, keycloakLogin()))
                .addSecurityItem(new SecurityRequirement().addList(BEARER))
                .addSecurityItem(new SecurityRequirement().addList(KEYCLOAK));
    }

    // Swagger'daki "Authorize" -> Keycloak giris sayfasi (authorization code + PKCE).
    // Token'i elle kopyalamak gerekmez, suresi bitince Swagger kendisi yeniler.
    private static SecurityScheme keycloakLogin() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.OAUTH2)
                .flows(new OAuthFlows().authorizationCode(new OAuthFlow()
                        .authorizationUrl(REALM_URL + "/auth")
                        .tokenUrl(REALM_URL + "/token")));
    }
}
