package dev.zorve.chunkdust.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.trim.TrimStartup;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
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
    public static final String PERM_PROVIDERS = "chunkdust.providers";
    public static final String PERM_PROTECT_LIST = "chunkdust.protect.list";
    public static final String PERM_PROTECT_ADD = "chunkdust.protect.add";
    public static final String PERM_PROTECT_REMOVE = "chunkdust.protect.remove";
    public static final String PERM_RUN = "chunkdust.run";
    public static final String PERM_CANCEL = "chunkdust.cancel";
    public static final String PERM_STATUS = "chunkdust.status";
    public static final String PERM_NOTIFY = "chunkdust.notify";
    public static final String PERM_GUI = "chunkdust.gui";
    public static final String PERM_SETTINGS = "chunkdust.settings";
    public static final String PERM_PROTECT_TELEPORT = "chunkdust.protect.teleport";
    public static final String PERM_RESTART = "chunkdust.restart";

    /** Biggest radius for /dust protect here, in chunks. */
    private static final int MAX_ZONE_RADIUS = 1024;

    private static final List<String> TIME_EXAMPLES = List.of("30s", "1m", "3m", "5m", "10m", "30m", "1h");

    private final ChunkDustPlugin plugin;
    private final ScanCommands scans;
    private final CheckCommand check;
    private final ProtectionCommands protections;
    private final TrimCommands trims;

    public DustCommand(ChunkDustPlugin plugin) {
        this.plugin = plugin;
        this.scans = new ScanCommands(plugin);
        this.trims = new TrimCommands(plugin, scans);
        this.check = new CheckCommand(plugin);
        this.protections = new ProtectionCommands(plugin);
    }

    public void register(Commands registrar) {
        LiteralCommandNode<CommandSourceStack> root = Commands.literal("chunkdust")
                .executes(run(this::openMenuOrHelp))
                .then(Commands.literal("help").executes(run(this::sendHelp)))
                .then(scanNode())
                .then(runNode())
                .then(Commands.literal("confirm")
                        .requires(permission(PERM_RUN))
                        .then(Commands.argument("code", StringArgumentType.word())
                                .executes(ctx -> {
                                    trims.confirm(ctx.getSource().getSender(), arg(ctx, "code"));
                                    return Command.SINGLE_SUCCESS;
                                })))
                .then(Commands.literal("cancel")
                        .requires(permission(PERM_CANCEL))
                        .executes(run(trims::cancel)))
                .then(Commands.literal("status")
                        .requires(permission(PERM_STATUS))
                        .executes(run(trims::status)))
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
                .then(protectNode())
                .then(Commands.literal("providers")
                        .requires(permission(PERM_PROVIDERS))
                        .executes(run(protections::providers)))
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

    // /dust run [world|all] [--threshold <time>]
    private ArgumentBuilder<CommandSourceStack, ?> runNode() {
        return Commands.literal("run")
                .requires(permission(PERM_RUN))
                .executes(run(s -> trims.run(s, null, null)))
                .then(runThresholdFlag(null))
                .then(Commands.argument("world", StringArgumentType.word())
                        .suggests(worlds(true))
                        .executes(ctx -> {
                            trims.run(ctx.getSource().getSender(), arg(ctx, "world"), null);
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(runThresholdFlag("world")));
    }

    private ArgumentBuilder<CommandSourceStack, ?> runThresholdFlag(String worldArg) {
        return Commands.literal("--threshold")
                .then(Commands.argument("time", StringArgumentType.word())
                        .suggests(times())
                        .executes(ctx -> {
                            String world = worldArg == null ? null : arg(ctx, worldArg);
                            trims.run(ctx.getSource().getSender(), world, arg(ctx, "time"));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    public ScanCommands scans() {
        return scans;
    }

    public TrimCommands trims() {
        return trims;
    }

    public CheckCommand check() {
        return check;
    }

    public ProtectionCommands protections() {
        return protections;
    }

    /** /dust on its own: the menu for players who may open it, the help for everyone else. */
    private void openMenuOrHelp(CommandSender sender) {
        if (sender instanceof Player player && player.hasPermission(PERM_GUI) && plugin.gui() != null) {
            plugin.gui().openMain(player);
        } else {
            sendHelp(sender);
        }
    }

    /** Tells a player or the console what the trim at this start did (used when admins join). */
    public void sendStartupRun(CommandSender sender, TrimStartup.Run run) {
        trims.sendStartupRun(sender, run);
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

    // /dust protect here <name> [radiusChunks] | area <name> <x1> <z1> <x2> <z2> [world] | remove <name> | list
    private ArgumentBuilder<CommandSourceStack, ?> protectNode() {
        return Commands.literal("protect")
                .requires(source -> source.getSender().hasPermission(PERM_PROTECT_LIST)
                        || source.getSender().hasPermission(PERM_PROTECT_ADD)
                        || source.getSender().hasPermission(PERM_PROTECT_REMOVE))
                .then(Commands.literal("list")
                        .requires(permission(PERM_PROTECT_LIST))
                        .executes(run(protections::list)))
                .then(Commands.literal("here")
                        .requires(permission(PERM_PROTECT_ADD))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> {
                                    protectHere(ctx.getSource().getSender(), arg(ctx, "name"),
                                            ProtectionCommands.DEFAULT_HERE_RADIUS);
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("radiusChunks", IntegerArgumentType.integer(0, MAX_ZONE_RADIUS))
                                        .suggests(suggest(List.of("0", "1", "2", "4", "8", "16")))
                                        .executes(ctx -> {
                                            protectHere(ctx.getSource().getSender(), arg(ctx, "name"),
                                                    IntegerArgumentType.getInteger(ctx, "radiusChunks"));
                                            return Command.SINGLE_SUCCESS;
                                        }))))
                .then(Commands.literal("area")
                        .requires(permission(PERM_PROTECT_ADD))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(blockCoordinate("x1", true)
                                        .then(blockCoordinate("z1", false)
                                                .then(blockCoordinate("x2", true)
                                                        .then(areaEnd()))))))
                .then(Commands.literal("remove")
                        .requires(permission(PERM_PROTECT_REMOVE))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    String typed = builder.getRemainingLowerCase();
                                    for (String name : protections.zoneNames()) {
                                        if (name.toLowerCase(Locale.ROOT).startsWith(typed)) {
                                            builder.suggest(name);
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    protections.remove(ctx.getSource().getSender(), arg(ctx, "name"));
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    // <z2> [world], the end of /dust protect area
    private ArgumentBuilder<CommandSourceStack, ?> areaEnd() {
        return blockCoordinate("z2", false)
                .executes(ctx -> protectArea(ctx, null))
                .then(Commands.argument("world", StringArgumentType.word())
                        .suggests(worlds(false))
                        .executes(ctx -> protectArea(ctx, arg(ctx, "world"))));
    }

    private void protectHere(CommandSender sender, String name, int radius) {
        if (sender instanceof Player player) {
            protections.here(player, name, radius);
        } else {
            plugin.messages().send(sender, "general.players-only");
        }
    }

    private int protectArea(CommandContext<CommandSourceStack> ctx, String world) {
        protections.area(ctx.getSource().getSender(), arg(ctx, "name"),
                IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"), world);
        return Command.SINGLE_SUCCESS;
    }

    /** An integer block coordinate that suggests the player's own X or Z. */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, Integer> blockCoordinate(
            String name, boolean xAxis) {
        return Commands.argument(name, IntegerArgumentType.integer())
                .suggests((ctx, builder) -> {
                    if (ctx.getSource().getSender() instanceof Player player) {
                        // Reading the player's position for a suggestion: a racy read at worst, no world access.
                        Location location = player.getLocation();
                        String own = String.valueOf(xAxis ? location.getBlockX() : location.getBlockZ());
                        if (own.startsWith(builder.getRemaining())) {
                            builder.suggest(own);
                        }
                    }
                    return builder.buildFuture();
                });
    }

    // ---- helpers ----

    private static SuggestionProvider<CommandSourceStack> suggest(List<String> values) {
        return (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            for (String value : values) {
                if (value.startsWith(typed)) {
                    builder.suggest(value);
                }
            }
            return builder.buildFuture();
        };
    }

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

    public void sendHelp(CommandSender sender) {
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
        if (sender.hasPermission(PERM_RUN)) {
            helpLine(sender, "run [world|all] [--threshold 5m]", "run");
            helpLine(sender, "confirm <code>", "confirm");
        }
        if (sender.hasPermission(PERM_CANCEL)) {
            helpLine(sender, "cancel", "cancel");
        }
        if (sender.hasPermission(PERM_STATUS)) {
            helpLine(sender, "status", "status");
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
        if (sender.hasPermission(PERM_PROTECT_ADD)) {
            helpLine(sender, "protect here <name> [radiusChunks]", "protect-here");
            helpLine(sender, "protect area <name> <x1> <z1> <x2> <z2> [world]", "protect-area");
        }
        if (sender.hasPermission(PERM_PROTECT_REMOVE)) {
            helpLine(sender, "protect remove <name>", "protect-remove");
        }
        if (sender.hasPermission(PERM_PROTECT_LIST)) {
            helpLine(sender, "protect list", "protect-list");
        }
        if (sender.hasPermission(PERM_PROVIDERS)) {
            helpLine(sender, "providers", "providers");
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

    public void reload(CommandSender sender) {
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
