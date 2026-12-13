package dev.zorve.chunkdust.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.zorve.chunkdust.message.Messages;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.util.Format;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;

/** Prints a saved scan report (the summary JSON written by ReportStore) to chat. */
final class ReportPrinter {

    private final Messages msg;

    ReportPrinter(Messages msg) {
        this.msg = msg;
    }

    void print(CommandSender sender, JsonObject report) {
        String id = string(report, "id");
        String state = string(report, "state");
        JsonObject trim = report.has("trim") && report.get("trim").isJsonObject()
                ? report.getAsJsonObject("trim") : null;
        msg.send(sender, trim != null ? "report.header-trim" : "report.header",
                Placeholder.unparsed("id", id),
                Placeholder.component("state", msg.get("report.state-" + state.toLowerCase(java.util.Locale.ROOT))),
                Placeholder.unparsed("by", string(report, "startedBy")),
                Placeholder.unparsed("duration", Format.duration(Duration.ofMillis(number(report, "durationMillis")))));

        JsonObject totals = report.getAsJsonObject("totals");
        if (totals != null) {
            msg.send(sender, "report.totals",
                    Placeholder.unparsed("chunks", Format.number(number(totals, "chunks"))),
                    Placeholder.unparsed("delete", Format.number(number(totals, "toDelete"))),
                    Placeholder.unparsed("kept", Format.number(number(totals, "kept"))),
                    Placeholder.unparsed("unreadable", Format.number(number(totals, "unreadable"))),
                    Placeholder.unparsed("freed", Format.bytes(number(totals, "bytesFreed"))));
        }

        if (trim != null) {
            msg.send(sender, "report.trim-result",
                    Placeholder.unparsed("chunks", Format.number(number(trim, "chunksDeleted"))),
                    Placeholder.unparsed("freed", Format.bytes(number(trim, "bytesFreed"))),
                    Placeholder.unparsed("regions", Format.number(number(trim, "regions"))));
            JsonArray trimErrors = array(trim, "errors");
            if (trimErrors != null) {
                for (JsonElement error : trimErrors) {
                    msg.send(sender, "report.error", Placeholder.unparsed("error", error.getAsString()));
                }
            }
        }

        // Both are missing in reports from before protection providers existed.
        JsonArray protections = array(report, "protections");
        if (protections != null && !protections.isEmpty()) {
            List<Component> parts = new ArrayList<>();
            for (JsonElement element : protections) {
                JsonObject entry = element.getAsJsonObject();
                parts.add(msg.get("report.protection-entry",
                        Placeholder.unparsed("name", string(entry, "name")),
                        Placeholder.unparsed("areas", Format.number(number(entry, "areas")))));
            }
            msg.send(sender, "report.protections", Placeholder.component("sources", join(parts)));
        }
        JsonArray warnings = array(report, "protectionWarnings");
        if (warnings != null) {
            for (JsonElement warning : warnings) {
                msg.send(sender, "report.protection-warning", Placeholder.unparsed("problem", warning.getAsString()));
            }
        }

        JsonArray worlds = report.getAsJsonArray("worlds");
        if (worlds != null) {
            for (JsonElement element : worlds) {
                printWorld(sender, element.getAsJsonObject());
            }
        }
        msg.send(sender, "report.footer", Placeholder.unparsed("id", id));
    }

    private void printWorld(CommandSender sender, JsonObject world) {
        JsonObject settings = world.getAsJsonObject("settings");
        msg.send(sender, "report.world",
                Placeholder.unparsed("world", string(world, "name")),
                Placeholder.unparsed("chunks", Format.number(number(world, "chunks"))),
                Placeholder.unparsed("delete", Format.number(number(world, "toDelete"))),
                Placeholder.unparsed("threshold", settings == null ? "?" : string(settings, "threshold")),
                Placeholder.unparsed("regions", Format.number(number(world, "regionFiles"))),
                Placeholder.unparsed("size", Format.bytes(number(world, "regionBytes"))));

        JsonObject counts = world.getAsJsonObject("counts");
        JsonObject bySource = world.getAsJsonObject("keptBySource");
        List<Component> kept = new ArrayList<>();
        List<Component> deleted = new ArrayList<>();
        if (counts != null) {
            for (Map.Entry<String, JsonElement> entry : counts.entrySet()) {
                Verdict verdict;
                try {
                    verdict = Verdict.valueOf(entry.getKey());
                } catch (IllegalArgumentException e) {
                    continue; // written by a newer version
                }
                // Protections with a named source are listed by source below instead.
                if (!verdict.delete() && bySource != null && isProtection(verdict)) {
                    continue;
                }
                Component part = reason(msg.raw("verdict." + verdict.name()), entry.getValue().getAsLong());
                (verdict.delete() ? deleted : kept).add(part);
            }
        }
        if (bySource != null) {
            for (Map.Entry<String, JsonElement> entry : bySource.entrySet()) {
                kept.add(reason(entry.getKey(), entry.getValue().getAsLong()));
            }
        }
        if (!kept.isEmpty()) {
            msg.send(sender, "report.kept-by", Placeholder.component("reasons", join(kept)));
        }
        if (!deleted.isEmpty()) {
            msg.send(sender, "report.deleted-for", Placeholder.component("reasons", join(deleted)));
        }

        long problems = number(world, "problemCount");
        JsonArray samples = world.getAsJsonArray("problemSamples");
        if (problems > 0) {
            String sample = samples != null && !samples.isEmpty() ? samples.get(0).getAsString() : "?";
            msg.send(sender, "report.problems",
                    Placeholder.unparsed("count", Format.number(problems)),
                    Placeholder.unparsed("sample", sample));
        }
        JsonArray errors = world.getAsJsonArray("errors");
        if (errors != null) {
            for (JsonElement error : errors) {
                msg.send(sender, "report.error", Placeholder.unparsed("error", error.getAsString()));
            }
        }
    }

    private static boolean isProtection(Verdict verdict) {
        return switch (verdict) {
            case KEEP_MANUAL_ZONE, KEEP_SPAWN_RADIUS, KEEP_KEEP_RADIUS, KEEP_FORCE_LOADED, KEEP_CLAIM,
                 KEEP_PLAYER_POINT -> true;
            default -> false;
        };
    }

    private Component reason(String label, long count) {
        return msg.get("report.reason-entry",
                Placeholder.unparsed("reason", label),
                Placeholder.unparsed("count", Format.number(count)));
    }

    private static Component join(List<Component> parts) {
        return Component.join(JoinConfiguration.separator(Component.text(", ")), parts);
    }

    private static JsonArray array(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? "?" : element.getAsString();
    }

    private static long number(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? 0 : element.getAsLong();
    }
}
