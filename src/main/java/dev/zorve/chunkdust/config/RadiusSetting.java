package dev.zorve.chunkdust.config;

import java.util.Locale;

/**
 * A circle from the config: a radius in blocks and a center that is either the world spawn or fixed
 * block coordinates. A radius of 0 turns the setting off.
 */
public record RadiusSetting(int radius, boolean centerAtSpawn, int centerX, int centerZ) {

    public static final RadiusSetting OFF = new RadiusSetting(0, true, 0, 0);

    public boolean enabled() {
        return radius > 0;
    }

    /** Center x in blocks, using the given spawn when the center is "spawn". */
    public int resolveX(int spawnX) {
        return centerAtSpawn ? spawnX : centerX;
    }

    /** Center z in blocks, using the given spawn when the center is "spawn". */
    public int resolveZ(int spawnZ) {
        return centerAtSpawn ? spawnZ : centerZ;
    }

    /** The center as written in the config: "spawn" or "x, z". */
    public String centerText() {
        return centerAtSpawn ? "spawn" : centerX + ", " + centerZ;
    }

    /**
     * Parses a center: "spawn" or "x, z" (a space or comma between the numbers both work).
     *
     * @throws IllegalArgumentException with a message an admin can act on
     */
    public static RadiusSetting parseCenter(int radius, String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty() || value.toLowerCase(Locale.ROOT).equals("spawn")) {
            return new RadiusSetting(radius, true, 0, 0);
        }
        String[] parts = value.split("[,\\s]+");
        if (parts.length != 2) {
            throw new IllegalArgumentException("center must be \"spawn\" or \"x, z\", not \"" + value + "\".");
        }
        try {
            return new RadiusSetting(radius, false, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("center must be \"spawn\" or \"x, z\", not \"" + value + "\".");
        }
    }
}
