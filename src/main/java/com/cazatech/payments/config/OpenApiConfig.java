package com.cazatech.payments.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    static final String API_KEY_SCHEME = "apiKey";

    @Bean
    OpenAPI paymentsLedgerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Payments Ledger Service")
                        .version("v1")
                        .description("""
                                Receives payment provider webhooks exactly once, records every money \
                                movement in a double-entry ledger and reconciles it against the \
                                provider's balance report.""")
                        .license(new License().name("MIT")))
                .components(new Components().addSecuritySchemes(API_KEY_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-API-Key")))
                .addSecurityItem(new SecurityRequirement().addList(API_KEY_SCHEME));
    }
}
