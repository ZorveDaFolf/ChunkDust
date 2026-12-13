package dev.zorve.chunkdust.trim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.bukkit.World;

/**
 * A trim queued on the live server, run on the next start before worlds load. Everything the run needs is
 * frozen in here (absolute folders, settings, spawn), because at that point there are no worlds, no config
 * reload and no other plugins to ask.
 *
 * @param id             job id, also the name of its journal and protection snapshot
 * @param scanId         the scan the admin confirmed
 * @param expectedChunks chunks the scan said would be deleted (the run reads the files again)
 * @param expectedBytes  space the scan said would be freed
 * @param timezone       for the run's report id
 * @param cancelled      cancelled after the run had started: only the regions already in the journal are
 *                       finished, nothing new is deleted
 */
public record TrimJob(String id, Instant createdAt, String createdBy, String scanId, long expectedChunks,
                      long expectedBytes, ZoneId timezone, Set<String> blockEntityIds, List<WorldEntry> worlds,
                      boolean cancelled) {

    /** Version of the JSON layout, stored as {@code "format"}. */
    public static final int FORMAT = 1;

    /** Job ids are used as file names, so they're kept to safe characters. */
    public static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /**
     * One world of the job.
     *
     * @param folder absolute path of the dimension folder that holds {@code region}, {@code entities}
     *               and {@code poi}
     */
    public record WorldEntry(String name, UUID uuid, World.Environment environment, Path folder,
                             WorldSettings settings, int spawnX, int spawnZ) {
        public WorldEntry {
            if (!folder.isAbsolute()) {
                throw new IllegalArgumentException("World folder must be absolute: " + folder);
            }
        }
    }

    public TrimJob {
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("Bad job id: " + id);
        }
        blockEntityIds = Set.copyOf(blockEntityIds);
        worlds = List.copyOf(worlds);
        if (worlds.isEmpty()) {
            throw new IllegalArgumentException("A job needs at least one world");
        }
    }

    public TrimJob asCancelled() {
        return new TrimJob(id, createdAt, createdBy, scanId, expectedChunks, expectedBytes, timezone,
                blockEntityIds, worlds, true);
    }

    public void save(Path file) throws IOException {
        JsonObject json = toJson();
        AtomicFiles.write(file, out -> GSON.toJson(json, out));
    }

    public static TrimJob load(Path file) throws IOException {
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(in);
            if (!root.isJsonObject()) {
                throw new IOException(file.getFileName() + " isn't a JSON object");
            }
            return fromJson(root.getAsJsonObject());
        } catch (JsonParseException | IllegalArgumentException | IllegalStateException | DateTimeException e) {
            throw new IOException(file.getFileName() + " can't be read: " + e.getMessage(), e);
        }
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("format", FORMAT);
        json.addProperty("type", "trim");
        json.addProperty("id", id);
        json.addProperty("createdAt", createdAt.toString());
        json.addProperty("createdBy", createdBy);
        json.addProperty("scanId", scanId);
        json.addProperty("expectedChunks", expectedChunks);
        json.addProperty("expectedBytes", expectedBytes);
        json.addProperty("timezone", timezone.getId());
        json.addProperty("cancelled", cancelled);
        JsonArray ids = new JsonArray();
        new TreeSet<>(blockEntityIds).forEach(ids::add);
        json.add("blockEntityIds", ids);
        JsonArray list = new JsonArray();
        for (WorldEntry world : worlds) {
            JsonObject w = new JsonObject();
            w.addProperty("name", world.name());
            w.addProperty("uuid", world.uuid() == null ? null : world.uuid().toString());
            w.addProperty("environment", world.environment().name());
            w.addProperty("folder", world.folder().toString());
            w.addProperty("spawnX", world.spawnX());
            w.addProperty("spawnZ", world.spawnZ());
            WorldSettings s = world.settings();
            JsonObject settings = new JsonObject();
            settings.addProperty("thresholdTicks", s.thresholdTicks());
            settings.addProperty("deleteUnfinishedChunks", s.deleteUnfinishedChunks());
            settings.addProperty("keepUnreadableChunks", s.keepUnreadableChunks());
            settings.addProperty("keepSpawnRadius", s.keepSpawnRadius());
            settings.add("keepRadius", radius(s.keepRadius()));
            settings.add("maxRadius", radius(s.maxRadius()));
            w.add("settings", settings);
            list.add(w);
        }
        json.add("worlds", list);
        return json;
    }

    private static JsonObject radius(RadiusSetting r) {
        JsonObject json = new JsonObject();
        json.addProperty("radius", r.radius());
        json.addProperty("center", r.centerText());
        return json;
    }

    static TrimJob fromJson(JsonObject json) throws IOException {
        int format = integer(json, "format");
        if (format != FORMAT) {
            throw new IOException("job format " + format + " isn't supported (expected " + FORMAT + ")");
        }
        if (!"trim".equals(string(json, "type"))) {
            throw new IOException("not a trim job");
        }
        Set<String> blockEntityIds = new TreeSet<>();
        for (JsonElement e : array(json, "blockEntityIds")) {
            blockEntityIds.add(primitive(e, "blockEntityIds").getAsString());
        }
        List<WorldEntry> worlds = new ArrayList<>();
        for (JsonElement e : array(json, "worlds")) {
            if (!e.isJsonObject()) {
                throw new IOException("worlds must hold objects");
            }
            JsonObject w = e.getAsJsonObject();
            JsonObject s = object(w, "settings");
            WorldSettings settings = new WorldSettings(true, longValue(s, "thresholdTicks"),
                    bool(s, "deleteUnfinishedChunks"), bool(s, "keepUnreadableChunks"),
                    integer(s, "keepSpawnRadius"), radius(object(s, "keepRadius")),
                    radius(object(s, "maxRadius")));
            if (settings.thresholdTicks() < 0 || settings.keepSpawnRadius() < 0) {
                throw new IOException("negative values in the settings of " + string(w, "name"));
            }
            String uuid = optionalString(w, "uuid");
            Path folder = Path.of(string(w, "folder"));
            if (!folder.isAbsolute()) {
                throw new IOException("the folder of " + string(w, "name") + " isn't an absolute path");
            }
            worlds.add(new WorldEntry(string(w, "name"), uuid == null ? null : UUID.fromString(uuid),
                    World.Environment.valueOf(string(w, "environment").toUpperCase(Locale.ROOT)), folder,
                    settings, integer(w, "spawnX"), integer(w, "spawnZ")));
        }
        if (worlds.isEmpty()) {
            throw new IOException("the job has no worlds");
        }
        String id = string(json, "id");
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IOException("bad job id " + id);
        }
        return new TrimJob(id, Instant.parse(string(json, "createdAt")), string(json, "createdBy"),
                string(json, "scanId"), longValue(json, "expectedChunks"), longValue(json, "expectedBytes"),
                ZoneId.of(string(json, "timezone")), blockEntityIds, worlds, bool(json, "cancelled"));
    }

    private static RadiusSetting radius(JsonObject json) throws IOException {
        int radius = integer(json, "radius");
        if (radius < 0) {
            throw new IOException("a radius can't be negative");
        }
        return RadiusSetting.parseCenter(radius, string(json, "center"));
    }

    private static JsonElement get(JsonObject json, String key) throws IOException {
        JsonElement e = json.get(key);
        if (e == null) {
            throw new IOException("\"" + key + "\" is missing");
        }
        return e;
    }

    private static JsonPrimitive primitive(JsonElement e, String key) throws IOException {
        if (!e.isJsonPrimitive()) {
            throw new IOException("\"" + key + "\" has the wrong type");
        }
        return e.getAsJsonPrimitive();
    }

    private static String string(JsonObject json, String key) throws IOException {
        JsonPrimitive p = primitive(get(json, key), key);
        if (!p.isString()) {
            throw new IOException("\"" + key + "\" must be text");
        }
        return p.getAsString();
    }

    private static String optionalString(JsonObject json, String key) throws IOException {
        JsonElement e = json.get(key);
        return e == null || e.isJsonNull() ? null : string(json, key);
    }

    private static long longValue(JsonObject json, String key) throws IOException {
        JsonPrimitive p = primitive(get(json, key), key);
        if (!p.isNumber()) {
            throw new IOException("\"" + key + "\" must be a number");
        }
        try {
            return p.getAsBigDecimal().longValueExact();
        } catch (ArithmeticException e) {
            throw new IOException("\"" + key + "\" must be a whole number");
        }
    }

    private static int integer(JsonObject json, String key) throws IOException {
        long value = longValue(json, key);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IOException("\"" + key + "\" is out of range");
        }
        return (int) value;
    }

    private static boolean bool(JsonObject json, String key) throws IOException {
        JsonPrimitive p = primitive(get(json, key), key);
        if (!p.isBoolean()) {
            throw new IOException("\"" + key + "\" must be true or false");
        }
        return p.getAsBoolean();
    }

    private static JsonArray array(JsonObject json, String key) throws IOException {
        JsonElement e = get(json, key);
        if (!e.isJsonArray()) {
            throw new IOException("\"" + key + "\" must be a list");
        }
        return e.getAsJsonArray();
    }

    private static JsonObject object(JsonObject json, String key) throws IOException {
        JsonElement e = get(json, key);
        if (!e.isJsonObject()) {
            throw new IOException("\"" + key + "\" must be an object");
        }
        return e.getAsJsonObject();
    }
}
