package com.cazatech.payments.reconciliation;

import com.cazatech.payments.common.MoneyAmounts;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Reads Stripe's itemized balance report CSV ("Balance change from activity, itemized").
 * Columns are found by header name, so extra columns or a different order do not matter.
 * Amounts in the report are decimals in major units ("12.50") and are converted to cents.
 * When the report has {@code customer_facing_amount} and {@code customer_facing_currency}, those are
 * kept for matching, because the ledger stores the currency the customer paid.
 */
@Component
public class StripeBalanceReportParser {

    static final String ID = "balance_transaction_id";
    static final String CATEGORY = "reporting_category";
    static final String CURRENCY = "currency";
    static final String GROSS = "gross";
    static final String FEE = "fee";
    static final String PAYMENT_INTENT = "payment_intent_id";
    static final String CREATED = "created_utc";
    static final String CUSTOMER_AMOUNT = "customer_facing_amount";
    static final String CUSTOMER_CURRENCY = "customer_facing_currency";

    private static final List<String> REQUIRED = List.of(ID, CATEGORY, CURRENCY, GROSS, PAYMENT_INTENT);
    private static final int MAX_ROWS = 100_000;
    private static final DateTimeFormatter STRIPE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]");

    public List<ProviderTransaction> parse(InputStream input) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new IllegalArgumentException("the report is empty");
            }
            Map<String, Integer> header = header(splitCsvLine(stripBom(headerLine)));
            List<String> missing = REQUIRED.stream().filter(c -> !header.containsKey(c)).toList();
            if (!missing.isEmpty()) {
                throw new IllegalArgumentException("the report is missing column(s): " + String.join(", ", missing));
            }

            List<ProviderTransaction> rows = new ArrayList<>();
            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                if (rows.size() >= MAX_ROWS) {
                    throw new IllegalArgumentException("the report has more than " + MAX_ROWS + " rows");
                }
                rows.add(row(splitCsvLine(line), header, lineNumber));
            }
            return rows;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ProviderTransaction row(List<String> cells, Map<String, Integer> header, int lineNumber) {
        try {
            String currency = MoneyAmounts.currencyCode(cell(cells, header, CURRENCY));
            long gross = MoneyAmounts.toMinorUnits(cell(cells, header, GROSS), currency);
            String customerCurrency = customerCurrency(cells, header, currency);
            long customerAmount = customerAmount(cells, header, customerCurrency, currency, gross);
            return new ProviderTransaction(
                    cell(cells, header, ID),
                    cell(cells, header, CATEGORY).toLowerCase(Locale.ROOT),
                    currency,
                    gross,
                    MoneyAmounts.toMinorUnits(cell(cells, header, FEE), currency),
                    emptyToNull(cell(cells, header, PAYMENT_INTENT)),
                    date(cell(cells, header, CREATED)),
                    customerAmount,
                    customerCurrency);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("line " + lineNumber + ": " + e.getMessage(), e);
        }
    }

    /** The customer-facing currency when the report has it for this row, otherwise the settlement currency. */
    private static String customerCurrency(List<String> cells, Map<String, Integer> header, String settlement) {
        String value = cell(cells, header, CUSTOMER_CURRENCY);
        return value == null || value.isBlank() ? settlement : MoneyAmounts.currencyCode(value);
    }

    /**
     * The customer-facing amount when the report has it. Without it, the settlement gross is only
     * valid if the customer paid in the settlement currency; otherwise the row cannot be compared.
     */
    private static long customerAmount(List<String> cells, Map<String, Integer> header,
                                       String customerCurrency, String settlement, long gross) {
        String value = cell(cells, header, CUSTOMER_AMOUNT);
        if (value != null && !value.isBlank()) {
            return MoneyAmounts.toMinorUnits(value, customerCurrency);
        }
        if (customerCurrency.equals(settlement)) {
            return gross;
        }
        throw new IllegalArgumentException(CUSTOMER_AMOUNT + " is required for a row paid in " + customerCurrency);
    }

    private static Instant date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), STRIPE_DATE).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(value.trim());
            } catch (DateTimeParseException ignored) {
                throw new IllegalArgumentException("cannot read date '" + value + "'");
            }
        }
    }

    private static Map<String, Integer> header(List<String> names) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            index.putIfAbsent(names.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        return index;
    }

    private static String cell(List<String> cells, Map<String, Integer> header, String column) {
        Integer i = header.get(column);
        return i == null || i >= cells.size() ? null : cells.get(i).trim();
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String stripBom(String s) {
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    /** RFC 4180: commas split fields, quotes wrap fields, a doubled quote is a literal quote. */
    static List<String> splitCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        out.add(current.toString());
        return out;
    }
}
