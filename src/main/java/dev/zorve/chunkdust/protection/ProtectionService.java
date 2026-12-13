package dev.zorve.chunkdust.protection;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.util.Tasks;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Takes protection snapshots on the live server: zones, force-loaded chunks, claim plugins and player
 * points. Everything is copied into plain data straight away, so scans never touch another plugin.
 */
public final class ProtectionService {

    /**
     * A finished snapshot.
     *
     * @param warnings things the admin should know: sources that failed while {@code abort-if-provider-fails}
     *                 is off (their areas are missing from the snapshot), claim plugins turned off in the
     *                 config, zones matched by world name only, player points in worlds that aren't loaded
     */
    public record Result(ProtectionSnapshot snapshot, List<String> warnings) {
        public Result {
            warnings = List.copyOf(warnings);
        }
    }

    /** How long {@code /dust check} reuses the saved positions of offline players. */
    static final Duration OFFLINE_CACHE_TTL = Duration.ofSeconds(60);

    /**
     * Offline players' points from the last read.
     *
     * @param skipped the players that were online then, so their points aren't in here
     */
    private record OfflineCache(ProtectionSettings settings, Instant takenAt, Set<UUID> skipped,
                                List<PlayerPoints.Point> points) {
    }

    private final ChunkDustPlugin plugin;
    private final ProtectionRegistry registry;
    private final ZoneStore zones;
    private volatile OfflineCache offlineCache;

    public ProtectionService(ChunkDustPlugin plugin) {
        this.plugin = plugin;
        Path pluginsFolder = plugin.getDataFolder().getAbsoluteFile().getParentFile().toPath();
        this.registry = new ProtectionRegistry(ProviderSpec.KNOWN,
                ProtectionRegistry.PluginLookup.bukkit(pluginsFolder),
                ProtectionRegistry.ProviderFactory.reflective(ProtectionService.class.getClassLoader()));
        this.zones = new ZoneStore(plugin.getDataFolder().toPath().resolve("zones.yml"));
        loadZones();
        // A player who logs out has a new logout point the cache doesn't know about yet.
        plugin.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onQuit(PlayerQuitEvent event) {
                offlineCache = null;
            }
        }, plugin);
    }

    public ProtectionRegistry registry() {
        return registry;
    }

    public ZoneStore zones() {
        return zones;
    }

    /** Reads zones.yml again and forgets cached player points (for /dust reload). */
    public void reload() {
        offlineCache = null;
        loadZones();
    }

    private void loadZones() {
        zones.load();
        String error = zones.loadError();
        if (error != null) {
            plugin.getLogger().severe("zones.yml couldn't be read: " + error
                    + ". Scans are blocked until it's fixed (then run /dust reload).");
        }
    }

    /**
     * Reads every claim plugin again, in every loaded world, to refresh {@link ProtectionRegistry#statuses()}.
     * Call on the global region thread.
     */
    public List<ProviderStatus> refreshProviders() {
        ProtectionRegistry.ClaimSnapshot claims =
                registry.snapshot(Bukkit.getWorlds(), plugin.pluginConfig().protection(), Instant.now(), true);
        logFailures(claims);
        return claims.statuses();
    }

    /** A snapshot for a scan: everything is read fresh. See {@link #snapshot(List, boolean)}. */
    public CompletableFuture<Result> snapshot(List<World> worlds) {
        return snapshot(worlds, false);
    }

    /**
     * Takes a snapshot of everything that protects chunks in the given worlds.
     *
     * <p>Call on the global region thread (the main thread on Paper): claim plugins, force-loaded chunks and
     * online players are read there. Offline players' saved data is then read on an async thread, where
     * the future completes.
     *
     * <p>If anything can't be read and {@code abort-if-provider-fails} is on (the default), the future
     * completes with a {@link ProtectionException}. It never completes with a snapshot that silently
     * misses a source.
     *
     * @param forCheck a quick snapshot for {@code /dust check}: offline players' points may come from a
     *                 read up to {@link #OFFLINE_CACHE_TTL} old (dropped when someone logs out), and the
     *                 provider statuses shown by {@code /dust providers} aren't touched
     */
    public CompletableFuture<Result> snapshot(List<World> worlds, boolean forCheck) {
        ProtectionSettings settings = plugin.pluginConfig().protection();
        Instant now = Instant.now();
        Set<UUID> worldIds = new HashSet<>();
        for (World world : worlds) {
            worldIds.add(world.getUID());
        }
        List<SourceSnapshot> sources = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> notices = new ArrayList<>();

        // Zones are matched against every loaded world, not only the ones scanned: a zone whose world is
        // gone protects nothing, and the admin should hear about it.
        ZoneStore.ZoneSnapshot zoneSnapshot = zones.snapshot(WorldRef.of(Bukkit.getWorlds()));
        sources.add(zoneSnapshot.source());
        problems.addAll(zoneSnapshot.problems());
        notices.addAll(zoneSnapshot.warnings());

        if (settings.forceLoadedChunks()) {
            sources.add(forceLoaded(worlds));
        }

        ProtectionRegistry.ClaimSnapshot claims = registry.snapshot(worlds, settings, now, false);
        if (!forCheck) {
            logFailures(claims);
        }
        sources.addAll(claims.sources());
        for (ProtectionRegistry.Failure failure : claims.failures()) {
            problems.add(failure.describe());
        }
        notices.addAll(claims.notices());

        PlayerPoints.Online online = null;
        if (settings.playerPoints()) {
            try {
                online = PlayerPoints.captureOnline(settings);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.SEVERE, "Couldn't read the positions of online players", e);
                problems.add("player points: " + ProtectionRegistry.describe(e));
            }
        }

        if (!settings.playerPoints() || online == null) {
            try {
                return CompletableFuture.completedFuture(logged(finish(now, sources, problems, notices, settings),
                        forCheck));
            } catch (ProtectionException e) {
                return CompletableFuture.failedFuture(e);
            }
        }
        if (!problems.isEmpty() && settings.abortIfProviderFails()) {
            // No point reading every player file when the result is thrown away anyway.
            return CompletableFuture.failedFuture(new ProtectionException(problems));
        }

        PlayerPoints.Online onlinePoints = online;
        CompletableFuture<Result> future = new CompletableFuture<>();
        Runnable readOffline = () -> {
            try {
                List<String> allProblems = new ArrayList<>(problems);
                List<String> allNotices = new ArrayList<>(notices);
                try {
                    List<PlayerPoints.Point> offline = offlinePoints(settings, onlinePoints.playerIds(), forCheck);
                    PlayerPoints.Selection live = PlayerPoints.select(onlinePoints.points(), worldIds, Set.of());
                    PlayerPoints.Selection saved = PlayerPoints.select(offline, worldIds, onlinePoints.playerIds());
                    List<ChunkRect> areas = new ArrayList<>(live.areas());
                    areas.addAll(saved.areas());
                    sources.add(new SourceSnapshot(SourceSnapshot.PLAYERS, "player points",
                            Verdict.KEEP_PLAYER_POINT, 0, false, areas));
                    String unresolved = unresolvedNotice(live.unresolved() + saved.unresolved());
                    if (unresolved != null) {
                        allNotices.add(unresolved);
                    }
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.SEVERE, "Couldn't read the saved positions of offline players", e);
                    allProblems.add("player points: " + ProtectionRegistry.describe(e));
                }
                future.complete(logged(finish(now, sources, allProblems, allNotices, settings), forCheck));
            } catch (Throwable e) {
                // ProtectionException, or anything unexpected: the caller must always hear back.
                future.completeExceptionally(e);
            }
        };
        try {
            plugin.tasks().async(readOffline);
        } catch (RuntimeException e) {
            // The async scheduler refuses new tasks while the plugin is being disabled.
            future.completeExceptionally(e);
        }
        return future;
    }

    /**
     * What can still be read while the server stops, for the snapshot of a queued trim: zones, claims,
     * player points (online players are about to log out where they stand) and, except on Folia,
     * force-loaded chunks. Synchronous, because the schedulers are shutting down. Sources that fail are
     * left out and logged; the caller merges the result into the snapshot taken when the trim was queued,
     * so a failure here only means nothing is added.
     *
     * @param worlds the worlds of the trim that are still loaded
     */
    public ProtectionSnapshot shutdownSnapshot(List<World> worlds) {
        ProtectionSettings settings = plugin.pluginConfig().protection();
        Instant now = Instant.now();
        Set<UUID> worldIds = new HashSet<>();
        for (World world : worlds) {
            worldIds.add(world.getUID());
        }
        List<SourceSnapshot> sources = new ArrayList<>();
        try {
            ZoneStore.ZoneSnapshot zoneSnapshot = zones.snapshot(WorldRef.of(Bukkit.getWorlds()));
            if (zoneSnapshot.problems().isEmpty()) {
                sources.add(zoneSnapshot.source());
            }
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't read the zones while stopping", e);
        }
        if (settings.forceLoadedChunks() && !Tasks.isFolia()) {
            try {
                sources.add(forceLoaded(worlds));
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "Couldn't read force-loaded chunks while stopping", e);
            }
        }
        try {
            ProtectionRegistry.ClaimSnapshot claims = registry.snapshot(worlds, settings, now, false);
            sources.addAll(claims.sources());
            for (ProtectionRegistry.Failure failure : claims.failures()) {
                plugin.getLogger().warning("While stopping: " + failure.describe()
                        + ". The claims from when the trim was queued are still used.");
            }
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't read claims while stopping", e);
        }
        if (settings.playerPoints()) {
            try {
                PlayerPoints.Online online = PlayerPoints.captureOnline(settings);
                List<PlayerPoints.Point> offline = PlayerPoints.readOffline(settings, online.playerIds());
                List<ChunkRect> areas = new ArrayList<>(
                        PlayerPoints.select(online.points(), worldIds, Set.of()).areas());
                areas.addAll(PlayerPoints.select(offline, worldIds, online.playerIds()).areas());
                sources.add(new SourceSnapshot(SourceSnapshot.PLAYERS, "player points", Verdict.KEEP_PLAYER_POINT,
                        0, false, areas));
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "Couldn't read player positions while stopping", e);
            }
        }
        return new ProtectionSnapshot(now, sources);
    }

    /** The warning for points whose world isn't loaded, or null if there are none. */
    static String unresolvedNotice(int unresolved) {
        if (unresolved <= 0) {
            return null;
        }
        return "player points: " + unresolved + (unresolved == 1 ? " saved position is" : " saved positions are")
                + " in a world that isn't loaded, so " + (unresolved == 1 ? "it protects" : "they protect")
                + " nothing";
    }

    /**
     * The points of players who aren't online. Scans always read every player file again (and refresh the
     * cache); checks reuse the last read while it's fresh, the settings are the same and everyone who was
     * online then still is (so no logout point is missing).
     */
    private List<PlayerPoints.Point> offlinePoints(ProtectionSettings settings, Set<UUID> online, boolean useCache) {
        OfflineCache cached = offlineCache;
        if (useCache && cached != null && cached.settings().equals(settings)
                && Duration.between(cached.takenAt(), Instant.now()).compareTo(OFFLINE_CACHE_TTL) < 0
                && online.containsAll(cached.skipped())) {
            return cached.points();
        }
        List<PlayerPoints.Point> points = List.copyOf(PlayerPoints.readOffline(settings, online));
        offlineCache = new OfflineCache(settings, Instant.now(), Set.copyOf(online), points);
        return points;
    }

    /**
     * The last step of every snapshot: with problems and {@code abort-if-provider-fails} on, there is no
     * snapshot at all; with it off, the problems travel along as warnings, after the notices.
     *
     * @param notices things worth a warning that never stop a scan
     * @throws ProtectionException if anything failed and the settings say to abort
     */
    static Result finish(Instant now, List<SourceSnapshot> sources, List<String> problems, List<String> notices,
                         ProtectionSettings settings) throws ProtectionException {
        if (!problems.isEmpty() && settings.abortIfProviderFails()) {
            throw new ProtectionException(problems);
        }
        List<String> warnings = new ArrayList<>(notices);
        for (String problem : problems) {
            warnings.add("NOT protected (abort-if-provider-fails is off): " + problem);
        }
        return new Result(new ProtectionSnapshot(now, sources), warnings);
    }

    private Result logged(Result result, boolean forCheck) {
        if (!forCheck) {
            for (String warning : result.warnings()) {
                plugin.getLogger().warning("Protection: " + warning);
            }
        }
        return result;
    }

    private static SourceSnapshot forceLoaded(List<World> worlds) {
        List<ChunkRect> areas = new ArrayList<>();
        for (World world : worlds) {
            for (Chunk chunk : world.getForceLoadedChunks()) {
                areas.add(new ChunkRect(world.getUID(), world.getName(), chunk.getX(), chunk.getZ(), chunk.getX(),
                        chunk.getZ(), SourceSnapshot.FORCE_LOADED, null));
            }
        }
        return new SourceSnapshot(SourceSnapshot.FORCE_LOADED, "force-loaded", Verdict.KEEP_FORCE_LOADED, 0, false,
                areas);
    }

    private void logFailures(ProtectionRegistry.ClaimSnapshot claims) {
        for (ProtectionRegistry.Failure failure : claims.failures()) {
            if (failure.cause() != null) {
                plugin.getLogger().log(Level.SEVERE, "Couldn't read the areas of " + failure.spec().name(),
                        failure.cause());
            } else {
                plugin.getLogger().severe(failure.describe());
            }
        }
    }
}
