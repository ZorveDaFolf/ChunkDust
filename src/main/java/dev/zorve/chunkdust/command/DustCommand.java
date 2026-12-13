package dev.zorve.chunkdust.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.message.Messages;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** The /chunkdust command (alias /dust). */
public final class DustCommand {

    public static final String PERM_SCAN = "chunkdust.scan";
    public static final String PERM_SCAN_STOP = "chunkdust.scan.stop";
    public static final String PERM_REPORT = "chunkdust.report";
    public static final String PERM_REPORT_EXPORT = "chunkdust.report.export";
    public static final String PERM_RADIUS = "chunkdust.radius";
    public static final String PERM_CHECK = "chunkdust.check";
    public static final String PERM_RELOAD = "chunkdust.reload";

    private static final List<String> TIME_EXAMPLES = List.of("30s", "1m", "3m", "5m", "10m", "30m", "1h");

    private final ChunkDustPlugin plugin;
    private final ScanCommands scans;
    private final CheckCommand check;

    public DustCommand(ChunkDustPlugin plugin) {
        this.plugin = plugin;
        this.scans = new ScanCommands(plugin);
        this.check = new CheckCommand(plugin);
    }

    public void register(Commands registrar) {
        LiteralCommandNode<CommandSourceStack> root = Commands.literal("chunkdust")
                .executes(run(this::sendHelp)) // Phase 4: players get the menu here.
                .then(Commands.literal("help").executes(run(this::sendHelp)))
                .then(scanNode())
                .then(reportNode())
                .then(radiusNode())
                .then(Commands.literal("check")
                        .requires(permission(PERM_CHECK))
                        .executes(ctx -> {
                            CommandSender sender = ctx.getSource().getSender();
                            if (sender instanceof Player player) {
                                check.check(player);
                            } else {
                                plugin.messages().send(sender, "general.players-only");
                            }
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("reload")
                        .requires(permission(PERM_RELOAD))
                        .executes(run(this::reload)))
                .build();

        registrar.register(root, "Trim unused chunks by InhabitedTime", List.of("dust"));
    }

    // /dust scan [world|all] [--threshold <time>] | /dust scan stop
    private ArgumentBuilder<CommandSourceStack, ?> scanNode() {
        return Commands.literal("scan")
                .requires(permission(PERM_SCAN))
                .executes(run(s -> scans.scan(s, null, null)))
                .then(Commands.literal("stop")
                        .requires(permission(PERM_SCAN_STOP))
                        .executes(run(scans::stopScan)))
                .then(thresholdFlag(null))
                .then(Commands.argument("world", StringArgumentType.word())
                        .suggests(worlds(true))
                        .executes(ctx -> {
                            scans.scan(ctx.getSource().getSender(), arg(ctx, "world"), null);
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(thresholdFlag("world")));
    }

    private ArgumentBuilder<CommandSourceStack, ?> thresholdFlag(String worldArg) {
        return Commands.literal("--threshold")
                .then(Commands.argument("time", StringArgumentType.word())
                        .suggests(times())
                        .executes(ctx -> {
                            String world = worldArg == null ? null : arg(ctx, worldArg);
                            scans.scan(ctx.getSource().getSender(), world, arg(ctx, "time"));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    // /dust report [id] | /dust report export [id] [json|csv]
    private ArgumentBuilder<CommandSourceStack, ?> reportNode() {
        return Commands.literal("report")
                .requires(source -> source.getSender().hasPermission(PERM_REPORT)
                        || source.getSender().hasPermission(PERM_REPORT_EXPORT))
                .executes(run(s -> scans.report(s, null)))
                .then(Commands.literal("export")
                        .requires(permission(PERM_REPORT_EXPORT))
                        .executes(run(s -> scans.export(s, null, null)))
                        .then(formatLiteral("json", null))
                        .then(formatLiteral("csv", null))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests(reportIds())
                                .executes(ctx -> {
                                    scans.export(ctx.getSource().getSender(), arg(ctx, "id"), null);
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(formatLiteral("json", "id"))
                                .then(formatLiteral("csv", "id"))))
                .then(Commands.argument("id", StringArgumentType.word())
                        .requires(permission(PERM_REPORT))
                        .suggests(reportIds())
                        .executes(ctx -> {
                            scans.report(ctx.getSource().getSender(), arg(ctx, "id"));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private ArgumentBuilder<CommandSourceStack, ?> formatLiteral(String format, String idArg) {
        return Commands.literal(format).executes(ctx -> {
            String id = idArg == null ? null : arg(ctx, idArg);
            scans.export(ctx.getSource().getSender(), id, format);
            return Command.SINGLE_SUCCESS;
        });
    }

    // /dust radius [world] [minTime]
    private ArgumentBuilder<CommandSourceStack, ?> radiusNode() {
        return Commands.literal("radius")
                .requires(permission(PERM_RADIUS))
                .executes(run(s -> scans.radius(s, null, null)))
                .then(Commands.argument("world", StringArgumentType.word())
                        .suggests(worlds(false))
                        .executes(ctx -> {
                            scans.radius(ctx.getSource().getSender(), arg(ctx, "world"), null);
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(Commands.argument("minTime", StringArgumentType.word())
                                .suggests(times())
                                .executes(ctx -> {
                                    scans.radius(ctx.getSource().getSender(), arg(ctx, "world"), arg(ctx, "minTime"));
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    // ---- helpers ----

    private static com.mojang.brigadier.Command<CommandSourceStack> run(Consumer<CommandSender> action) {
        return ctx -> {
            action.accept(ctx.getSource().getSender());
            return Command.SINGLE_SUCCESS;
        };
    }

    private static java.util.function.Predicate<CommandSourceStack> permission(String node) {
        return source -> source.getSender().hasPermission(node);
    }

    private static String arg(CommandContext<CommandSourceStack> ctx, String name) {
        return StringArgumentType.getString(ctx, name);
    }

    private static SuggestionProvider<CommandSourceStack> worlds(boolean includeAll) {
        return (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            if (includeAll && "all".startsWith(typed)) {
                builder.suggest("all");
            }
            for (World world : Bukkit.getWorlds()) {
                if (world.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                    builder.suggest(world.getName());
                }
            }
            return builder.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> times() {
        return (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            for (String example : TIME_EXAMPLES) {
                if (example.startsWith(typed)) {
                    builder.suggest(example);
                }
            }
            return builder.buildFuture();
        };
    }

    private SuggestionProvider<CommandSourceStack> reportIds() {
        return (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            try {
                for (String id : plugin.reportStore().listIds()) {
                    if (id.startsWith(typed)) {
                        builder.suggest(id);
                    }
                }
            } catch (IOException ignored) {
                // no suggestions if the folder can't be read
            }
            return builder.buildFuture();
        };
    }

    private void sendHelp(CommandSender sender) {
        Messages msg = plugin.messages();
        msg.send(sender, "help.header",
                Placeholder.unparsed("version", plugin.getPluginMeta().getVersion()));
        helpLine(sender, "help", "help");
        if (sender.hasPermission(PERM_SCAN)) {
            helpLine(sender, "scan [world|all] [--threshold 5m]", "scan");
        }
        if (sender.hasPermission(PERM_SCAN_STOP)) {
            helpLine(sender, "scan stop", "scan-stop");
        }
        if (sender.hasPermission(PERM_REPORT)) {
            helpLine(sender, "report [id]", "report");
        }
        if (sender.hasPermission(PERM_REPORT_EXPORT)) {
            helpLine(sender, "report export [json|csv]", "report-export");
        }
        if (sender.hasPermission(PERM_RADIUS)) {
            helpLine(sender, "radius [world] [minTime]", "radius");
        }
        if (sender.hasPermission(PERM_CHECK)) {
            helpLine(sender, "check", "check");
        }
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
            int warnings = plugin.reloadAll();
            plugin.messages().send(sender, "general.reloaded");
            if (warnings > 0) {
                plugin.messages().send(sender, "general.config-warnings",
                        Placeholder.unparsed("count", String.valueOf(warnings)));
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Reload failed", e);
            plugin.messages().send(sender, "general.reload-failed",
                    Placeholder.unparsed("error", String.valueOf(e.getMessage())));
        }
    }
}
