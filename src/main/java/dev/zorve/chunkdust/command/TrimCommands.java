package dev.zorve.chunkdust.command;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.ChunkDustPlugin;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.protection.ProtectionRegistry;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.trim.TrimExecutor;
import dev.zorve.chunkdust.trim.TrimJob;
import dev.zorve.chunkdust.trim.TrimJobStore;
import dev.zorve.chunkdust.trim.TrimService;
import dev.zorve.chunkdust.trim.TrimStartup;
import dev.zorve.chunkdust.util.Format;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.logging.Level;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /dust run, /dust confirm, /dust cancel and /dust status. */
public final class TrimCommands {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");

    private final ChunkDustPlugin plugin;
    private final ScanCommands scans;

    TrimCommands(ChunkDustPlugin plugin, ScanCommands scans) {
        this.plugin = plugin;
        this.scans = scans;
    }

    private Messages msg() {
        return plugin.messages();
    }

    private TrimService trims() {
        return plugin.trimService();
    }

    // ---- run ----

    void run(CommandSender sender, String target, String thresholdText) {
        if (trims().store().hasPending()) {
            sendAlreadyQueued(sender);
            return;
        }
        scans.scan(sender, target, thresholdText, result -> offer(sender, result));
    }

    private void offer(CommandSender sender, ScanResult result) {
        ProtectionSnapshot snapshot = plugin.scanService().snapshotOf(result.id());
        TrimService.Problem problem = trims().offerProblem(result, snapshot);
        if (problem != null) {
            if (problem.key().equals("trim.already-queued")) {
                sendAlreadyQueued(sender);
            } else {
                msg().send(sender, problem.key(),
                        Placeholder.unparsed("folder", problem.detail() == null ? "" : problem.detail()));
            }
            return;
        }
        TrimService.Offer offer = trims().offer(sender, result, snapshot);
        String worlds = result.worlds().stream().filter(w -> w.toDelete() > 0).map(WorldScanResult::worldName)
                .collect(Collectors.joining(", "));
        msg().send(sender, "trim.confirm-summary",
                Placeholder.unparsed("chunks", Format.number(result.toDelete())),
                Placeholder.unparsed("worlds", worlds),
                Placeholder.unparsed("freed", Format.bytes(result.bytesFreed())));
        if (result.hasErrors()) {
            msg().send(sender, "trim.confirm-errors");
        }
        msg().send(sender, "trim.confirm-backup");
        String command = "/dust confirm " + offer.code();
        Component clickable = msg().get("trim.confirm-command", Placeholder.unparsed("command", command))
                .clickEvent(ClickEvent.suggestCommand(command));
        msg().send(sender, trims().restartsAfterQueue() ? "trim.confirm-how-restart" : "trim.confirm-how",
                Placeholder.component("command", clickable),
                Placeholder.unparsed("seconds", String.valueOf(TrimService.CODE_TTL.toSeconds())));
    }

    private void sendAlreadyQueued(CommandSender sender) {
        String id = "?";
        try {
            id = trims().store().pending().map(TrimJob::id).orElse("?");
        } catch (IOException e) {
            // the id is only for the message
        }
        msg().send(sender, "trim.already-queued", Placeholder.unparsed("id", id));
    }

    // ---- confirm ----

    void confirm(CommandSender sender, String code) {
        TrimService.Confirmed confirmed = trims().confirm(sender, code);
        switch (confirmed.state()) {
            case NO_OFFER -> msg().send(sender, "trim.no-offer");
            case WRONG_CODE -> msg().send(sender, "trim.wrong-code");
            case EXPIRED -> msg().send(sender, "trim.expired");
            case ALREADY_QUEUED -> sendAlreadyQueued(sender);
            case FAILED -> msg().send(sender, "trim.queue-failed",
                    Placeholder.unparsed("error", String.valueOf(confirmed.error())));
            case QUEUED -> onQueued(sender, confirmed.job());
        }
    }

    /**
     * Tells everyone who should know that a trim was queued and restarts the server if the config says so.
     * Used by /dust confirm and the menu.
     */
    public void onQueued(CommandSender sender, TrimJob job) {
        TagResolver[] values = {
                Placeholder.unparsed("id", job.id()),
                Placeholder.unparsed("by", job.createdBy()),
                Placeholder.unparsed("chunks", Format.number(job.expectedChunks())),
                Placeholder.unparsed("worlds", job.worlds().stream().map(TrimJob.WorldEntry::name)
                        .collect(Collectors.joining(", ")))
        };
        msg().send(sender, "trim.queued", values);
        msg().send(sender, "trim.queued-backup", values);
        if (sender instanceof Player player) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.2f);
        }
        notifyOthers(sender, "trim.notify-queued", values);
        if (trims().restartsAfterQueue()) {
            restartNow();
        } else {
            msg().send(sender, "trim.queued-later");
        }
    }

    /** Restarts the server in a few seconds (to run the queued trim) and tells everyone online. */
    public void restartNow() {
        trims().restartSoon(() -> {
            msg().send(Bukkit.getConsoleSender(), "trim.restarting");
            for (Player player : Bukkit.getOnlinePlayers()) {
                plugin.tasks().forPlayer(player, () -> msg().send(player, "trim.restarting"));
            }
        });
    }

    // ---- cancel ----

    public void cancel(CommandSender sender) {
        String id;
        try {
            id = trims().store().pending().map(TrimJob::id).orElse(null);
        } catch (IOException e) {
            id = null;
        }
        TrimJobStore.CancelResult result;
        try {
            result = trims().cancel(sender);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't cancel the queued trim", e);
            msg().send(sender, "trim.cancel-failed", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
            return;
        }
        TagResolver idTag = Placeholder.unparsed("id", id == null ? "?" : id);
        TagResolver byTag = Placeholder.unparsed("by", sender instanceof Player p ? p.getName() : "Console");
        switch (result) {
            case NOTHING_PENDING -> msg().send(sender, "trim.cancel-nothing");
            case CANCELLED -> {
                msg().send(sender, "trim.cancelled", idTag);
                notifyOthers(sender, "trim.notify-cancelled", idTag, byTag);
            }
            case FINISH_STARTED -> {
                msg().send(sender, "trim.cancel-started", idTag);
                notifyOthers(sender, "trim.notify-cancelled", idTag, byTag);
            }
        }
    }

    // ---- status ----

    void status(CommandSender sender) {
        Messages msg = msg();
        msg.send(sender, "status.header");
        TrimJobStore store = trims().store();
        try {
            Optional<TrimJob> pending = store.pending();
            if (pending.isEmpty()) {
                msg.send(sender, "status.pending-none");
            } else {
                TrimJob job = pending.get();
                TagResolver id = Placeholder.unparsed("id", job.id());
                if (job.cancelled()) {
                    msg.send(sender, "status.pending-cancelled", id);
                } else if (store.started(job.id())) {
                    msg.send(sender, "status.pending-started", id);
                } else {
                    msg.send(sender, "status.pending", id,
                            Placeholder.unparsed("by", job.createdBy()),
                            Placeholder.unparsed("when", when(job.createdAt())),
                            Placeholder.unparsed("worlds", job.worlds().stream().map(TrimJob.WorldEntry::name)
                                    .collect(Collectors.joining(", "))),
                            Placeholder.unparsed("chunks", Format.number(job.expectedChunks())));
                }
            }
        } catch (IOException e) {
            msg.send(sender, "status.pending-broken", Placeholder.unparsed("error", String.valueOf(e.getMessage())));
        }

        TrimStartup.Run run = trims().startupRun();
        if (run != null) {
            sendStartupRun(sender, run);
        }

        try {
            Optional<JsonObject> last = store.lastDone();
            if (last.isPresent() && last.get().has("result") && last.get().get("result").isJsonObject()) {
                JsonObject result = last.get().getAsJsonObject("result");
                JsonObject job = last.get().has("job") && last.get().get("job").isJsonObject()
                        ? last.get().getAsJsonObject("job") : new JsonObject();
                msg.send(sender, "status.last-run",
                        Placeholder.unparsed("id", text(job, "id")),
                        Placeholder.component("state", msg.get("status.run-" + runState(text(result, "state")))),
                        Placeholder.unparsed("chunks", Format.number(number(result, "chunksDeleted"))),
                        Placeholder.unparsed("when", whenText(text(result, "finishedAt"))));
            } else {
                msg.send(sender, "status.last-run-none");
            }
        } catch (IOException e) {
            msg.send(sender, "status.last-run-none");
        }

        if (plugin.scanService().isRunning()) {
            msg.send(sender, "status.scan-running");
        }
        try {
            Optional<String> latest = plugin.reportStore().latestId();
            Optional<JsonObject> report = latest.isPresent() ? plugin.reportStore().load(latest.get()) : Optional.empty();
            if (report.isPresent()) {
                JsonObject totals = report.get().has("totals") && report.get().get("totals").isJsonObject()
                        ? report.get().getAsJsonObject("totals") : new JsonObject();
                boolean trim = "trim".equals(text(report.get(), "type"));
                msg.send(sender, trim ? "status.last-report-trim" : "status.last-report",
                        Placeholder.unparsed("id", latest.get()),
                        Placeholder.unparsed("delete", Format.number(number(totals, "toDelete"))));
            } else {
                msg.send(sender, "status.last-report-none");
            }
        } catch (IOException e) {
            msg.send(sender, "status.last-report-none");
        }

        ProtectionRegistry.Detected detected =
                plugin.protectionService().registry().detect(plugin.pluginConfig().protection());
        if (detected.running().isEmpty()) {
            msg.send(sender, "status.claims-none");
        } else {
            msg.send(sender, "status.claims", Placeholder.unparsed("plugins", String.join(", ", detected.running())));
        }
    }

    /** Tells a player or the console what the trim at this start did. */
    void sendStartupRun(CommandSender sender, TrimStartup.Run run) {
        switch (run.state()) {
            case DONE -> msg().send(sender, "trim.startup-done",
                    Placeholder.unparsed("chunks", Format.number(run.chunksDeleted())),
                    Placeholder.unparsed("freed", Format.bytes(run.bytesFreed())),
                    Placeholder.unparsed("id", run.reportId() == null ? "" : run.reportId()));
            case INCOMPLETE -> msg().send(sender, "trim.startup-incomplete",
                    Placeholder.unparsed("count", String.valueOf(run.errors())));
            case REFUSED -> msg().send(sender, "trim.startup-refused",
                    Placeholder.unparsed("reason", String.valueOf(run.refusal())));
        }
    }

    private void notifyOthers(CommandSender sender, String key, TagResolver... values) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player != sender && player.hasPermission(DustCommand.PERM_NOTIFY)) {
                plugin.tasks().forPlayer(player, () -> msg().send(player, key, values));
            }
        }
        if (sender instanceof Player) {
            msg().send(Bukkit.getConsoleSender(), key, values);
        }
    }

    private String when(Instant time) {
        return WHEN.format(time.atZone(plugin.pluginConfig().timezone()));
    }

    private String whenText(String iso) {
        try {
            return when(Instant.parse(iso));
        } catch (DateTimeParseException | NullPointerException e) {
            return "?";
        }
    }

    private static String runState(String state) {
        return switch (state) {
            case "done", "cancelled", "incomplete" -> state;
            default -> "unknown";
        };
    }

    private static String text(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : "?";
    }

    private static long number(JsonObject json, String key) {
        try {
            return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsLong() : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
