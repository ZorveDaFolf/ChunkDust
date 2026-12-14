package dev.zorve.chunkdust.gui;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.command.ProtectionCommands;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.trim.TrimService;
import dev.zorve.chunkdust.util.Format;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * State of the Scan and Trim wizard (CLAUDE.md 9.3): the picked worlds, the threshold and the scan. Each
 * step is its own menu sharing one Wizard. Everything here is only touched on the player's own thread;
 * results from the scan threads are handed over with {@code tasks().forPlayer}.
 */
public final class Wizard {

    public enum Mode { SCAN, TRIM }

    /** Ticks the dial starts at when the picked worlds have different thresholds (5 minutes). */
    static final long DEFAULT_THRESHOLD = 6000L;

    final Gui gui;
    final Player player;
    final Runnable home;
    Mode mode;
    final Set<String> worlds = new LinkedHashSet<>();
    /** The threshold for every picked world, or null to use each world's own. */
    Long threshold;

    // The scan, see PreviewStep.
    boolean scanning;
    /** Worlds and threshold the running or finished scan was started with. */
    String scanKey;
    String scanId;
    ScanResult result;
    JsonObject resultJson;
    /** Why the scan couldn't run, or null. */
    Throwable failure;
    /** Another scan (not this wizard's) was running. */
    boolean busy;
    /** Why the finished scan can't become a trim, or null. */
    TrimService.Problem problem;

    private Wizard(Gui gui, Player player, Mode mode, Runnable home) {
        this.gui = gui;
        this.player = player;
        this.mode = mode;
        this.home = home;
    }

    /** Opens step 1 with every world that's turned on already picked. Call on the player's thread. */
    public static void start(Gui gui, Player player, Mode mode, Runnable home) {
        Wizard wizard = new Wizard(gui, player, mode, home);
        PluginConfig config = gui.plugin().pluginConfig();
        for (World world : Bukkit.getWorlds()) {
            if (config.world(world.getName()).enabled()) {
                wizard.worlds.add(world.getName());
            }
        }
        wizard.open(1);
    }

    int steps() {
        return mode == Mode.TRIM ? 4 : 3;
    }

    /** Opens a step, 1 to {@link #steps()}. */
    void open(int step) {
        switch (step) {
            case 1 -> new WorldsStep(this).open();
            case 2 -> new ThresholdStep(this).open();
            case 3 -> new PreviewStep(this).open();
            default -> new ConfirmStep(this).open();
        }
    }

    /** Picked worlds that are still loaded and turned on, in pick order. */
    List<World> pickedWorlds() {
        PluginConfig config = gui.plugin().pluginConfig();
        List<World> out = new ArrayList<>();
        for (String name : worlds) {
            World world = Bukkit.getWorld(name);
            if (world != null && config.world(name).enabled()) {
                out.add(world);
            }
        }
        return out;
    }

    /** The threshold all picked worlds share in the config, or null if they differ (or none are picked). */
    Long commonThreshold() {
        Long common = null;
        PluginConfig config = gui.plugin().pluginConfig();
        for (World world : pickedWorlds()) {
            long ticks = config.world(world.getName()).thresholdTicks();
            if (common == null) {
                common = ticks;
            } else if (common != ticks) {
                return null;
            }
        }
        return common;
    }

    /** The threshold the dial shows: the chosen one, else the shared config value, else null ("mixed"). */
    Long shownThreshold() {
        return threshold != null ? threshold : commonThreshold();
    }

    private String key() {
        return worlds + "|" + threshold;
    }

    /** Whether the preview needs a new scan: none yet, or the worlds or threshold changed since. */
    boolean needsScan() {
        return !scanning && (scanKey == null || !scanKey.equals(key()));
    }

    /** Whether the finished scan matches the current picks. */
    boolean hasResult() {
        return result != null && !scanning && key().equals(scanKey);
    }

    /** Starts the preview scan. Call on the player's thread. */
    void startScan() {
        scanning = true;
        busy = false;
        failure = null;
        result = null;
        resultJson = null;
        problem = null;
        scanId = null;
        String key = key();
        scanKey = key;
        List<String> names = List.copyOf(worlds);
        Long chosen = threshold;
        ScanService scans = gui.plugin().scanService();
        // Scans start on the global region: they read force-loaded chunks, spawn points and claims.
        gui.tasks().global(() -> {
            PluginConfig config = gui.plugin().pluginConfig();
            List<World> targets = new ArrayList<>();
            for (String name : names) {
                World world = Bukkit.getWorld(name);
                if (world != null && config.world(name).enabled()) {
                    targets.add(world);
                }
            }
            if (targets.isEmpty()) {
                gui.tasks().forPlayer(player, () -> finish(key, null,
                        new IllegalStateException(gui.text().raw("gui.wizard.no-worlds"))));
                return;
            }
            CompletableFuture<ScanResult> future;
            try {
                future = scans.start(player, targets, chosen);
            } catch (IllegalStateException e) {
                gui.tasks().forPlayer(player, () -> {
                    if (key.equals(scanKey)) {
                        scanning = false;
                        scanKey = null;
                        busy = true;
                    }
                });
                return;
            }
            ScanService.Progress progress = scans.progress();
            String id = progress == null ? null : progress.scanId();
            gui.tasks().forPlayer(player, () -> {
                if (key.equals(scanKey)) {
                    scanId = id;
                }
            });
            future.whenComplete((result, error) -> gui.tasks().forPlayer(player, () -> finish(key, result, error)));
        });
    }

    private void finish(String key, ScanResult finished, Throwable error) {
        if (!key.equals(scanKey)) {
            return; // a newer scan was started in the meantime
        }
        scanning = false;
        boolean watching = player.getOpenInventory().getTopInventory().getHolder(false) instanceof PreviewStep;
        if (error != null) {
            failure = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            if (!watching) {
                ProtectionCommands.sendFailure(gui.plugin(), player, "scan", failure);
            }
            return;
        }
        result = finished;
        resultJson = ReportStore.toJson(finished);
        problem = gui.plugin().trimService().offerProblem(finished,
                gui.plugin().scanService().snapshotOf(finished.id()));
        if (!watching) {
            player.sendMessage(gui.text().get("gui.wizard.scan-done",
                    Placeholder.unparsed("chunks", Format.number(finished.toDelete())),
                    Placeholder.unparsed("id", finished.id())));
        }
    }

    /** Checks again whether the finished scan can become a trim (a trim may have been queued meanwhile). */
    void recheckProblem() {
        if (result != null) {
            problem = gui.plugin().trimService().offerProblem(result,
                    gui.plugin().scanService().snapshotOf(result.id()));
        }
    }

    /** The menu key for a trim problem, from its chat key ({@code trim.nothing} -> {@code gui.wizard.problem.nothing}). */
    static String problemKey(TrimService.Problem problem) {
        String key = problem.key();
        return "gui.wizard.problem." + key.substring(key.indexOf('.') + 1);
    }
}
