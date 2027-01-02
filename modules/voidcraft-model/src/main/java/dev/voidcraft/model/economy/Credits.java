package dev.voidcraft.model.economy;

import java.util.Locale;

/** Credits are counted in whole cents ({@link #CENTS_PER_CREDIT} to a credit) in a {@code long}. */
public final class Credits {

    /** Ledger cents in one credit. */
    public static final long CENTS_PER_CREDIT = 100;

    private Credits() {
    }

    /**
     * @param cents an amount in cents, negative allowed
     * @return it as a player reads it, {@code 1,234.56 cr}
     */
    public static String format(long cents) {
        String sign = cents < 0 ? "-" : "";
        long abs = Math.abs(cents);
        return String.format(Locale.ROOT, "%s%,d.%02d cr", sign, abs / CENTS_PER_CREDIT, abs % CENTS_PER_CREDIT);
    }

    /**
     * @param text a player's amount such as {@code 12}, {@code 12.5} or {@code 1,200.05}
     * @return it in cents
     * @throws IllegalArgumentException for anything else, more than two decimals included
     */
    public static long parse(String text) {
        String plain = text.trim().replace(",", "").toLowerCase(Locale.ROOT);
        if (plain.endsWith("cr")) {
            plain = plain.substring(0, plain.length() - 2).trim();
        }
        long multiplier = 1;
        if (plain.endsWith("k")) {
            multiplier = 1_000;
            plain = plain.substring(0, plain.length() - 1);
        } else if (plain.endsWith("m")) {
            multiplier = 1_000_000;
            plain = plain.substring(0, plain.length() - 1);
        }
        if (!plain.matches("\\d{1,12}(\\.\\d{1,2})?")) {
            throw new IllegalArgumentException("not an amount of credits: " + text);
        }
        int dot = plain.indexOf('.');
        long whole = Long.parseLong(dot < 0 ? plain : plain.substring(0, dot));
        long cents = 0;
        if (dot >= 0) {
            String fraction = plain.substring(dot + 1);
            cents = Long.parseLong(fraction.length() == 1 ? fraction + "0" : fraction);
        }
        return Math.multiplyExact(Math.addExact(Math.multiplyExact(whole, CENTS_PER_CREDIT), cents), multiplier);
    }
}
