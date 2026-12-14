package dev.zorve.chunkdust.command;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ProtectionRegistry;
import dev.zorve.chunkdust.region.RegionFile;
import dev.zorve.chunkdust.report.ChunkExport;
import dev.zorve.chunkdust.report.ReportStore;
import dev.zorve.chunkdust.scan.ChunkGeometry;
import dev.zorve.chunkdust.scan.RegionResult;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.util.Format;
import dev.zorve.chunkdust.util.TimeParser;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /dust scan, /dust report and /dust radius. All run on the main thread. */
public final class ScanCommands {

    private final ChunkDustPlugin plugin;

    ScanCommands(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    private Messages msg() {
        return plugin.messages();
    }

    // ---- scan ----

    void scan(CommandSender sender, String target, String thresholdText) {
        scan(sender, target, thresholdText, null);
    }

    /**
     * Starts a scan and shows its report when it's done.
     *
     * @param after runs on the sender's thread after the report was shown (for /dust run), or null
     */
    void scan(CommandSender sender, String target, String thresholdText, Consumer<ScanResult> after) {
        ScanService scans = plugin.scanService();
        if (scans.isRunning()) {
            msg().send(sender, "scan.already-running");
            return;
        }
        Long threshold = parseTime(sender, thresholdText);
        if (thresholdText != null && threshold == null) {
            return;
        }
        PluginConfig config = plugin.pluginConfig();
        List<World> worlds = new ArrayList<>();
        if (target == null || target.equalsIgnoreCase("all")) {
            for (World world : Bukkit.getWorlds()) {
                if (config.world(world.getName()).enabled()) {
                    worlds.add(world);
                }
            }
            if (worlds.isEmpty()) {
                msg().send(sender, "scan.no-worlds");
                return;
            }
        } else {
            World world = Bukkit.getWorld(target);
            if (world == null) {
                msg().send(sender, "general.unknown-world", Placeholder.unparsed("world", target));
                return;
            }
            if (!config.world(world.getName()).enabled()) {
                msg().send(sender, "scan.world-disabled", Placeholder.unparsed("world", world.getName()));
                return;
            }
            worlds.add(world);
        }

        String names = worlds.stream().map(World::getName).collect(Collectors.joining(", "));
        String thresholdLabel = threshold != null
                ? TimeParser.formatCompact(threshold)
                : describeThresholds(worlds, config);
        msg().send(sender, "scan.started",
                Placeholder.unparsed("worlds", names),
                Placeholder.unparsed("threshold", thresholdLabel));
        announceClaimPlugins(sender, config);
        startScan(sender, worlds, threshold, result -> {
            announce(sender, result);
            if (after != null && result.state() != ScanResult.State.FAILED) {
                after.accept(result);
            }
        });
    }

    /** Says which claim plugins the scan will use, and which ones only left files behind. */
    private void announceClaimPlugins(CommandSender sender, PluginConfig config) {
        ProtectionRegistry.Detected detected = plugin.protectionService().registry().detect(config.protection());
        if (detected.running().isEmpty()) {
            msg().send(sender, "scan.claims-none");
        } else {
            msg().send(sender, "scan.claims", Placeholder.unparsed("plugins", String.join(", ", detected.running())));
        }
        for (String name : detected.ignored()) {
            msg().send(sender, "scan.claims-ignored", Placeholder.unparsed("plugin", name));
        }
    }

    /**
     * Starts a scan on the global region (commands from players run on the player's region on Folia)
     * and hands the result back on the sender's own thread.
     */
    private void startScan(CommandSender sender, List<World> worlds, Long threshold, Consumer<ScanResult> done) {
        plugin.tasks().global(() -> {
            CompletableFuture<ScanResult> future;
            try {
                future = plugin.scanService().start(sender, worlds, threshold);
            } catch (IllegalStateException e) {
                plugin.tasks().forSender(sender, () -> msg().send(sender, "scan.already-running"));
                return;
            }
            future.whenComplete((result, error) -> plugin.tasks().forSender(sender, () -> {
                if (error != null) {
                    ProtectionCommands.sendFailure(plugin, sender, "scan", error);
                } else {
                    done.accept(result);
                }
            }));
        });
    }

    void stopScan(CommandSender sender) {
        if (plugin.scanService().cancel()) {
            msg().send(sender, "scan.stopped");
        } else {
            msg().send(sender, "scan.not-running");
        }
    }

    private static String describeThresholds(List<World> worlds, PluginConfig config) {
        List<String> distinct = worlds.stream()
                .map(w -> TimeParser.formatCompact(config.world(w.getName()).thresholdTicks()))
                .distinct()
                .toList();
        return distinct.size() == 1 ? distinct.getFirst() : "per world";
    }

    private void announce(CommandSender sender, ScanResult result) {
        switch (result.state()) {
            case FAILED -> {
                msg().send(sender, "scan.failed");
                return;
            }
            case CANCELLED -> msg().send(sender, "scan.cancelled");
            default -> { }
        }
        showReport(sender, result.id());
    }

    // ---- report ----

    void report(CommandSender sender, String id) {
        if (!sender.hasPermission(DustCommand.PERM_REPORT)) {
            msg().send(sender, "general.no-permission", Placeholder.unparsed("permission", DustCommand.PERM_REPORT));
            return;
        }
        ReportStore store = plugin.reportStore();
        try {
            Optional<String> chosen = id != null ? Optional.of(id) : store.latestId();
            if (chosen.isEmpty()) {
                msg().send(sender, "report.none");
                return;
            }
            showReport(sender, chosen.get());
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't list reports", e);
            msg().send(sender, "report.none");
        }
    }

    private void showReport(CommandSender sender, String id) {
        try {
            Optional<JsonObject> report = plugin.reportStore().load(id);
            if (report.isEmpty()) {
                msg().send(sender, "report.not-found", Placeholder.unparsed("id", id));
                return;
            }
            new ReportPrinter(msg()).print(sender, report.get());
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't read report " + id, e);
            msg().send(sender, "report.not-found", Placeholder.unparsed("id", id));
        }
    }

    public void export(CommandSender sender, String id, String format) {
        ScanResult last = plugin.scanService().lastResult();
        if (last == null || (id != null && !id.equals(last.id()))) {
            msg().send(sender, "report.export-unavailable");
            return;
        }
        String chosen = format != null ? format : plugin.pluginConfig().defaultExportFormat();
        boolean csv = chosen.equalsIgnoreCase("csv");
        Path folder = plugin.reportsFolder();
        plugin.tasks().async(() -> {
            String text;
            try {
                Path file = csv ? ChunkExport.writeCsv(last, folder) : ChunkExport.writeJson(last, folder);
                text = "done:" + plugin.getDataFolder().toPath().relativize(file);
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Export failed", e);
                text = "failed:" + e.getMessage();
            }
            String outcome = text;
            plugin.tasks().forSender(sender, () -> {
                if (outcome.startsWith("done:")) {
                    msg().send(sender, "report.export-done",
                            Placeholder.unparsed("file", "plugins/ChunkDust/" + outcome.substring(5).replace('\\', '/')));
                } else {
                    msg().send(sender, "report.export-failed", Placeholder.unparsed("error", outcome.substring(7)));
                }
            });
        });
    }

    // ---- radius ----

    void radius(CommandSender sender, String worldName, String minTimeText) {
        World world;
        if (worldName != null) {
            world = Bukkit.getWorld(worldName);
            if (world == null) {
                msg().send(sender, "general.unknown-world", Placeholder.unparsed("world", worldName));
                return;
            }
        } else if (sender instanceof Player player) {
            world = player.getWorld();
        } else {
            msg().send(sender, "radius.usage-console");
            return;
        }
        Long minTime = parseTime(sender, minTimeText);
        if (minTimeText != null && minTime == null) {
            return;
        }
        long threshold = minTime != null ? minTime : plugin.pluginConfig().world(world.getName()).thresholdTicks();

        ScanResult last = plugin.scanService().lastResult();
        WorldScanResult existing = last == null ? null : findWorld(last, world.getName());
        if (existing != null && last.state() == ScanResult.State.COMPLETED) {
            showRadius(sender, world.getName(), existing, threshold, last.id());
            return;
        }
        if (plugin.scanService().isRunning()) {
            msg().send(sender, "scan.already-running");
            return;
        }
        msg().send(sender, "radius.scanning", Placeholder.unparsed("world", world.getName()));
        startScan(sender, List.of(world), null, result -> {
            WorldScanResult scanned = findWorld(result, world.getName());
            if (scanned == null || result.state() != ScanResult.State.COMPLETED) {
                msg().send(sender, "scan.failed");
                return;
            }
            showRadius(sender, world.getName(), scanned, threshold, result.id());
        });
    }

    private static WorldScanResult findWorld(ScanResult result, String name) {
        for (WorldScanResult world : result.worlds()) {
            if (world.worldName().equals(name)) {
                return world;
            }
        }
        return null;
    }

    private void showRadius(CommandSender sender, String worldName, WorldScanResult world, long minTicks, String id) {
        int spawnX = world.target().spawnBlockX();
        int spawnZ = world.target().spawnBlockZ();
        long circle = 0;
        long square = 0;
        long count = 0;
        for (RegionResult region : world.regions()) {
            for (int i = 0; i < RegionFile.CHUNKS; i++) {
                if (region.verdict(i) == null || region.inhabitedTime(i) < minTicks) {
                    continue;
                }
                int chunkX = region.pos().chunkX(i);
                int chunkZ = region.pos().chunkZ(i);
                count++;
                circle = Math.max(circle, ChunkGeometry.farthestBlockDistance(chunkX, chunkZ, spawnX, spawnZ));
                long minX = (long) chunkX << 4;
                long minZ = (long) chunkZ << 4;
                long dx = Math.max(Math.abs(spawnX - minX), Math.abs(spawnX - (minX + 15)));
                long dz = Math.max(Math.abs(spawnZ - minZ), Math.abs(spawnZ - (minZ + 15)));
                square = Math.max(square, Math.max(dx, dz));
            }
        }
        String time = TimeParser.formatHuman(minTicks);
        if (count == 0) {
            msg().send(sender, "radius.none", Placeholder.unparsed("world", worldName), Placeholder.unparsed("time", time));
            return;
        }
        msg().send(sender, "radius.result",
                Placeholder.unparsed("world", worldName),
                Placeholder.unparsed("time", time),
                Placeholder.unparsed("count", Format.number(count)));
        msg().send(sender, "radius.circle",
                Placeholder.unparsed("radius", Format.number(circle)),
                Placeholder.unparsed("x", String.valueOf(spawnX)),
                Placeholder.unparsed("z", String.valueOf(spawnZ)));
        msg().send(sender, "radius.square",
                Placeholder.unparsed("radius", Format.number(square)),
                Placeholder.unparsed("x", String.valueOf(spawnX)),
                Placeholder.unparsed("z", String.valueOf(spawnZ)));
        msg().send(sender, "radius.based-on", Placeholder.unparsed("id", id));
    }

    // ---- shared ----

    /** Parses a time argument, or sends the error and returns null. Null input gives null quietly. */
    private Long parseTime(CommandSender sender, String text) {
        if (text == null) {
            return null;
        }
        try {
            return TimeParser.parseTicks(text);
        } catch (IllegalArgumentException e) {
            msg().send(sender, "general.invalid-time", Placeholder.unparsed("error", e.getMessage()));
            return null;
        }
    }
}
