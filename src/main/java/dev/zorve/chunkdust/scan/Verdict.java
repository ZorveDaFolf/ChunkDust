package dev.zorve.chunkdust.scan;

/** Why a chunk is kept or deleted. The order matches the checks in {@link ChunkRules}. */
public enum Verdict {
    KEEP_UNREADABLE(false, "unreadable"),
    KEEP_MANUAL_ZONE(false, "protected zone"),
    KEEP_SPAWN_RADIUS(false, "spawn radius"),
    KEEP_KEEP_RADIUS(false, "keep radius"),
    KEEP_FORCE_LOADED(false, "force-loaded"),
    KEEP_CLAIM(false, "claim"),
    KEEP_PLAYER_POINT(false, "player point"),
    KEEP_BLOCK_ENTITY(false, "block entity"),
    KEEP_INHABITED(false, "time above threshold"),
    DELETE_OUTSIDE_MAX_RADIUS(true, "outside max radius"),
    DELETE_UNREADABLE(true, "unreadable"),
    DELETE_UNFINISHED(true, "unfinished"),
    DELETE_BELOW_THRESHOLD(true, "time below threshold");

    private static final Verdict[] VALUES = values();

    private final boolean delete;
    private final String label;

    Verdict(boolean delete, String label) {
        this.delete = delete;
        this.label = label;
    }

    public boolean delete() {
        return delete;
    }

    /** Short English label for logs and fallback text. Chat text comes from messages.yml. */
    public String label() {
        return label;
    }

    /** Stored as ordinal + 1 so 0 can mean "no chunk". */
    public byte code() {
        return (byte) (ordinal() + 1);
    }

    public static Verdict fromCode(byte code) {
        return code == 0 ? null : VALUES[code - 1];
    }
}
