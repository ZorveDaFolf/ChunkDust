package dev.zorve.chunkdust.command;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.protection.ProtectionService;
import dev.zorve.chunkdust.region.ChunkData;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.scan.ChunkRules;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.util.TimeParser;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * /dust check: runs the same rules a scan would on the chunk the player stands in, using the live
 * InhabitedTime from the loaded chunk.
 */
final class CheckCommand {

    /** How long a check waits for its protection snapshot before telling the player it failed. */
    private static final Duration SNAPSHOT_TIMEOUT = Duration.ofMinutes(5);

    private final ChunkDustPlugin plugin;

    CheckCommand(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    /** Call on the player's own thread (where their commands run). */
    void check(Player player) {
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
                fail(player, e);
                return;
            }
            snapshot.orTimeout(SNAPSHOT_TIMEOUT.toMinutes(), TimeUnit.MINUTES).whenComplete((protections, error) -> {
                if (error != null) {
                    fail(player, error);
                    return;
                }
                try {
                    // Block entities aren't known for a live chunk, so that rule is skipped here.
                    WorldTarget target = capture.withProtections(protections.snapshot(), Set.of());
                    // A loaded chunk the player stands in is always fully generated.
                    ChunkData data = new ChunkData(-1, true, x, z, true, inhabited, "minecraft:full", false,
                            List.of());
                    ChunkRules.Decision decision = target.rules().decide(x, z, data);
                    plugin.tasks().forPlayer(player, () -> show(player, world, x, z, inhabited, target, decision,
                            protections.warnings()));
                } catch (RuntimeException | LinkageError e) {
                    fail(player, e);
                }
            });
        });
    }

    /** Tells the player the check failed; anything but a protection problem also goes to the console. */
    private void fail(Player player, Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (!(cause instanceof ProtectionException)) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't check a chunk for " + player.getName(), cause);
        }
        plugin.tasks().forPlayer(player, () -> ProtectionCommands.sendFailure(plugin, player, "check", cause));
    }

    private void show(Player player, World world, int x, int z, long inhabited, WorldTarget target,
                      ChunkRules.Decision decision, List<String> warnings) {
        Messages msg = plugin.messages();
        PluginConfig config = plugin.pluginConfig();

        msg.send(player, "check.header",
                Placeholder.unparsed("x", String.valueOf(x)),
                Placeholder.unparsed("z", String.valueOf(z)),
                Placeholder.unparsed("world", world.getName()),
                Placeholder.unparsed("region", RegionPos.ofChunk(x, z).fileName()));
        msg.send(player, "check.time",
                Placeholder.unparsed("time", TimeParser.formatHuman(inhabited)),
                Placeholder.unparsed("ticks", String.valueOf(inhabited)));
        long threshold = target.settings().thresholdTicks();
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
        for (String warning : warnings) {
            msg.send(player, "check.protection-warning", Placeholder.unparsed("problem", warning));
        }
        if (!target.settings().enabled()) {
            msg.send(player, "check.world-disabled");
        }
        if (config.blockEntitiesEnabled()) {
            msg.send(player, "check.block-entities-note");
        }
    }
}
