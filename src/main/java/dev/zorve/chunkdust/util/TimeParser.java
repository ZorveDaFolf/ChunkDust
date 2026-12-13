package dev.zorve.chunkdust.util;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Parses and formats durations measured in game ticks (20 ticks = 1 second).
 *
 * <p>Accepted input looks like {@code 300}, {@code 30s}, {@code 5m}, {@code 1h30m},
 * {@code 1m 30s}, {@code 1.5m} or {@code 6000t}. A plain number means seconds.
 */
public final class TimeParser {

    public static final long TICKS_PER_SECOND = 20L;
    public static final long TICKS_PER_MINUTE = TICKS_PER_SECOND * 60L;
    public static final long TICKS_PER_HOUR = TICKS_PER_MINUTE * 60L;
    public static final long TICKS_PER_DAY = TICKS_PER_HOUR * 24L;

    private static final String UNIT_HINT = "Use t, s, m, h or d.";
    private static final BigDecimal MAX_TICKS = BigDecimal.valueOf(Long.MAX_VALUE);

    /** Units from largest to smallest, shared by both formatters. */
    private static final Unit[] UNITS = {
        new Unit('d', TICKS_PER_DAY, "day", "days"),
        new Unit('h', TICKS_PER_HOUR, "hour", "hours"),
        new Unit('m', TICKS_PER_MINUTE, "minute", "minutes"),
        new Unit('s', TICKS_PER_SECOND, "second", "seconds"),
        new Unit('t', 1L, "tick", "ticks"),
    };

    private record Unit(char symbol, long ticks, String singular, String plural) {
        String describe(long amount) {
            return amount + " " + (amount == 1 ? singular : plural);
        }
    }

    private TimeParser() {
    }

    /**
     * Parses a duration into game ticks.
     *
     * @param input text such as {@code 5m}, {@code 1h30m}, {@code 6000t} or {@code 300} (seconds)
     * @return the duration in ticks, never negative
     * @throws IllegalArgumentException if the input is missing, malformed, negative,
     *         not a whole number of ticks or too large
     */
    public static long parseTicks(String input) {
        if (input == null) {
            throw new IllegalArgumentException("No time given. Try something like 5m or 30s.");
        }
        String text = input.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            throw new IllegalArgumentException("No time given. Try something like 5m or 30s.");
        }
        String original = input.trim();

        BigDecimal total = BigDecimal.ZERO;
        boolean[] seen = new boolean[UNITS.length];
        int parts = 0;
        int i = 0;
        int length = text.length();

        while (i < length) {
            while (i < length && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i >= length) {
                break;
            }
            char first = text.charAt(i);
            if (first == '-') {
                throw new IllegalArgumentException("Time can't be negative: '" + original + "'.");
            }
            if (!isDigit(first)) {
                throw new IllegalArgumentException(
                    "Expected a number at '" + original.substring(i) + "' in '" + original + "'.");
            }

            int numberStart = i;
            while (i < length && isDigit(text.charAt(i))) {
                i++;
            }
            if (i < length && text.charAt(i) == '.') {
                i++;
                int fractionStart = i;
                while (i < length && isDigit(text.charAt(i))) {
                    i++;
                }
                if (i == fractionStart) {
                    throw new IllegalArgumentException(
                        "Bad number '" + text.substring(numberStart, i) + "' in '" + original + "'.");
                }
            }
            String number = text.substring(numberStart, i);

            int unitStart = i;
            while (i < length && Character.isLetter(text.charAt(i))) {
                i++;
            }
            String unitText = text.substring(unitStart, i);
            parts++;

            Unit unit;
            int unitIndex;
            if (unitText.isEmpty()) {
                boolean atEnd = i >= length;
                if (parts == 1 && atEnd) {
                    // A plain number on its own means seconds.
                    unitIndex = 3;
                    unit = UNITS[unitIndex];
                } else if (!atEnd && !Character.isWhitespace(text.charAt(i))) {
                    throw new IllegalArgumentException(
                        "Unexpected '" + text.charAt(i) + "' in '" + original + "'. " + UNIT_HINT);
                } else {
                    throw new IllegalArgumentException(
                        "Missing unit after '" + number + "' in '" + original + "'. " + UNIT_HINT);
                }
            } else {
                unitIndex = unitIndex(unitText);
                if (unitIndex < 0) {
                    throw new IllegalArgumentException(
                        "Unknown time unit '" + unitText + "' in '" + original + "'. " + UNIT_HINT);
                }
                unit = UNITS[unitIndex];
            }

            if (seen[unitIndex]) {
                throw new IllegalArgumentException(
                    "Unit '" + unit.symbol() + "' is used more than once in '" + original + "'.");
            }
            seen[unitIndex] = true;

            BigDecimal value = new BigDecimal(number);
            if (unit.ticks() == 1L && value.stripTrailingZeros().scale() > 0) {
                throw new IllegalArgumentException(
                    "Ticks must be a whole number: '" + number + "t' in '" + original + "'.");
            }
            total = total.add(value.multiply(BigDecimal.valueOf(unit.ticks())));

            if (i < length && !Character.isWhitespace(text.charAt(i)) && !isDigit(text.charAt(i))) {
                throw new IllegalArgumentException(
                    "Unexpected '" + text.charAt(i) + "' in '" + original + "'. " + UNIT_HINT);
            }
        }

        BigDecimal stripped = total.stripTrailingZeros();
        if (stripped.scale() > 0) {
            throw new IllegalArgumentException(
                "'" + original + "' is not a whole number of ticks (1 tick = 0.05s).");
        }
        if (stripped.compareTo(MAX_TICKS) > 0) {
            throw new IllegalArgumentException("Time '" + original + "' is too large.");
        }
        return stripped.longValueExact();
    }

    /**
     * Describes a duration in plain English using at most the two largest non-zero units,
     * for example {@code 5 minutes}, {@code 1 hour 15 minutes} or {@code 1 second 10 ticks}.
     *
     * @param ticks duration in ticks, zero or more
     * @return a short readable description
     * @throws IllegalArgumentException if {@code ticks} is negative
     */
    public static String formatHuman(long ticks) {
        requireNotNegative(ticks);
        if (ticks == 0L) {
            return "0 seconds";
        }
        StringBuilder out = new StringBuilder();
        long rest = ticks;
        int shown = 0;
        for (Unit unit : UNITS) {
            long amount = rest / unit.ticks();
            rest %= unit.ticks();
            if (amount == 0L) {
                continue;
            }
            if (shown > 0) {
                out.append(' ');
            }
            out.append(unit.describe(amount));
            if (++shown == 2) {
                break;
            }
        }
        return out.toString();
    }

    /**
     * Formats a duration in the compact form that {@link #parseTicks(String)} accepts,
     * for example {@code 5m}, {@code 1h15m} or {@code 1s10t}. Every non-zero unit is
     * included, so the result always parses back to the same value.
     *
     * @param ticks duration in ticks, zero or more
     * @return compact text such as {@code 1d2m}
     * @throws IllegalArgumentException if {@code ticks} is negative
     */
    public static String formatCompact(long ticks) {
        requireNotNegative(ticks);
        if (ticks == 0L) {
            return "0s";
        }
        StringBuilder out = new StringBuilder();
        long rest = ticks;
        for (Unit unit : UNITS) {
            long amount = rest / unit.ticks();
            rest %= unit.ticks();
            if (amount != 0L) {
                out.append(amount).append(unit.symbol());
            }
        }
        return out.toString();
    }

    private static void requireNotNegative(long ticks) {
        if (ticks < 0L) {
            throw new IllegalArgumentException("Time can't be negative: " + ticks + " ticks.");
        }
    }

    private static int unitIndex(String unitText) {
        if (unitText.length() != 1) {
            return -1;
        }
        char symbol = unitText.charAt(0);
        for (int index = 0; index < UNITS.length; index++) {
            if (UNITS[index].symbol() == symbol) {
                return index;
            }
        }
        return -1;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
