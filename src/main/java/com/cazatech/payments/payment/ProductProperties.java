package com.cazatech.payments.payment;

import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The products that charge through this service. A payment carries its product in the
 * provider metadata ({@code metadata.product}); anything unknown is booked as "unassigned"
 * so the money is never lost, only flagged.
 */
@ConfigurationProperties("app")
public record ProductProperties(List<String> products) {

    public static final String UNASSIGNED = "unassigned";

    public ProductProperties {
        products = products == null ? List.of()
                : products.stream().map(p -> p.trim().toLowerCase(Locale.ROOT)).filter(p -> !p.isEmpty()).toList();
    }

    public String resolve(String raw) {
        if (raw == null) {
            return UNASSIGNED;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return products.contains(normalized) ? normalized : UNASSIGNED;
    }
}
