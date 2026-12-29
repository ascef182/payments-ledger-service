package com.cazatech.payments.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Who may call what:
 * <ul>
 *   <li>{@code /webhooks/**}: anyone, because the Stripe signature is the authentication</li>
 *   <li>health probes and API docs: anyone</li>
 *   <li>{@code GET /api/**}: API key with scope {@code payments:read}</li>
 *   <li>other {@code /api/**} calls: API key with scope {@code payments:write}</li>
 *   <li>AI reconciliation explanations (POST): scope {@code reconciliation:explain}, because each call costs money</li>
 *   <li>Prometheus metrics: scope {@code metrics:read}</li>
 *   <li>everything else: denied</li>
 * </ul>
 * The API is stateless (no cookies, no session), so CSRF protection does not apply.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ApiKeyProperties properties,
                                            AuthenticationEntryPoint entryPoint, AccessDeniedHandler deniedHandler)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new ApiKeyAuthenticationFilter(properties.parsed(), entryPoint),
                        AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/webhooks/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .requestMatchers("/actuator/prometheus").hasAuthority("SCOPE_metrics:read")
                        .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority("SCOPE_payments:read")
                        .requestMatchers(HttpMethod.POST, "/api/v1/reconciliations/*/items/*/explanation")
                                .hasAuthority("SCOPE_reconciliation:explain")
                        .requestMatchers("/api/**").hasAuthority("SCOPE_payments:write")
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll());
        return http.build();
    }

    /** No username/password users exist; this stops Spring Boot from generating a default one. */
    @Bean
    InMemoryUserDetailsManager noUsers() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    AuthenticationEntryPoint problemEntryPoint(ObjectMapper objectMapper) {
        return (request, response, ex) -> {
            response.setHeader("WWW-Authenticate", "ApiKey header=\"X-API-Key\"");
            write(response, objectMapper, HttpStatus.UNAUTHORIZED, "A valid X-API-Key header is required");
        };
    }

    @Bean
    AccessDeniedHandler problemDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, ex) ->
                write(response, objectMapper, HttpStatus.FORBIDDEN, "This API key does not have the required scope");
    }

    private static void write(jakarta.servlet.http.HttpServletResponse response, ObjectMapper objectMapper,
                              HttpStatus status, String detail) throws java.io.IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
    }
}
