package dev.zorve.chunkdust.region;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Region coordinates, as in {@code r.<x>.<z>.mca}. Each region holds 32x32 chunks. */
public record RegionPos(int x, int z) {

    /** Only the exact form the game writes: no leading zeros, no "-0". */
    private static final Pattern MCA_NAME =
            Pattern.compile("^r\\.(0|-?[1-9]\\d{0,8})\\.(0|-?[1-9]\\d{0,8})\\.mca$");

    /** Parses a region file name like {@code r.-1.3.mca}. Anything else gives an empty result. */
    public static Optional<RegionPos> parseFileName(String fileName) {
        Matcher m = MCA_NAME.matcher(fileName);
        if (!m.matches()) {
            return Optional.empty();
        }
        return Optional.of(new RegionPos(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))));
    }

    public static RegionPos ofChunk(int chunkX, int chunkZ) {
        return new RegionPos(chunkX >> 5, chunkZ >> 5);
    }

    public String fileName() {
        return "r." + x + "." + z + ".mca";
    }

    /** Index of a chunk inside its region file header (0 to 1023). */
    public static int chunkIndex(int chunkX, int chunkZ) {
        return (chunkX & 31) + (chunkZ & 31) * 32;
    }

    /** Absolute chunk x for a header index of this region. */
    public int chunkX(int index) {
        return (x << 5) + (index & 31);
    }

    /** Absolute chunk z for a header index of this region. */
    public int chunkZ(int index) {
        return (z << 5) + (index >> 5);
    }
}
