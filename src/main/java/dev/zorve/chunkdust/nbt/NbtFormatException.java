package dev.zorve.chunkdust.nbt;

import java.io.IOException;

/** The data isn't valid NBT. */
public final class NbtFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public NbtFormatException(String message) {
        super(message);
    }
}
