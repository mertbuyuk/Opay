package com.opay;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

public class CurrentMerchant {

    public static final String MERCHANT_ID_CLAIM = "merchant_id";
    public static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

    public boolean isAdmin(){

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication==null){
            return false;
        }

        for (GrantedAuthority authority : authentication.getAuthorities()){
            if (ADMIN_AUTHORITY.equals(authority)){
                return true;
            }
        }
        return false;
    }

    public Optional<UUID> merchantIdFromToken() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            return Optional.empty();
        }
        String claim = jwtAuthentication.getToken().getClaimAsString(MERCHANT_ID_CLAIM);
        if (claim == null || claim.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(claim));
        } catch (IllegalArgumentException e) {
            throw new AccessDeniedException("The merchant_id claim in the token is not a valid UUID");
        }
    }

    public UUID requireMerchantId() {
        return merchantIdFromToken().orElseThrow(
                () -> new AccessDeniedException("The token has no merchant_id claim"));
    }

    public UUID merchantForAction(UUID requested) {
        if (isAdmin()) {
            if (requested == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "merchantId is required when an admin makes this request");
            }
            return requested;
        }
        return ownMerchantChecked(requested);
    }

    public UUID merchantFilter(UUID requested) {
        if (isAdmin()) {
            return requested;
        }
        return ownMerchantChecked(requested);
    }

    public boolean canAccess(UUID resourceMerchantId) {
        if (isAdmin()) {
            return true;
        }
        Optional<UUID> own = merchantIdFromToken();
        return own.isPresent() && own.get().equals(resourceMerchantId);
    }

    private UUID ownMerchantChecked(UUID requested) {
        UUID own = requireMerchantId();
        if (requested != null && !requested.equals(own)) {
            throw new AccessDeniedException("You cannot act on another merchant's data");
        }
        return own;
    }
}
