package dev.zorve.chunkdust.command;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.config.RadiusSetting;
import dev.zorve.chunkdust.config.WorldSettings;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ChunkRect;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.protection.ProtectionService;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.protection.SourceSnapshot;
import dev.zorve.chunkdust.region.ChunkData;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.scan.ChunkGeometry;
import dev.zorve.chunkdust.scan.ChunkRules;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.util.TimeParser;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * /dust check: runs the same rules a scan would on the chunk the player stands in, using the live
 * InhabitedTime from the loaded chunk. The check itself is shared with the Check menu through
 * {@link #run}.
 */
public final class CheckCommand {

    /** How long a check waits for its protection snapshot before telling the player it failed. */
    private static final Duration SNAPSHOT_TIMEOUT = Duration.ofMinutes(5);

    /**
     * One protection that covers the checked chunk.
     *
     * @param verdict    the keep reason this protection gives
     * @param sourceId   snapshot source id ({@code zones}, {@code griefdefender}, ...), or {@code spawn-radius} /
     *                   {@code keep-radius} for the circles from the world settings
     * @param source     name as reports show it ("GriefDefender", "zone spawn", "spawn radius")
     * @param label      the exact area (claim owner, zone name, player point), or null
     * @param area       the area as the source reported it, without padding; null for circles
     * @param padding    chunks of padding added around {@code area}
     * @param paddingOnly the chunk is only covered because of the padding
     * @param centerX    circle center in blocks (circles only)
     * @param centerZ    circle center in blocks (circles only)
     * @param radius     circle radius in blocks, 0 for areas
     */
    public record Cover(Verdict verdict, String sourceId, String source, String label, ChunkRect area, int padding,
                        boolean paddingOnly, int centerX, int centerZ, int radius) {

        public static final String SPAWN_RADIUS = "spawn-radius";
        public static final String KEEP_RADIUS = "keep-radius";

        public boolean circle() {
            return area == null;
        }
    }

    /**
     * What a check found.
     *
     * @param regionFile    file name of the region, e.g. {@code r.0.-1.mca}
     * @param inhabitedTime live InhabitedTime of the loaded chunk, in ticks
     * @param decision      what a scan would do with the chunk, and the protection that decided it
     * @param covers        every protection that covers the chunk, sorted by keep reason in rule order
     * @param warnings      protection warnings (sources turned off, zones matched by name, ...)
     */
    public record Result(String worldName, UUID worldId, World.Environment environment, int chunkX, int chunkZ,
                         String regionFile, long inhabitedTime, WorldSettings settings, ChunkRules.Decision decision,
                         List<Cover> covers, List<String> warnings) {
        public Result {
            covers = List.copyOf(covers);
            warnings = List.copyOf(warnings);
        }
    }

    private final ChunkDustPlugin plugin;

    CheckCommand(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    /** /dust check. Call on the player's own thread (where their commands run). */
    void check(Player player) {
        run(player, result -> show(player, result),
                error -> ProtectionCommands.sendFailure(plugin, player, "check", error));
    }

    /**
     * Checks the chunk the player stands in. Call on the player's own thread. Exactly one of the callbacks
     * runs, later, on the player's thread (neither does if the player leaves first). Errors other than a
     * {@link ProtectionException} are logged before {@code failed} gets them.
     *
     * @param done   gets the result
     * @param failed gets the cause (a {@link ProtectionException} lists what couldn't be loaded)
     */
    public void run(Player player, Consumer<Result> done, Consumer<Throwable> failed) {
        // The chunk can only be read on the thread that owns it, which is the player's.
        Chunk chunk = player.getLocation().getChunk();
        int x = chunk.getX();
        int z = chunk.getZ();
        long inhabited = chunk.getInhabitedTime();
        World world = chunk.getWorld();
        // Spawn, force-loaded chunks and claims can only be read on the global region.
        plugin.tasks().global(() -> {
            WorldTarget.Capture capture;
            CompletableFuture<ProtectionService.Result> snapshot;
            try {
                capture = WorldTarget.capture(world, plugin.pluginConfig(), null);
                snapshot = plugin.protectionService().snapshot(List.of(world), true);
            } catch (RuntimeException | LinkageError e) {
                fail(player, e, failed);
                return;
            }
            snapshot.orTimeout(SNAPSHOT_TIMEOUT.toMinutes(), TimeUnit.MINUTES).whenComplete((protections, error) -> {
                if (error != null) {
                    fail(player, error, failed);
                    return;
                }
                Result result;
                try {
                    // Block entities aren't known for a live chunk, so that rule is skipped here.
                    WorldTarget target = capture.withProtections(protections.snapshot(), Set.of());
                    // A loaded chunk the player stands in is always fully generated.
                    ChunkData data = new ChunkData(-1, true, x, z, true, inhabited, "minecraft:full", false,
                            List.of());
                    ChunkRules.Decision decision = target.rules().decide(x, z, data);
                    List<Cover> covers = covers(protections.snapshot(), capture, x, z);
                    result = new Result(capture.worldName(), capture.worldId(), capture.environment(), x, z,
                            RegionPos.ofChunk(x, z).fileName(), inhabited, target.settings(), decision, covers,
                            protections.warnings());
                } catch (RuntimeException | LinkageError e) {
                    fail(player, e, failed);
                    return;
                }
                plugin.tasks().forPlayer(player, () -> done.accept(result));
            });
        });
    }

    /**
     * Every protection covering a chunk: snapshot areas (with their source's padding) plus the spawn
     * radius and keep radius. Sorted by keep reason in the order {@link Verdict} lists them, which is the
     * order {@link dev.zorve.chunkdust.scan.ProtectionIndex#combine} uses to pick what a scan reports.
     */
    static List<Cover> covers(ProtectionSnapshot snapshot, WorldTarget.Capture world, int x, int z) {
        List<Cover> covers = new ArrayList<>();
        WorldSettings settings = world.settings();
        int spawnRadius = settings.keepSpawnRadius();
        if (spawnRadius > 0 && ChunkGeometry.touchesCircle(x, z, world.spawnBlockX(), world.spawnBlockZ(),
                spawnRadius)) {
            covers.add(new Cover(Verdict.KEEP_SPAWN_RADIUS, Cover.SPAWN_RADIUS, "spawn radius", null, null, 0, false,
                    world.spawnBlockX(), world.spawnBlockZ(), spawnRadius));
        }
        RadiusSetting keep = settings.keepRadius();
        if (keep.radius() > 0) {
            int cx = keep.resolveX(world.spawnBlockX());
            int cz = keep.resolveZ(world.spawnBlockZ());
            if (ChunkGeometry.touchesCircle(x, z, cx, cz, keep.radius())) {
                covers.add(new Cover(Verdict.KEEP_KEEP_RADIUS, Cover.KEEP_RADIUS, "keep radius", null, null, 0,
                        false, cx, cz, keep.radius()));
            }
        }
        for (SourceSnapshot source : snapshot.sources()) {
            for (ChunkRect area : source.areas()) {
                if (area.inWorld(world.worldId(), world.worldName())
                        && area.padded(source.padding()).contains(x, z)) {
                    covers.add(new Cover(source.verdict(), source.id(), source.reportSource(area), area.label(), area,
                            source.padding(), !area.contains(x, z), 0, 0, 0));
                }
            }
        }
        covers.sort(Comparator.comparingInt(cover -> cover.verdict().ordinal()));
        return covers;
    }

    /** Logs anything but a protection problem, then hands the cause to {@code failed} on the player's thread. */
    private void fail(Player player, Throwable error, Consumer<Throwable> failed) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (!(cause instanceof ProtectionException)) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't check a chunk for " + player.getName(), cause);
        }
        plugin.tasks().forPlayer(player, () -> failed.accept(cause));
    }

    private void show(Player player, Result result) {
        Messages msg = plugin.messages();
        PluginConfig config = plugin.pluginConfig();
        ChunkRules.Decision decision = result.decision();

        msg.send(player, "check.header",
                Placeholder.unparsed("x", String.valueOf(result.chunkX())),
                Placeholder.unparsed("z", String.valueOf(result.chunkZ())),
                Placeholder.unparsed("world", result.worldName()),
                Placeholder.unparsed("region", result.regionFile()));
        msg.send(player, "check.time",
                Placeholder.unparsed("time", TimeParser.formatHuman(result.inhabitedTime())),
                Placeholder.unparsed("ticks", String.valueOf(result.inhabitedTime())));
        long threshold = result.settings().thresholdTicks();
        msg.send(player, "check.threshold",
                Placeholder.unparsed("time", TimeParser.formatHuman(threshold)),
                Placeholder.unparsed("ticks", String.valueOf(threshold)));
        String reason = msg.raw("verdict." + decision.verdict().name());
        msg.send(player, decision.verdict().delete() ? "check.delete" : "check.keep",
                Placeholder.unparsed("reason", reason));
        if (decision.source() != null) {
            if (decision.detail() != null && !decision.source().endsWith(decision.detail())) {
                msg.send(player, "check.source-detail",
                        Placeholder.unparsed("source", decision.source()),
                        Placeholder.unparsed("detail", decision.detail()));
            } else {
                msg.send(player, "check.source", Placeholder.unparsed("source", decision.source()));
            }
        }
        for (String warning : result.warnings()) {
            msg.send(player, "check.protection-warning", Placeholder.unparsed("problem", warning));
        }
        if (!result.settings().enabled()) {
            msg.send(player, "check.world-disabled");
        }
        if (config.blockEntitiesEnabled()) {
            msg.send(player, "check.block-entities-note");
        }
    }
}
