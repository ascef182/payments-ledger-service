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
            return new ProviderTransaction(
                    cell(cells, header, ID),
                    cell(cells, header, CATEGORY).toLowerCase(Locale.ROOT),
                    currency,
                    MoneyAmounts.toMinorUnits(cell(cells, header, GROSS), currency),
                    MoneyAmounts.toMinorUnits(cell(cells, header, FEE), currency),
                    emptyToNull(cell(cells, header, PAYMENT_INTENT)),
                    date(cell(cells, header, CREATED)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("line " + lineNumber + ": " + e.getMessage(), e);
        }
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
