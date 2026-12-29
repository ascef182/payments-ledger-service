package com.cazatech.payments.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates {@code X-API-Key}. The presented key is hashed and compared with every
 * configured hash in constant time. Scopes become {@code SCOPE_<name>} authorities.
 */
class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    static final String HEADER = "X-API-Key";

    private final List<ApiKeyProperties.ApiKey> keys;
    private final AuthenticationEntryPoint entryPoint;

    ApiKeyAuthenticationFilter(List<ApiKeyProperties.ApiKey> keys, AuthenticationEntryPoint entryPoint) {
        this.keys = keys;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        if (presented == null || presented.isBlank()) {
            chain.doFilter(request, response);
            return;
        }
        byte[] hash = sha256(presented.trim());
        ApiKeyProperties.ApiKey match = null;
        for (ApiKeyProperties.ApiKey key : keys) {
            // No early exit: every key is compared, so timing does not reveal which one was close.
            if (MessageDigest.isEqual(hash, key.sha256())) {
                match = key;
            }
        }
        if (match == null) {
            SecurityContextHolder.clearContext();
            entryPoint.commence(request, response, new BadCredentialsException("invalid API key"));
            return;
        }
        var authorities = match.scopes().stream().map(s -> new SimpleGrantedAuthority("SCOPE_" + s)).toList();
        var auth = UsernamePasswordAuthenticationToken.authenticated(match.name(), null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
        chain.doFilter(request, response);
    }

    static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
