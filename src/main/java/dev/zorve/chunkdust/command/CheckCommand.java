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

    void check(Player player) {
        Messages msg = plugin.messages();
        PluginConfig config = plugin.pluginConfig();
        Chunk chunk = player.getLocation().getChunk();
        int x = chunk.getX();
        int z = chunk.getZ();
        long inhabited = chunk.getInhabitedTime();

        WorldTarget target = WorldTarget.capture(chunk.getWorld(), config, null);
        // A loaded chunk the player stands in is always fully generated.
        ChunkData data = new ChunkData(-1, true, x, z, true, inhabited, "minecraft:full", false, List.of());
        ChunkRules.Decision decision = target.rules().decide(x, z, data);

        msg.send(player, "check.header",
                Placeholder.unparsed("x", String.valueOf(x)),
                Placeholder.unparsed("z", String.valueOf(z)),
                Placeholder.unparsed("world", chunk.getWorld().getName()),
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
