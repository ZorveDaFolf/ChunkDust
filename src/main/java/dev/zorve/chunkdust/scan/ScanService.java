package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.util.Tasks;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
    private volatile Running running;
    private volatile ScanResult lastResult;

    private record Running(String id, AtomicBoolean cancelled, CompletableFuture<ScanResult> future) {
    }

    public ScanService(ChunkDustPlugin plugin, ReportStore reports) {
        this.plugin = plugin;
        this.reports = reports;
    }

    public boolean isRunning() {
        return running != null;
    }

    /** The most recent scan of this server session, with per-chunk details, or null. */
    public ScanResult lastResult() {
        return lastResult;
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
     * reads world-wide state like force-loaded chunks. The future completes on the global region thread,
     * after the summary report has been saved.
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
        List<WorldTarget> targets = new ArrayList<>();
        for (World world : worlds) {
            targets.add(WorldTarget.capture(world, config, thresholdOverride));
        }

        String id = reports.uniqueId(Instant.now(), config.timezone());
        String startedBy = starter instanceof Player p ? p.getName() : "Console";
        UUID playerId = starter instanceof Player p ? p.getUniqueId() : null;
        AtomicBoolean cancelled = new AtomicBoolean();
        CompletableFuture<ScanResult> future = new CompletableFuture<>();
        running = new Running(id, cancelled, future);

        BossBar bar = BossBar.bossBar(plugin.messages().get("scan.bossbar",
                        Placeholder.unparsed("done", "0"), Placeholder.unparsed("total", "?")),
                0f, config.scanBossBarColor(), BossBar.Overlay.PROGRESS);
        Player barViewer = starter instanceof Player p && config.scanBossBar() ? p : null;
        if (barViewer != null) {
            plugin.tasks().forPlayer(barViewer, () -> barViewer.showBossBar(bar));
        }

        AtomicInteger lastPercent = new AtomicInteger(-1);
        Scanner.Listener listener = (done, total) -> {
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
        Thread worker = new Thread(() -> {
            ScanResult result;
            try {
                result = Scanner.run(id, startedBy, targets, threads, problemSamples, listener, cancelled);
            } catch (RuntimeException | Error e) {
                plugin.getLogger().log(Level.SEVERE, "Scan " + id + " failed", e);
                result = new ScanResult(id, startedBy, Instant.now(), Instant.now(), ScanResult.State.FAILED, List.of());
            }
            if (result.state() != ScanResult.State.FAILED) {
                try {
                    reports.save(result, keepReports);
                } catch (Exception e) {
                    plugin.getLogger().log(Level.WARNING, "Couldn't save report " + id, e);
                }
            }
            ScanResult finished = result;
            plugin.tasks().global(() -> {
                lastResult = finished.state() == ScanResult.State.FAILED ? lastResult : finished;
                running = null;
                Player player = playerId == null ? null : Bukkit.getPlayer(playerId);
                if (player != null) {
                    plugin.tasks().forPlayer(player, () -> player.hideBossBar(bar));
                }
                future.complete(finished);
            });
        }, "ChunkDust Scan " + id);
        worker.setDaemon(true);
        try {
            worker.start();
        } catch (RuntimeException | Error e) {
            running = null;
            throw e;
        }
        return future;
    }

    /** Stops a running scan. Called when the plugin is disabled. */
    public void shutdown() {
        cancel();
    }
}
