package dev.zorve.chunkdust.trim;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.util.Tasks;
import dev.zorve.chunkdust.world.DimensionFolder;
import dev.zorve.chunkdust.world.RegionFolderListing;
import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The live-server half of trims: turns a finished scan into a confirm code, queues the job when the code
 * is confirmed, cancels it, refreshes its protected areas when the server stops and restarts the server
 * if the config says so. The other half, {@link TrimStartup}, runs the job on the next start.
 */
public final class TrimService {

    /** How long a confirm code is valid. */
    public static final Duration CODE_TTL = Duration.ofSeconds(60);
    /** Delay between queueing and an automatic restart, so the confirm message can be read. */
    public static final long RESTART_DELAY_TICKS = 100L;

    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 5;

    /** A scan waiting for its confirm code. */
    public record Offer(String code, Instant expires, ScanResult scan, ProtectionSnapshot snapshot,
                        Set<String> blockEntityIds) {
    }

    /**
     * Why a scan can't become a trim.
     *
     * @param key    message key under {@code trim.}
     * @param detail extra text for the message (a folder), or null
     */
    public record Problem(String key, String detail) {
    }

    public enum ConfirmState { NO_OFFER, WRONG_CODE, EXPIRED, ALREADY_QUEUED, FAILED, QUEUED }

    /**
     * @param job   the queued job, for {@link ConfirmState#QUEUED}
     * @param error what went wrong, for {@link ConfirmState#FAILED}
     */
    public record Confirmed(ConfirmState state, TrimJob job, String error) {
    }

    private final ChunkDustPlugin plugin;
    private final TrimJobStore store;
    private final TrimStartup.Run startupRun;
    private final Map<String, Offer> offers = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private volatile boolean restarting;

    /** @param startupRun what the trim at this start did, or null if none was queued */
    public TrimService(ChunkDustPlugin plugin, TrimJobStore store, TrimStartup.Run startupRun) {
        this.plugin = plugin;
        this.store = store;
        this.startupRun = startupRun;
    }

    public TrimJobStore store() {
        return store;
    }

    public TrimStartup.Run startupRun() {
        return startupRun;
    }

    /** Why a finished scan can't become a trim, or null if it can. */
    public Problem offerProblem(ScanResult scan, ProtectionSnapshot snapshot) {
        if (store.hasPending()) {
            return new Problem("trim.already-queued", null);
        }
        if (scan.state() != ScanResult.State.COMPLETED) {
            return new Problem("trim.scan-incomplete", null);
        }
        if (snapshot == null) {
            return new Problem("trim.scan-expired", null);
        }
        for (WorldScanResult world : scan.worlds()) {
            DimensionFolder folder = world.target().folder();
            for (Path dir : List.of(folder.regionDir(), folder.entitiesDir(), folder.poiDir())) {
                try {
                    if (!RegionFolderListing.list(dir).unsupportedFiles().isEmpty()) {
                        return new Problem("trim.bad-format", dir.toString());
                    }
                } catch (IOException e) {
                    return new Problem("trim.bad-format", dir + " (" + e.getMessage() + ")");
                }
            }
        }
        if (scan.toDelete() == 0) {
            return new Problem("trim.nothing", null);
        }
        return null;
    }

    /** Creates a confirm code for a scan. Replaces any earlier code of the same sender. */
    public Offer offer(CommandSender sender, ScanResult scan, ProtectionSnapshot snapshot) {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        }
        Offer offer = new Offer(code.toString(), Instant.now().plus(CODE_TTL), scan, snapshot,
                WorldTarget.keepBlockEntityIds(plugin.pluginConfig()));
        offers.put(key(sender), offer);
        return offer;
    }

    /** Queues the trim behind a confirm code. Codes are case-insensitive and work once. */
    public synchronized Confirmed confirm(CommandSender sender, String code) {
        String key = key(sender);
        Offer offer = offers.get(key);
        if (offer == null) {
            return new Confirmed(ConfirmState.NO_OFFER, null, null);
        }
        if (Instant.now().isAfter(offer.expires())) {
            offers.remove(key);
            return new Confirmed(ConfirmState.EXPIRED, null, null);
        }
        if (!offer.code().equalsIgnoreCase(code.trim())) {
            return new Confirmed(ConfirmState.WRONG_CODE, null, null);
        }
        offers.remove(key);
        if (store.hasPending()) {
            return new Confirmed(ConfirmState.ALREADY_QUEUED, null, null);
        }
        TrimJob job = toJob(offer, sender instanceof Player p ? p.getName() : "Console");
        try {
            store.queue(job, offer.snapshot());
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't queue trim " + job.id(), e);
            return new Confirmed(ConfirmState.FAILED, null, String.valueOf(e.getMessage()));
        }
        plugin.getLogger().info(job.createdBy() + " queued trim " + job.id() + " (scan " + job.scanId() + "): "
                + job.worlds().stream().map(w -> w.name() + " threshold " + w.settings().thresholdTicks() + "t")
                .toList() + ", " + job.expectedChunks() + " chunk(s) expected. It runs on the next start.");
        return new Confirmed(ConfirmState.QUEUED, job, null);
    }

    private TrimJob toJob(Offer offer, String createdBy) {
        ScanResult scan = offer.scan();
        List<TrimJob.WorldEntry> worlds = new ArrayList<>();
        for (WorldScanResult world : scan.worlds()) {
            WorldTarget target = world.target();
            worlds.add(new TrimJob.WorldEntry(target.worldName(), target.worldId(), target.environment(),
                    target.folder().path().toAbsolutePath().normalize(), target.settings(), target.spawnBlockX(),
                    target.spawnBlockZ()));
        }
        PluginConfig config = plugin.pluginConfig();
        return new TrimJob(scan.id(), Instant.now(), createdBy, scan.id(), scan.toDelete(), scan.bytesFreed(),
                config.timezone(), offer.blockEntityIds(), worlds, false);
    }

    /** Cancels the queued trim. */
    public TrimJobStore.CancelResult cancel(CommandSender sender) throws IOException {
        String by = sender instanceof Player p ? p.getName() : "Console";
        TrimJobStore.CancelResult result = store.cancel(by);
        if (result != TrimJobStore.CancelResult.NOTHING_PENDING) {
            plugin.getLogger().info(by + " cancelled the queued trim (" + result.name().toLowerCase(Locale.ROOT) + ")");
        }
        return result;
    }

    /**
     * Adds what's protected right now to the queued trim's snapshot. Called from onDisable: claims made and
     * players who logged out after the trim was queued are protected too. Never removes anything.
     */
    public void onShutdown() {
        offers.clear();
        Optional<TrimJob> pending;
        try {
            pending = store.pending();
        } catch (IOException e) {
            return; // reported at the next start
        }
        if (pending.isEmpty() || pending.get().cancelled() || store.started(pending.get().id())) {
            return;
        }
        TrimJob job = pending.get();
        try {
            ProtectionSnapshot queued = store.loadSnapshot(job.id());
            List<World> worlds = new ArrayList<>();
            for (TrimJob.WorldEntry entry : job.worlds()) {
                World world = entry.uuid() != null ? Bukkit.getWorld(entry.uuid()) : null;
                if (world == null) {
                    world = Bukkit.getWorld(entry.name());
                }
                if (world != null) {
                    worlds.add(world);
                }
            }
            ProtectionSnapshot updated = queued.union(plugin.protectionService().shutdownSnapshot(worlds));
            store.updateSnapshot(job.id(), updated);
            int areas = updated.sources().stream().mapToInt(s -> s.areas().size()).sum();
            plugin.getLogger().info("Updated the protected areas of the queued trim (" + areas + " areas).");
        } catch (IOException | RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't update the protected areas of the queued trim. The"
                    + " areas from when it was queued are used.", e);
        }
    }

    /** Whether confirming a trim restarts the server. */
    public boolean restartsAfterQueue() {
        return plugin.pluginConfig().restartAfterQueue();
    }

    /**
     * Restarts the server after {@link #RESTART_DELAY_TICKS}, using the configured method. Folia has no
     * restart, so it always stops the server and leaves the restart to the panel or start script.
     *
     * @param announce tells everyone who should know, runs once before the restart is scheduled
     */
    public void restartSoon(Runnable announce) {
        if (restarting) {
            return;
        }
        restarting = true;
        announce.run();
        boolean shutdown = Tasks.isFolia() || plugin.pluginConfig().restartMethod().equals("shutdown");
        plugin.getLogger().info((shutdown ? "Stopping" : "Restarting") + " the server in 5 seconds to run the trim.");
        plugin.tasks().globalLater(() -> {
            if (shutdown) {
                Bukkit.shutdown();
            } else {
                Bukkit.spigot().restart();
            }
        }, RESTART_DELAY_TICKS);
    }

    private static String key(CommandSender sender) {
        if (sender instanceof Player player) {
            UUID id = player.getUniqueId();
            return id.toString();
        }
        return "sender:" + sender.getName().toLowerCase(Locale.ROOT);
    }
}
