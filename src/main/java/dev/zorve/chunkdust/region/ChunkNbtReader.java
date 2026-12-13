package dev.zorve.chunkdust.region;

import dev.zorve.chunkdust.nbt.NbtFormatException;
import dev.zorve.chunkdust.nbt.NbtInput;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Pulls {@link ChunkData} out of an uncompressed chunk NBT stream without building the tree.
 * Supports the 1.18+ layout (fields at the root) and the older layout (fields inside "Level").
 * Stops reading as soon as everything it needs has been found.
 */
public final class ChunkNbtReader {

    private ChunkNbtReader() {
    }

    /**
     * @param in                 uncompressed chunk NBT, starting at the root tag type
     * @param readBlockEntities  also collect block entity ids (slower: the list has to be walked)
     */
    public static ChunkData read(InputStream in, boolean readBlockEntities) throws IOException {
        NbtInput nbt = new NbtInput(in);
        int rootType = nbt.readType();
        if (rootType != NbtInput.COMPOUND) {
            throw new NbtFormatException("Chunk root is tag type " + rootType + ", expected a compound");
        }
        nbt.skipString(); // root name, normally empty
        Fields fields = new Fields(readBlockEntities);
        readCompound(nbt, fields, false, 1);
        return fields.build();
    }

    private static void readCompound(NbtInput nbt, Fields fields, boolean inLevel, int depth) throws IOException {
        while (!fields.complete()) {
            int type = nbt.readType();
            if (type == NbtInput.END) {
                return;
            }
            String name = nbt.readString();
            switch (name) {
                case "DataVersion" -> {
                    // DataVersion always sits at the root, also in the old layout.
                    if (!inLevel && NbtInput.isInteger(type)) {
                        fields.dataVersion = (int) nbt.readInteger(type);
                        fields.hasDataVersion = true;
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                case "InhabitedTime" -> {
                    if (NbtInput.isInteger(type)) {
                        fields.inhabitedTime = nbt.readInteger(type);
                        fields.hasInhabitedTime = true;
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                // 26.4 renamed the root "Status" to "status"; older chunks keep the capital S.
                case "Status", "status" -> {
                    if (type == NbtInput.STRING) {
                        fields.status = nbt.readString();
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                case "xPos" -> {
                    if (NbtInput.isInteger(type)) {
                        fields.xPos = (int) nbt.readInteger(type);
                        fields.hasX = true;
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                case "zPos" -> {
                    if (NbtInput.isInteger(type)) {
                        fields.zPos = (int) nbt.readInteger(type);
                        fields.hasZ = true;
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                case "Level" -> {
                    if (!inLevel && type == NbtInput.COMPOUND) {
                        fields.legacyLayout = true;
                        readCompound(nbt, fields, true, depth + 1);
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                case "block_entities", "TileEntities" -> {
                    boolean expectedHere = name.equals("block_entities") ? !inLevel : inLevel;
                    if (fields.wantBlockEntities && expectedHere && type == NbtInput.LIST) {
                        readBlockEntityIds(nbt, fields, depth);
                    } else {
                        nbt.skipPayload(type, depth);
                    }
                }
                default -> nbt.skipPayload(type, depth);
            }
        }
    }

    private static void readBlockEntityIds(NbtInput nbt, Fields fields, int depth) throws IOException {
        NbtInput.ListHeader header = nbt.readListHeader();
        fields.hasBlockEntities = true;
        if (header.elementType() != NbtInput.COMPOUND) {
            for (int i = 0; i < header.length(); i++) {
                nbt.skipPayload(header.elementType(), depth + 1);
            }
            return;
        }
        for (int i = 0; i < header.length(); i++) {
            while (true) {
                int type = nbt.readType();
                if (type == NbtInput.END) {
                    break;
                }
                String name = nbt.readString();
                if (type == NbtInput.STRING && name.equals("id")) {
                    fields.blockEntityIds.add(nbt.readString());
                } else {
                    nbt.skipPayload(type, depth + 2);
                }
            }
        }
    }

    private static final class Fields {
        final boolean wantBlockEntities;
        boolean hasDataVersion;
        int dataVersion = -1;
        boolean hasX;
        boolean hasZ;
        int xPos;
        int zPos;
        boolean hasInhabitedTime;
        long inhabitedTime;
        String status;
        boolean legacyLayout;
        boolean hasBlockEntities;
        final List<String> blockEntityIds = new ArrayList<>();

        Fields(boolean wantBlockEntities) {
            this.wantBlockEntities = wantBlockEntities;
        }

        boolean complete() {
            return hasDataVersion && hasX && hasZ && hasInhabitedTime && status != null
                    && (!wantBlockEntities || hasBlockEntities);
        }

        ChunkData build() {
            return new ChunkData(dataVersion, hasX && hasZ, xPos, zPos,
                    hasInhabitedTime, inhabitedTime, status, legacyLayout, blockEntityIds);
        }
    }
}
