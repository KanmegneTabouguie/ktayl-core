package com.ktayl.core.policy.domain;

import java.time.LocalDate;
import java.util.Locale;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

public final class ContractNumber {
    private static final Pattern INPUT = Pattern.compile("([A-Za-z]{2})-?([0-9]{2})-?([0-9]{7})");

    private ContractNumber() {}

    static String issue(String product, LocalDate effective, ToIntFunction<String> nextSerial) {
        String line = switch (product.strip().toUpperCase(Locale.ROOT)) {
            case "COMM_PROP" -> "CP";
            case "MARINE" -> "MA";
            case "ENGINEERING" -> "EN";
            case "FIN_LINES" -> "FL";
            default -> "OT";
        };
        String prefix = String.format(Locale.ROOT, "%s-%02d", line, Math.floorMod(effective.getYear(), 100));
        int serial = nextSerial.applyAsInt(prefix);
        if (serial < 1 || serial > 9_999_999) {
            throw new IllegalStateException("Cannot allocate contract number for " + prefix);
        }
        return String.format(Locale.ROOT, "%s-%07d", prefix, serial);
    }

    public static String normalize(String input) {
        var match = INPUT.matcher(input.strip());
        if (!match.matches() || match.group(3).equals("0000000")) {
            throw new IllegalArgumentException("Expected contract_number like CP-26-0048291");
        }
        return match.group(1).toUpperCase(Locale.ROOT) + "-" + match.group(2) + "-" + match.group(3);
    }
}
