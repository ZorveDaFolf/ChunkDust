package dev.zorve.chunkdust.protection;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.zorve.chunkdust.scan.ProtectionIndex;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every protected area the live server knew about at one moment: claims, manual zones, force-loaded
 * chunks and player points. It's plain data, so it can be handed to scan threads and saved to disk for a
 * trim that runs at the next startup, when the claim plugins aren't loaded yet.
 *
 * <p>Areas are stored as the source reported them; padding is applied when a lookup is built.
 */
public record ProtectionSnapshot(Instant takenAt, List<SourceSnapshot> sources) {

    /** Version of the JSON layout, stored as {@code "format"}. */
    public static final int FORMAT = 1;

    public ProtectionSnapshot {
        sources = List.copyOf(sources);
    }

    /** A snapshot with nothing in it. */
    public static ProtectionSnapshot empty(Instant takenAt) {
        return new ProtectionSnapshot(takenAt, List.of());
    }

    /** The source with this id, or null. */
    public SourceSnapshot source(String id) {
        for (SourceSnapshot source : sources) {
            if (source.id().equals(id)) {
                return source;
            }
        }
        return null;
    }

    /**
     * Everything in this snapshot plus everything in {@code newer}. Sources with the same id are merged
     * (all areas of both, the larger padding), so an area that was protected in either snapshot stays
     * protected. Used when the server stops: claims made and logouts that happened after a trim was queued
     * are added, and nothing that was protected at queue time is dropped.
     */
    public ProtectionSnapshot union(ProtectionSnapshot newer) {
        Map<String, SourceSnapshot> merged = new LinkedHashMap<>();
        for (SourceSnapshot source : sources) {
            merged.put(source.id(), source);
        }
        for (SourceSnapshot source : newer.sources()) {
            SourceSnapshot old = merged.get(source.id());
            if (old == null) {
                merged.put(source.id(), source);
                continue;
            }
            LinkedHashSet<ChunkRect> areas = new LinkedHashSet<>(old.areas());
            areas.addAll(source.areas());
            merged.put(source.id(), new SourceSnapshot(old.id(), old.name(), old.verdict(),
                    Math.max(old.padding(), source.padding()), old.perArea() || source.perArea(),
                    new ArrayList<>(areas)));
        }
        Instant latest = newer.takenAt().isAfter(takenAt) ? newer.takenAt() : takenAt;
        return new ProtectionSnapshot(latest, new ArrayList<>(merged.values()));
    }

    /** One line per source for reports: id, name, area count and padding. */
    public List<ProtectionSummary> summaries() {
        List<ProtectionSummary> list = new ArrayList<>(sources.size());
        for (SourceSnapshot source : sources) {
            list.add(new ProtectionSummary(source.id(), source.name(), source.areas().size(), source.padding()));
        }
        return List.copyOf(list);
    }

    /**
     * Builds a thread-safe lookup of every area in one world, with each source's padding applied.
     *
     * @param worldId   the world's UUID (may be null, then names are compared)
     * @param worldName the world's name
     */
    public ProtectionIndex indexFor(UUID worldId, String worldName) {
        List<Map.Entry<ChunkRect, ProtectionIndex.Match>> areas = new ArrayList<>();
        for (SourceSnapshot source : sources) {
            for (ChunkRect area : source.areas()) {
                if (area.inWorld(worldId, worldName)) {
                    ProtectionIndex.Match match = new ProtectionIndex.Match(source.verdict(),
                            source.reportSource(area), area.label());
                    areas.add(new AbstractMap.SimpleImmutableEntry<>(area.padded(source.padding()), match));
                }
            }
        }
        return areas.isEmpty() ? ProtectionIndex.NONE : new RectIndex(areas);
    }

    // ---- JSON ----

    /** Writes the snapshot to a file (temp file plus atomic move). */
    public void save(Path file) throws IOException {
        AtomicFiles.write(file, this::write);
    }

    /**
     * Reads a snapshot written by {@link #save}. Anything unexpected is an error: a snapshot that can't be
     * read completely must never be mistaken for "nothing is protected".
     *
     * @throws IOException if the file is missing, broken or from a newer version
     */
    public static ProtectionSnapshot load(Path file) throws IOException {
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return read(in);
        }
    }

    /** Writes the snapshot as JSON. Streams, so big snapshots need little extra memory. */
    public void write(Writer out) throws IOException {
        JsonWriter json = new JsonWriter(out);
        json.setIndent(" ");
        json.setHtmlSafe(false);
        json.beginObject();
        json.name("format").value(FORMAT);
        json.name("takenAt").value(takenAt.toString());
        json.name("sources").beginArray();
        for (SourceSnapshot source : sources) {
            json.beginObject();
            json.name("id").value(source.id());
            json.name("name").value(source.name());
            json.name("verdict").value(source.verdict().name());
            json.name("padding").value(source.padding());
            json.name("perArea").value(source.perArea());
            json.name("areas").beginArray();
            for (ChunkRect area : source.areas()) {
                // One line per area keeps big files readable without wasting space.
                json.setIndent("");
                json.beginObject();
                if (area.worldId() != null) {
                    json.name("worldId").value(area.worldId().toString());
                }
                if (area.worldName() != null) {
                    json.name("world").value(area.worldName());
                }
                json.name("minX").value(area.minChunkX());
                json.name("minZ").value(area.minChunkZ());
                json.name("maxX").value(area.maxChunkX());
                json.name("maxZ").value(area.maxChunkZ());
                if (area.label() != null) {
                    json.name("label").value(area.label());
                }
                json.endObject();
                json.setIndent(" ");
            }
            json.endArray();
            json.endObject();
        }
        json.endArray();
        json.endObject();
        json.flush();
    }

    /** Reads JSON written by {@link #write}. */
    public static ProtectionSnapshot read(Reader in) throws IOException {
        JsonReader json = new JsonReader(in);
        try {
            Integer format = null;
            Instant takenAt = null;
            List<SourceSnapshot> sources = null;
            json.beginObject();
            while (json.hasNext()) {
                switch (json.nextName()) {
                    case "format" -> format = json.nextInt();
                    case "takenAt" -> takenAt = Instant.parse(json.nextString());
                    case "sources" -> sources = readSources(json);
                    default -> json.skipValue();
                }
            }
            json.endObject();
            if (json.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Unexpected data after the snapshot");
            }
            if (format == null) {
                throw new IOException("Not a protection snapshot (no format)");
            }
            if (format > FORMAT) {
                throw new IOException("The snapshot was written by a newer ChunkDust (format " + format + ")");
            }
            if (takenAt == null || sources == null) {
                throw new IOException("The snapshot is incomplete");
            }
            return new ProtectionSnapshot(takenAt, sources);
        } catch (IllegalStateException | IllegalArgumentException | DateTimeException e) {
            // Gson reports wrong token types as IllegalStateException, bad numbers as NumberFormatException.
            throw new IOException("The snapshot is broken: " + e.getMessage(), e);
        }
    }

    private static List<SourceSnapshot> readSources(JsonReader json) throws IOException {
        List<SourceSnapshot> sources = new ArrayList<>();
        json.beginArray();
        while (json.hasNext()) {
            String id = null;
            String name = null;
            Verdict verdict = null;
            Integer padding = null;
            boolean perArea = false;
            List<ChunkRect> areas = null;
            List<RawArea> raw = null;
            json.beginObject();
            while (json.hasNext()) {
                switch (json.nextName()) {
                    case "id" -> id = json.nextString();
                    case "name" -> name = json.nextString();
                    case "verdict" -> verdict = Verdict.valueOf(json.nextString());
                    case "padding" -> padding = json.nextInt();
                    case "perArea" -> perArea = json.nextBoolean();
                    case "areas" -> raw = readAreas(json);
                    default -> json.skipValue();
                }
            }
            json.endObject();
            if (id == null || name == null || verdict == null || padding == null || raw == null) {
                throw new IOException("A source in the snapshot is incomplete");
            }
            areas = new ArrayList<>(raw.size());
            for (RawArea area : raw) {
                areas.add(area.toRect(id));
            }
            sources.add(new SourceSnapshot(id, name, verdict, padding, perArea, areas));
        }
        json.endArray();
        return sources;
    }

    private record RawArea(UUID worldId, String world, int minX, int minZ, int maxX, int maxZ, String label) {
        ChunkRect toRect(String source) {
            return new ChunkRect(worldId, world, minX, minZ, maxX, maxZ, source, label);
        }
    }

    private static List<RawArea> readAreas(JsonReader json) throws IOException {
        List<RawArea> areas = new ArrayList<>();
        json.beginArray();
        while (json.hasNext()) {
            UUID worldId = null;
            String world = null;
            Integer minX = null;
            Integer minZ = null;
            Integer maxX = null;
            Integer maxZ = null;
            String label = null;
            json.beginObject();
            while (json.hasNext()) {
                switch (json.nextName()) {
                    case "worldId" -> worldId = UUID.fromString(json.nextString());
                    case "world" -> world = json.nextString();
                    case "minX" -> minX = json.nextInt();
                    case "minZ" -> minZ = json.nextInt();
                    case "maxX" -> maxX = json.nextInt();
                    case "maxZ" -> maxZ = json.nextInt();
                    case "label" -> label = json.nextString();
                    default -> json.skipValue();
                }
            }
            json.endObject();
            if (minX == null || minZ == null || maxX == null || maxZ == null || (worldId == null && world == null)) {
                throw new IOException("An area in the snapshot is incomplete");
            }
            areas.add(new RawArea(worldId, world, minX, minZ, maxX, maxZ, label));
        }
        json.endArray();
        return areas;
    }
}
