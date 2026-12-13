package dev.zorve.chunkdust.protection;

import java.util.List;

/** Thrown when protected areas couldn't all be loaded, so nothing may be deleted. */
public final class ProtectionException extends Exception {

    private static final long serialVersionUID = 1L;

    private final List<String> problems;

    /** @param problems one line per failed source, like "GriefDefender: NoSuchMethodError ..." */
    public ProtectionException(List<String> problems) {
        super(String.join("; ", problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
