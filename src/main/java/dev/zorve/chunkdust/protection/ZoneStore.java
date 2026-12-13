package dev.zorve.chunkdust.protection;

import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.util.AtomicFiles;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/**
 * The protected zones in {@code zones.yml}. Thread-safe: zones are changed from command threads and read
 * on the global region thread when a snapshot is taken.
 *
 * <p>If the file can't be read completely the store remembers the error and refuses to take snapshots or
 * change zones until it's fixed. Going on without the broken zones could delete what they protect, and
 * saving over the file would throw them away.
 */
public final class ZoneStore {

    private static final Comparator<Zone> BY_NAME = Comparator.comparing(z -> z.name().toLowerCase(Locale.ROOT));
    private static final List<String> HEADER = List.of(
            "ChunkDust protected zones. Manage them in game with /dust protect.",
            "Coordinates are chunk coordinates (block coordinate >> 4) and both corners are included.",
            "If you edit this file by hand, run /dust reload afterwards.");

    private final Path file;
    private List<Zone> zones = List.of();
    private String loadError;

    public ZoneStore(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    /**
     * (Re)reads the file. A missing file means no zones; a file that exists must have a {@code zones:}
     * section (it may be empty, {@code zones: {}}). Problems are kept in {@link #loadError()}.
     */
    public synchronized void load() {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            zones = List.of();
            loadError = null;
            return;
        } catch (IOException e) {
            zones = List.of();
            loadError = "couldn't read " + file.getFileName() + ": " + e.getMessage();
            return;
        }
        try {
            zones = parse(text);
            loadError = null;
        } catch (InvalidConfigurationException | RuntimeException e) {
            // RuntimeException covers SnakeYAML errors Bukkit doesn't wrap, e.g. an unknown !!tag.
            zones = List.of();
            loadError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }

    /** Why the file couldn't be read, or null if it's fine. */
    public synchronized String loadError() {
        return loadError;
    }

    /** All zones, sorted by name. */
    public synchronized List<Zone> zones() {
        return zones;
    }

    /** The zone with this name, ignoring case. */
    public synchronized Optional<Zone> find(String name) {
        for (Zone zone : zones) {
            if (zone.name().equalsIgnoreCase(name)) {
                return Optional.of(zone);
            }
        }
        return Optional.empty();
    }

    /**
     * Adds a zone and saves the file. Nothing changes if saving fails.
     *
     * @throws IllegalStateException    if the file couldn't be loaded (see {@link #loadError()})
     * @throws IllegalArgumentException if a zone with that name exists already
     */
    public synchronized void add(Zone zone) throws IOException {
        requireLoaded();
        if (find(zone.name()).isPresent()) {
            throw new IllegalArgumentException("A zone called " + zone.name() + " exists already");
        }
        List<Zone> updated = new ArrayList<>(zones);
        updated.add(zone);
        updated.sort(BY_NAME);
        write(updated);
        zones = List.copyOf(updated);
    }

    /**
     * Removes a zone and saves the file. Nothing changes if saving fails.
     *
     * @return the removed zone, or empty if there was none with that name
     * @throws IllegalStateException if the file couldn't be loaded (see {@link #loadError()})
     */
    public synchronized Optional<Zone> remove(String name) throws IOException {
        requireLoaded();
        Optional<Zone> zone = find(name);
        if (zone.isEmpty()) {
            return zone;
        }
        List<Zone> updated = new ArrayList<>(zones);
        updated.remove(zone.get());
        write(updated);
        zones = List.copyOf(updated);
        return zone;
    }

    /**
     * The zones of a snapshot, with every zone matched to a loaded world.
     *
     * @param source   the zones as a snapshot source (zones that couldn't be matched are left out)
     * @param problems zones that protect nothing right now; they stop a scan by default
     * @param warnings zones that were matched, but only by world name
     */
    public record ZoneSnapshot(SourceSnapshot source, List<String> problems, List<String> warnings) {
        public ZoneSnapshot {
            problems = List.copyOf(problems);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * The zones as a snapshot source. Zones get no padding: they protect exactly what the admin chose.
     *
     * <p>Every zone is matched to one of the loaded worlds: by UUID first, then by name (ignoring case,
     * like Bukkit does). A world whose UUID changed since the zone was made (restored without uid.dat,
     * converted by a host tool) is still the same world for the admin, so the zone follows the name and a
     * warning says so. A zone whose world isn't loaded at all gets a warning too: an unloaded world can't
     * be scanned or trimmed, so the zone has nothing to protect right now, and blocking every scan because
     * of an unloaded event or archive world would only get in the way.
     *
     * @param loadedWorlds every world loaded on the server, not only the ones being scanned
     */
    public synchronized ZoneSnapshot snapshot(Collection<WorldRef> loadedWorlds) {
        SourceSnapshot empty = new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true,
                List.of());
        if (loadError != null) {
            return new ZoneSnapshot(empty, List.of("zones.yml: " + loadError), List.of());
        }
        List<ChunkRect> areas = new ArrayList<>(zones.size());
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (Zone zone : zones) {
            WorldRef world = null;
            if (zone.worldId() != null) {
                for (WorldRef loaded : loadedWorlds) {
                    if (zone.worldId().equals(loaded.id())) {
                        world = loaded;
                        break;
                    }
                }
            }
            if (world == null && zone.worldName() != null) {
                for (WorldRef loaded : loadedWorlds) {
                    if (zone.worldName().equalsIgnoreCase(loaded.name())) {
                        world = loaded;
                        break;
                    }
                }
                if (world != null && zone.worldId() != null) {
                    warnings.add("zone " + zone.name() + ": the world " + world.name() + " has a different id than"
                            + " when the zone was made (restored or converted?). The zone still protects it.");
                }
            }
            if (world == null) {
                String named = zone.worldName() != null ? zone.worldName() : String.valueOf(zone.worldId());
                warnings.add("zone " + zone.name() + ": the world " + named + " isn't loaded, so this zone"
                        + " protects nothing right now. If that world was renamed, remove the zone with"
                        + " /dust protect remove " + zone.name() + " and add it again.");
                continue;
            }
            areas.add(new ChunkRect(world.id(), world.name(), zone.minChunkX(), zone.minChunkZ(), zone.maxChunkX(),
                    zone.maxChunkZ(), SourceSnapshot.ZONES, zone.name()));
        }
        return new ZoneSnapshot(new SourceSnapshot(SourceSnapshot.ZONES, "zone", Verdict.KEEP_MANUAL_ZONE, 0, true,
                areas), problems, warnings);
    }

    private void requireLoaded() {
        if (loadError != null) {
            throw new IllegalStateException(loadError);
        }
    }

    private void write(List<Zone> list) throws IOException {
        String text = toYaml(list);
        AtomicFiles.write(file, out -> out.write(text));
    }

    // ---- YAML ----

    static String toYaml(List<Zone> list) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(HEADER);
        ConfigurationSection root = yaml.createSection("zones");
        for (Zone zone : list) {
            ConfigurationSection s = root.createSection(zone.name());
            if (zone.worldName() != null) {
                s.set("world", zone.worldName());
            }
            if (zone.worldId() != null) {
                s.set("world-id", zone.worldId().toString());
            }
            s.set("min-x", zone.minChunkX());
            s.set("min-z", zone.minChunkZ());
            s.set("max-x", zone.maxChunkX());
            s.set("max-z", zone.maxChunkZ());
            s.set("created-by", zone.createdBy());
            s.set("created-at", zone.createdAt() == null ? null : zone.createdAt().toString());
        }
        return yaml.saveToString();
    }

    /**
     * Parses the file. Strict: one broken zone makes the whole file count as broken, because silently
     * skipping it would leave its area unprotected.
     */
    static List<Zone> parse(String text) throws InvalidConfigurationException {
        if (text.isBlank()) {
            throw new IllegalArgumentException("the file is empty (no zones is written as \"zones: {}\")");
        }
        rejectDuplicateKeys(text);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        if (!yaml.contains("zones")) {
            throw new IllegalArgumentException("there's no \"zones:\" section (no zones is written as"
                    + " \"zones: {}\")");
        }
        ConfigurationSection root = yaml.getConfigurationSection("zones");
        if (root == null) {
            throw new IllegalArgumentException("\"zones\" must be a section with one entry per zone");
        }
        List<Zone> list = new ArrayList<>();
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) {
                throw new IllegalArgumentException("zone " + name + " isn't a section");
            }
            if (!Zone.isValidName(name)) {
                throw new IllegalArgumentException("zone name \"" + name
                        + "\" can only use letters, digits, - and _ (up to 32 characters)");
            }
            for (Zone other : list) {
                if (other.name().equalsIgnoreCase(name)) {
                    throw new IllegalArgumentException("zone " + name + " is listed twice");
                }
            }
            UUID worldId = null;
            String rawId = s.getString("world-id");
            if (rawId != null && !rawId.isBlank()) {
                try {
                    worldId = UUID.fromString(rawId.trim());
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("zone " + name + ": world-id \"" + rawId + "\" isn't a UUID");
                }
            }
            String world = s.getString("world");
            if (worldId == null && (world == null || world.isBlank())) {
                throw new IllegalArgumentException("zone " + name + " has no world");
            }
            Instant createdAt = null;
            String rawTime = s.getString("created-at");
            if (rawTime != null && !rawTime.isBlank()) {
                try {
                    createdAt = Instant.parse(rawTime.trim());
                } catch (DateTimeException e) {
                    throw new IllegalArgumentException("zone " + name + ": created-at \"" + rawTime
                            + "\" isn't a time like 2026-12-13T14:55:03Z");
                }
            }
            list.add(new Zone(name, worldId, world, coordinate(s, name, "min-x"), coordinate(s, name, "min-z"),
                    coordinate(s, name, "max-x"), coordinate(s, name, "max-z"),
                    s.getString("created-by", "?"), createdAt));
        }
        list.sort(BY_NAME);
        return List.copyOf(list);
    }

    /**
     * Bukkit keeps only the last of two equal keys, which would make a zone (or a corner) disappear
     * without a word. Walks SnakeYAML's node tree first and refuses duplicates anywhere in the file.
     */
    static void rejectDuplicateKeys(String text) {
        Node root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).compose(new StringReader(text));
        } catch (YAMLException e) {
            // Bukkit reports syntax errors with a better message, let it.
            return;
        }
        checkDuplicates(root, "", Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static void checkDuplicates(Node node, String path, Set<Node> seen) {
        if (node == null || !seen.add(node)) {
            return;
        }
        if (node instanceof MappingNode mapping) {
            Set<String> keys = new HashSet<>();
            // Zone names must also be unique ignoring case.
            boolean ignoreCase = path.equals("zones");
            for (NodeTuple tuple : mapping.getValue()) {
                String key = tuple.getKeyNode() instanceof ScalarNode scalar ? scalar.getValue() : null;
                if (key != null) {
                    String compared = ignoreCase ? key.toLowerCase(Locale.ROOT) : key;
                    if (!keys.add(compared)) {
                        throw new IllegalArgumentException((path.isEmpty() ? "" : path + ".") + key
                                + " is listed twice");
                    }
                }
                checkDuplicates(tuple.getValueNode(), path.isEmpty() ? String.valueOf(key) : path + "." + key, seen);
            }
        } else if (node instanceof SequenceNode sequence) {
            for (Node item : sequence.getValue()) {
                checkDuplicates(item, path, seen);
            }
        }
    }

    private static int coordinate(ConfigurationSection s, String zone, String key) {
        if (!s.isInt(key)) {
            throw new IllegalArgumentException("zone " + zone + ": " + key + " is missing or not a whole number");
        }
        return s.getInt(key);
    }
}
