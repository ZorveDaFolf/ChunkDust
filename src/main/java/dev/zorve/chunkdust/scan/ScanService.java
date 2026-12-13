package dev.zorve.chunkdust.scan;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.report.ReportStore;
import java.time.Instant;
import java.time.ZoneId;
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
     * Starts a scan. Must be called on the main thread. The future completes on the main thread, after
     * the summary report has been saved.
     *
     * @throws IllegalStateException if a scan is already running
     */
    public CompletableFuture<ScanResult> start(CommandSender starter, List<World> worlds, Long thresholdOverride) {
        if (running != null) {
            throw new IllegalStateException("A scan is already running");
        }
        PluginConfig config = plugin.pluginConfig();
        if (config.saveWorldsBeforeScan()) {
            for (World world : worlds) {
                world.save();
            }
        }
        List<WorldTarget> targets = new ArrayList<>();
        for (World world : worlds) {
            targets.add(WorldTarget.capture(world, config, thresholdOverride));
        }

        String id = reports.uniqueId(Instant.now(), ZoneId.systemDefault());
        String startedBy = starter instanceof Player p ? p.getName() : "Console";
        UUID playerId = starter instanceof Player p ? p.getUniqueId() : null;
        AtomicBoolean cancelled = new AtomicBoolean();
        CompletableFuture<ScanResult> future = new CompletableFuture<>();
        running = new Running(id, cancelled, future);

        BossBar bar = BossBar.bossBar(plugin.messages().get("scan.bossbar",
                        Placeholder.unparsed("done", "0"), Placeholder.unparsed("total", "?")),
                0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        if (starter instanceof Player p) {
            p.showBossBar(bar);
        }

        AtomicInteger lastPercent = new AtomicInteger(-1);
        Scanner.Listener listener = (done, total) -> {
            int percent = total == 0 ? 100 : (int) (done * 100L / total);
            int previous = lastPercent.get();
            if (percent == previous || !lastPercent.compareAndSet(previous, percent)) {
                return;
            }
            if (percent / 10 != previous / 10 || previous < 0) {
                plugin.getLogger().info("Scan " + id + ": " + percent + "% (" + done + "/" + total + " region files)");
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                bar.progress(Math.min(1f, percent / 100f));
                bar.name(plugin.messages().get("scan.bossbar",
                        Placeholder.unparsed("done", String.valueOf(done)),
                        Placeholder.unparsed("total", String.valueOf(total))));
            });
        };

        int threads = config.scanThreads();
        int keepReports = config.reportsToKeep();
        Thread worker = new Thread(() -> {
            ScanResult result;
            try {
                result = Scanner.run(id, startedBy, targets, threads, listener, cancelled);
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
            Bukkit.getScheduler().runTask(plugin, () -> {
                lastResult = finished.state() == ScanResult.State.FAILED ? lastResult : finished;
                running = null;
                Player player = playerId == null ? null : Bukkit.getPlayer(playerId);
                if (player != null) {
                    player.hideBossBar(bar);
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
