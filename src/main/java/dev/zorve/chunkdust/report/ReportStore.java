package dev.zorve.chunkdust.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.protection.ProtectionSummary;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.util.AtomicFiles;
import dev.zorve.chunkdust.util.TimeParser;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Saves scan summaries as JSON files in {@code plugins/ChunkDust/reports} and reads them back.
 * Doesn't touch the Bukkit API, so it can run on any thread.
 *
 * <p>Report ids look like {@code 2026-12-13_14-55-03}, optionally with a {@code -2}, {@code -3} ...
 * suffix when two reports start in the same second. The summary of a report is {@code <id>.json}.
 */
public final class ReportStore {

    /**
     * Version of the summary JSON layout, stored as {@code "format"}. Format 2 added {@code "protections"}
     * and {@code "protectionWarnings"}; readers treat both as optional, so format 1 reports still load.
     */
    public static final int FORMAT = 2;

    /** Matches a whole report id. Group 1 is the timestamp, group 2 the optional counter. */
    public static final Pattern ID_PATTERN =
            Pattern.compile("(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})(?:-(\\d+))?");

    /** Suffixes of per-chunk exports that belong to a report, removed together with it. */
    static final String CSV_EXPORT_SUFFIX = "-chunks.csv";
    static final String JSON_EXPORT_SUFFIX = "-chunks.json";

    private static final String SUMMARY_SUFFIX = ".json";
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss");
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .disableHtmlEscaping()
            .create();

    /** Oldest first: timestamp text, then the counter (no counter counts as 1). */
    private static final Comparator<String> ID_ORDER = Comparator
            .comparing((String id) -> idMatcher(id).group(1))
            .thenComparingLong(ReportStore::idCounter);

    private final Path reportsDir;

    /** @param reportsDir folder that holds the reports, created on the first save */
    public ReportStore(Path reportsDir) {
        this.reportsDir = reportsDir;
    }

    public Path reportsDir() {
        return reportsDir;
    }

    /** Whether the text is a well-formed report id (also rules out path tricks like {@code ../x}). */
    public static boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    /** A report id for the given time, like {@code 2026-12-13_14-55-03}. */
    public static String newId(Instant time, ZoneId zone) {
        return ID_FORMAT.format(time.atZone(zone));
    }

    /**
     * Like {@link #newId(Instant, ZoneId)}, but appends {@code -2}, {@code -3} ... while a report with
     * that id already exists in this folder.
     */
    public String uniqueId(Instant time, ZoneId zone) {
        String base = newId(time, zone);
        String id = base;
        for (int n = 2; Files.exists(summaryFile(id)); n++) {
            id = base + "-" + n;
        }
        return id;
    }

    /** Where the summary of a report lives (the id must be valid). */
    public Path summaryFile(String id) {
        requireValidId(id);
        return reportsDir.resolve(id + SUMMARY_SUFFIX);
    }

    /**
     * Writes the summary of a scan to {@code <id>.json} (temp file plus atomic move), then deletes the
     * oldest reports so at most {@code keep} summaries remain. Pruning only touches files named after a
     * report id: summaries and their {@code -chunks.csv} / {@code -chunks.json} exports.
     *
     * @param keep how many summaries to keep; values below 1 count as 1, so the new report stays
     * @return the JSON that was written
     * @throws IllegalArgumentException if the result's id isn't a valid report id
     */
    public JsonObject save(ScanResult result, int keep) throws IOException {
        return save(result, keep, null);
    }

    /**
     * Same as {@link #save(ScanResult, int)} for the report of a trim that ran at startup: the type is
     * {@code "trim"} and {@code trim} (what was actually deleted) is stored under that key.
     *
     * @param trim null for a plain scan report
     */
    public JsonObject save(ScanResult result, int keep, JsonObject trim) throws IOException {
        requireValidId(result.id());
        JsonObject json = toJson(result);
        if (trim != null) {
            json.addProperty("type", "trim");
            json.add("trim", trim);
        }
        Files.createDirectories(reportsDir);
        writeAtomically(summaryFile(result.id()), out -> GSON.toJson(json, out));
        prune(Math.max(1, keep));
        return json;
    }

    /**
     * Reads a saved summary.
     *
     * @return the summary, or empty if there is no such report or the id isn't a valid report id
     * @throws IOException if the file exists but can't be read or isn't a JSON object
     */
    public Optional<JsonObject> load(String id) throws IOException {
        if (!isValidId(id)) {
            return Optional.empty();
        }
        Path file = summaryFile(id);
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement element = JsonParser.parseReader(in);
            if (!element.isJsonObject()) {
                throw new IOException("Report " + id + " is not a JSON object");
            }
            return Optional.of(element.getAsJsonObject());
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (JsonParseException e) {
            throw new IOException("Report " + id + " is not valid JSON: " + e.getMessage(), e);
        }
    }

    /**
     * Ids of all saved summaries, newest first. Empty if the folder doesn't exist.
     *
     * @throws IOException if the folder can't be listed
     */
    public List<String> listIds() throws IOException {
        return List.copyOf(summaryIdsOldestFirst().reversed());
    }

    /**
     * Id of the newest saved summary, if any.
     *
     * @throws IOException if the folder can't be listed
     */
    public Optional<String> latestId() throws IOException {
        List<String> ids = summaryIdsOldestFirst();
        return ids.isEmpty() ? Optional.empty() : Optional.of(ids.getLast());
    }

    /** Builds the summary JSON of a scan without writing it. */
    public static JsonObject toJson(ScanResult result) {
        JsonObject json = new JsonObject();
        json.addProperty("format", FORMAT);
        json.addProperty("type", "scan");
        json.addProperty("id", result.id());
        json.addProperty("state", result.state() == null ? null : result.state().name());
        json.addProperty("startedBy", result.startedBy());
        json.addProperty("startedAt", result.startedAt() == null ? null : result.startedAt().toString());
        json.addProperty("finishedAt", result.finishedAt() == null ? null : result.finishedAt().toString());
        long duration = result.startedAt() == null || result.finishedAt() == null
                ? 0L
                : Math.max(0L, Duration.between(result.startedAt(), result.finishedAt()).toMillis());
        json.addProperty("durationMillis", duration);

        JsonObject totals = new JsonObject();
        totals.addProperty("chunks", result.totalChunks());
        totals.addProperty("toDelete", result.toDelete());
        totals.addProperty("kept", result.kept());
        totals.addProperty("unreadable", result.unreadable());
        totals.addProperty("bytesFreed", result.bytesFreed());
        json.add("totals", totals);

        JsonArray protections = new JsonArray();
        for (ProtectionSummary summary : result.protections()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", summary.id());
            entry.addProperty("name", summary.name());
            entry.addProperty("areas", summary.areas());
            entry.addProperty("padding", summary.padding());
            protections.add(entry);
        }
        json.add("protections", protections);
        json.add("protectionWarnings", stringArray(result.protectionWarnings()));

        JsonArray worlds = new JsonArray();
        for (WorldScanResult world : result.worlds()) {
            worlds.add(worldJson(world));
        }
        json.add("worlds", worlds);
        return json;
    }

    private static JsonObject worldJson(WorldScanResult world) {
        WorldTarget target = world.target();
        JsonObject json = new JsonObject();
        json.addProperty("name", world.worldName());
        json.addProperty("uuid", target.worldId() == null ? null : target.worldId().toString());
        json.addProperty("environment", target.environment() == null ? null : target.environment().name());
        json.addProperty("folder", target.folder() == null
                ? null
                : target.folder().path().toAbsolutePath().normalize().toString());
        json.add("settings", settingsJson(world.settings()));
        json.addProperty("regionFiles", world.regionFiles());
        json.addProperty("regionBytes", world.regionBytes());
        json.addProperty("chunks", world.totalChunks());
        json.addProperty("toDelete", world.toDelete());
        json.addProperty("kept", world.kept());
        json.addProperty("unreadable", world.unreadable());
        json.addProperty("bytesFreed", world.bytesFreed());

        JsonObject counts = new JsonObject();
        for (Map.Entry<Verdict, Long> entry : world.counts().entrySet()) {
            counts.addProperty(entry.getKey().name(), entry.getValue());
        }
        json.add("counts", counts);

        JsonObject keptBySource = new JsonObject();
        for (Map.Entry<String, Long> entry : new TreeMap<>(world.keptBySource()).entrySet()) {
            keptBySource.addProperty(entry.getKey(), entry.getValue());
        }
        json.add("keptBySource", keptBySource);

        json.addProperty("problemCount", world.problemCount());
        json.add("problemSamples", stringArray(world.problemSamples()));
        json.add("errors", stringArray(world.errors()));
        return json;
    }

    private static JsonObject settingsJson(WorldSettings settings) {
        JsonObject json = new JsonObject();
        json.addProperty("enabled", settings.enabled());
        json.addProperty("threshold", TimeParser.formatCompact(settings.thresholdTicks()));
        json.addProperty("thresholdTicks", settings.thresholdTicks());
        json.addProperty("deleteUnfinishedChunks", settings.deleteUnfinishedChunks());
        json.addProperty("keepUnreadableChunks", settings.keepUnreadableChunks());
        json.addProperty("keepSpawnRadius", settings.keepSpawnRadius());
        json.add("keepRadius", radiusJson(settings.keepRadius()));
        json.add("maxRadius", radiusJson(settings.maxRadius()));
        return json;
    }

    private static JsonArray stringArray(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    private void prune(int keep) throws IOException {
        List<String> ids = summaryIdsOldestFirst();
        int excess = ids.size() - keep;
        for (int i = 0; i < excess; i++) {
            String id = ids.get(i);
            Files.deleteIfExists(reportsDir.resolve(id + SUMMARY_SUFFIX));
            Files.deleteIfExists(reportsDir.resolve(id + CSV_EXPORT_SUFFIX));
            Files.deleteIfExists(reportsDir.resolve(id + JSON_EXPORT_SUFFIX));
        }
    }

    private List<String> summaryIdsOldestFirst() throws IOException {
        if (!Files.isDirectory(reportsDir)) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        try (Stream<Path> files = Files.list(reportsDir)) {
            files.forEach(file -> {
                String name = file.getFileName().toString();
                if (name.endsWith(SUMMARY_SUFFIX) && Files.isRegularFile(file)) {
                    String id = name.substring(0, name.length() - SUMMARY_SUFFIX.length());
                    if (isValidId(id)) {
                        ids.add(id);
                    }
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        ids.sort(ID_ORDER);
        return ids;
    }

    private static Matcher idMatcher(String id) {
        Matcher m = ID_PATTERN.matcher(id);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a report id: " + id);
        }
        return m;
    }

    private static long idCounter(String id) {
        String counter = idMatcher(id).group(2);
        if (counter == null) {
            return 1L;
        }
        try {
            return Long.parseLong(counter);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    static void requireValidId(String id) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("Not a report id: " + id);
        }
    }

    /** See {@link AtomicFiles#write}. */
    static void writeAtomically(Path target, AtomicFiles.WriterAction action) throws IOException {
        AtomicFiles.write(target, action);
    }

    private static JsonObject radiusJson(dev.zorve.chunkdust.config.RadiusSetting radius) {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius.radius());
        json.addProperty("center", radius.centerText());
        return json;
    }
}
