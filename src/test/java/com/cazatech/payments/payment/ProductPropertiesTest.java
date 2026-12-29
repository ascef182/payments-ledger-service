package com.cazatech.payments.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProductPropertiesTest {

    private final ProductProperties products = new ProductProperties(List.of(" Bladiq ", "crm"));

    @Test
    void resolvesKnownProductsCaseInsensitively() {
        assertThat(products.resolve("BLADIQ")).isEqualTo("bladiq");
        assertThat(products.resolve("crm")).isEqualTo("crm");
    }

    @Test
    void unknownOrMissingProductIsUnassigned() {
        assertThat(products.resolve("other")).isEqualTo(ProductProperties.UNASSIGNED);
        assertThat(products.resolve(null)).isEqualTo(ProductProperties.UNASSIGNED);
        assertThat(new ProductProperties(null).resolve("crm")).isEqualTo(ProductProperties.UNASSIGNED);
    }
}
