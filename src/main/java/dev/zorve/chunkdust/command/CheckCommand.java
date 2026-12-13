package dev.zorve.chunkdust.command;

import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.region.ChunkData;
import dev.zorve.chunkdust.region.RegionPos;
import dev.zorve.chunkdust.scan.ChunkRules;
import dev.zorve.chunkdust.scan.WorldTarget;
import dev.zorve.chunkdust.util.TimeParser;
import java.util.List;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * /dust check: runs the same rules a scan would on the chunk the player stands in, using the live
 * InhabitedTime from the loaded chunk.
 */
final class CheckCommand {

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
        // Force-loaded chunks and spawn can only be read on the global region.
        plugin.tasks().global(() -> {
            WorldTarget target = WorldTarget.capture(world, plugin.pluginConfig(), null);
            // A loaded chunk the player stands in is always fully generated.
            ChunkData data = new ChunkData(-1, true, x, z, true, inhabited, "minecraft:full", false, List.of());
            ChunkRules.Decision decision = target.rules().decide(x, z, data);
            plugin.tasks().forPlayer(player, () -> show(player, world, x, z, inhabited, target, decision));
        });
    }

    private void show(Player player, World world, int x, int z, long inhabited, WorldTarget target,
                      ChunkRules.Decision decision) {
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
            msg.send(player, "check.source", Placeholder.unparsed("source", decision.source()));
        }
        if (!target.settings().enabled()) {
            msg.send(player, "check.world-disabled");
        }
        if (config.blockEntitiesEnabled()) {
            msg.send(player, "check.block-entities-note");
        }
    }
}
