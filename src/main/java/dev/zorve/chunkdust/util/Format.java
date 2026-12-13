package dev.zorve.chunkdust.util;

import java.time.Duration;
import java.util.Locale;

/** Number, size and duration formatting for chat. */
public final class Format {

    private Format() {
    }

    /** 12345 -> "12,345". */
    public static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    /** Bytes in a short human form: "812 B", "4.0 KB", "45.2 MB", "1.3 GB". */
    public static String bytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    /** A wall-clock duration: "850 ms", "12s", "3m 5s", "1h 2m". */
    public static String duration(Duration duration) {
        long millis = Math.max(0, duration.toMillis());
        if (millis < 1000) {
            return millis + " ms";
        }
        long seconds = millis / 1000;
        if (seconds < 60) {
            return seconds + "s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "m " + (seconds % 60) + "s";
        }
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }
}
