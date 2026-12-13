package dev.zorve.chunkdust.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.message.Messages;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.List;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;

/** The /chunkdust command (alias /dust). */
public final class DustCommand {

    public static final String PERM_RELOAD = "chunkdust.reload";

    private final ChunkDustPlugin plugin;

    public DustCommand(ChunkDustPlugin plugin) {
        this.plugin = plugin;
    }

    public void register(Commands registrar) {
        LiteralCommandNode<CommandSourceStack> root = Commands.literal("chunkdust")
                .executes(ctx -> {
                    // Phase 4: players get the menu here. Until then everyone gets help.
                    sendHelp(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.literal("help")
                        .executes(ctx -> {
                            sendHelp(ctx.getSource().getSender());
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("reload")
                        .requires(src -> src.getSender().hasPermission(PERM_RELOAD))
                        .executes(ctx -> {
                            reload(ctx.getSource().getSender());
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();

        registrar.register(root, "Trim unused chunks by InhabitedTime", List.of("dust"));
    }

    private void sendHelp(CommandSender sender) {
        Messages msg = plugin.messages();
        msg.send(sender, "help.header",
                Placeholder.unparsed("version", plugin.getPluginMeta().getVersion()));
        helpLine(sender, "help", "help");
        if (sender.hasPermission(PERM_RELOAD)) {
            helpLine(sender, "reload", "reload");
        }
        msg.send(sender, "help.footer");
    }

    private void helpLine(CommandSender sender, String usage, String key) {
        Messages msg = plugin.messages();
        msg.send(sender, "help.line",
                Placeholder.unparsed("usage", usage),
                Placeholder.component("description", msg.get("help.commands." + key)));
    }

    private void reload(CommandSender sender) {
        try {
            plugin.reloadAll();
            plugin.messages().send(sender, "general.reloaded");
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Reload failed", e);
            plugin.messages().send(sender, "general.reload-failed",
                    Placeholder.unparsed("error", String.valueOf(e.getMessage())));
        }
    }
}
