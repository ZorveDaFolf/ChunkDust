package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.protection.ProtectionService;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.util.Tasks;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Runs scans off the main thread, one at a time, and keeps the latest result in memory. */
public final class ScanService {

    private final ChunkDustPlugin plugin;
    private final ReportStore reports;
    /** How long a scan waits for its protection snapshot before giving up. */
    static final Duration PROTECTION_TIMEOUT = Duration.ofMinutes(10);

    private volatile Running running;
    private volatile ScanResult lastResult;
    private volatile LastSnapshot lastSnapshot;

    /** The protection snapshot a scan used, kept so a trim can be queued with exactly those areas. */
    private record LastSnapshot(String scanId, ProtectionSnapshot snapshot) {
    }

    private record Running(String id, AtomicBoolean cancelled, CompletableFuture<ScanResult> future,
                           Instant startedAt, AtomicInteger done, AtomicInteger total) {
    }

    /**
     * How far the running scan is.
     *
     * @param total region files to read, 0 while the protection snapshot is still being taken
     */
    public record Progress(String scanId, Instant startedAt, int done, int total) {
    }

    public ScanService(ChunkDustPlugin plugin, ReportStore reports) {
        this.plugin = plugin;
        this.reports = reports;
    }

    public boolean isRunning() {
        return running != null;
    }

    /** Progress of the running scan, or null if none is running. */
    public Progress progress() {
        Running current = running;
        return current == null ? null
                : new Progress(current.id(), current.startedAt(), current.done().get(), current.total().get());
    }

    /** The protection snapshot of the latest finished scan of this server session, or null. */
    public ProtectionSnapshot lastSnapshot() {
        LastSnapshot last = lastSnapshot;
        return last == null ? null : last.snapshot();
    }

    /** The most recent scan of this server session, with per-chunk details, or null. */
    public ScanResult lastResult() {
        return lastResult;
    }

    /** The protection snapshot of a finished scan of this server session, or null if it's not kept anymore. */
    public ProtectionSnapshot snapshotOf(String scanId) {
        LastSnapshot last = lastSnapshot;
        return last != null && last.scanId().equals(scanId) ? last.snapshot() : null;
    }

    /** Asks a running scan to stop. Returns false if nothing was running. */
    public boolean cancel() {
        Running current = running;
        if (current == null) {
            return false;
        }
        current.cancelled().set(true);
        return true;
    }

    /**
     * Starts a scan. Must be called on the global region thread (the main thread on Paper), because it
     * reads world-wide state like force-loaded chunks and claims. First a protection snapshot is taken; if
     * that fails (a claim plugin couldn't be read and abort-if-provider-fails is on) the future completes
     * with a {@link ProtectionException} and nothing is scanned. Otherwise the future completes on the
     * global region thread, after the summary report has been saved.
     *
     * @throws IllegalStateException if a scan is already running
     */
    public CompletableFuture<ScanResult> start(CommandSender starter, List<World> worlds, Long thresholdOverride) {
        if (running != null) {
            throw new IllegalStateException("A scan is already running");
        }
        PluginConfig config = plugin.pluginConfig();
        if (config.saveWorldsBeforeScan()) {
            if (Tasks.isFolia()) {
                // Folia only saves the chunks of the calling region, so a save from here does nothing
                // useful. The scan reads what's on disk; autosave keeps that close enough for a preview.
                plugin.getLogger().fine("Skipping the pre-scan world save on Folia");
            } else {
                for (World world : worlds) {
                    world.save();
                }
            }
        }
        List<WorldTarget.Capture> captures = new ArrayList<>();
        for (World world : worlds) {
            captures.add(WorldTarget.capture(world, config, thresholdOverride));
        }
        Set<String> blockEntityIds = WorldTarget.keepBlockEntityIds(config);

        String id = reports.uniqueId(Instant.now(), config.timezone());
        String startedBy = starter instanceof Player p ? p.getName() : "Console";
        UUID playerId = starter instanceof Player p ? p.getUniqueId() : null;
        AtomicBoolean cancelled = new AtomicBoolean();
        CompletableFuture<ScanResult> future = new CompletableFuture<>();
        AtomicInteger doneFiles = new AtomicInteger();
        AtomicInteger totalFiles = new AtomicInteger();
        running = new Running(id, cancelled, future, Instant.now(), doneFiles, totalFiles);

        BossBar bar = BossBar.bossBar(plugin.messages().get("scan.bossbar",
                        Placeholder.unparsed("done", "0"), Placeholder.unparsed("total", "?")),
                0f, config.scanBossBarColor(), BossBar.Overlay.PROGRESS);
        Player barViewer = starter instanceof Player p && config.scanBossBar() ? p : null;
        if (barViewer != null) {
            plugin.tasks().forPlayer(barViewer, () -> barViewer.showBossBar(bar));
        }

        AtomicInteger lastPercent = new AtomicInteger(-1);
        Scanner.Listener listener = (done, total) -> {
            totalFiles.set(total);
            doneFiles.set(done);
            int percent = total == 0 ? 100 : (int) (done * 100L / total);
            int previous = lastPercent.get();
            if (percent == previous || !lastPercent.compareAndSet(previous, percent)) {
                return;
            }
            int step = config.logProgressEvery();
            if (step > 0 && (previous < 0 || percent / step != previous / step)) {
                plugin.getLogger().info("Scan " + id + ": " + percent + "% (" + done + "/" + total + " region files)");
            }
            if (barViewer != null) {
                plugin.tasks().forPlayer(barViewer, () -> {
                    bar.progress(Math.min(1f, percent / 100f));
                    bar.name(plugin.messages().get("scan.bossbar",
                            Placeholder.unparsed("done", String.valueOf(done)),
                            Placeholder.unparsed("total", String.valueOf(total))));
                });
            }
        };

        int threads = config.scanThreads();
        int problemSamples = config.problemSamples();
        int keepReports = config.reportsToKeep();

        CompletableFuture<ProtectionService.Result> protections;
        try {
            protections = plugin.protectionService().snapshot(worlds);
        } catch (RuntimeException | LinkageError e) {
            protections = CompletableFuture.failedFuture(e);
        }
        // A snapshot that never finishes (a claim plugin hanging, the async scheduler shutting down) must not
        // leave the scan "running" forever.
        protections.orTimeout(PROTECTION_TIMEOUT.toMinutes(), TimeUnit.MINUTES).whenComplete((snapshot, error) -> {
            try {
                if (error != null) {
                    Throwable cause = error instanceof CompletionException && error.getCause() != null
                            ? error.getCause() : error;
                    if (cause instanceof ProtectionException protection) {
                        plugin.getLogger().severe("Scan " + id + " stopped before reading any region file: not every "
                                + "protected area could be loaded (" + protection.getMessage() + ")");
                    } else {
                        plugin.getLogger().log(Level.SEVERE, "Scan " + id + " couldn't take a protection snapshot", cause);
                    }
                    finish(playerId, bar, () -> future.completeExceptionally(cause));
                    return;
                }
                List<WorldTarget> targets = new ArrayList<>();
                for (WorldTarget.Capture capture : captures) {
                    targets.add(capture.withProtections(snapshot.snapshot(), blockEntityIds));
                }
                Thread worker = new Thread(() -> {
                    ScanResult result;
                    try {
                        result = Scanner.run(id, startedBy, targets, threads, problemSamples, listener, cancelled)
                                .withProtections(snapshot.snapshot().summaries(), snapshot.warnings());
                    } catch (RuntimeException | Error e) {
                        plugin.getLogger().log(Level.SEVERE, "Scan " + id + " failed", e);
                        result = new ScanResult(id, startedBy, Instant.now(), Instant.now(), ScanResult.State.FAILED,
                                List.of());
                    }
                    if (result.state() != ScanResult.State.FAILED) {
                        try {
                            reports.save(result, keepReports);
                        } catch (Exception e) {
                            plugin.getLogger().log(Level.WARNING, "Couldn't save report " + id, e);
                        }
                    }
                    ScanResult finished = result;
                    finish(playerId, bar, () -> {
                        if (finished.state() != ScanResult.State.FAILED) {
                            lastResult = finished;
                            lastSnapshot = new LastSnapshot(id, snapshot.snapshot());
                        }
                        future.complete(finished);
                    });
                }, "ChunkDust Scan " + id);
                worker.setDaemon(true);
                try {
                    worker.start();
                } catch (RuntimeException | Error e) {
                    plugin.getLogger().log(Level.SEVERE, "Scan " + id + " couldn't start", e);
                    finish(playerId, bar, () -> future.completeExceptionally(e));
                }
            } catch (Throwable e) {
                plugin.getLogger().log(Level.SEVERE, "Scan " + id + " couldn't start", e);
                finish(playerId, bar, () -> future.completeExceptionally(e));
            }
        });
        return future;
    }

    /** On the global region: marks the scan as done, hides the boss bar and runs {@code then}. */
    private void finish(UUID playerId, BossBar bar, Runnable then) {
        try {
            plugin.tasks().global(() -> {
                running = null;
                Player player = playerId == null ? null : Bukkit.getPlayer(playerId);
                if (player != null) {
                    plugin.tasks().forPlayer(player, () -> player.hideBossBar(bar));
                }
                then.run();
            });
        } catch (RuntimeException e) {
            // The scheduler refuses new tasks while the plugin is being disabled. Still clear the scan and
            // complete its future, so nothing waits on it forever.
            running = null;
            then.run();
        }
    }

    /** Stops a running scan. Called when the plugin is disabled. */
    public void shutdown() {
        cancel();
    }
}
