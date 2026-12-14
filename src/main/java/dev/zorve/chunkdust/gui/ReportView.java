package dev.zorve.chunkdust.gui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.zorve.chunkdust.scan.Verdict;
import dev.zorve.chunkdust.util.Format;
import dev.zorve.chunkdust.util.TimeParser;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * Draws a scan or trim report (its summary JSON, see {@code ReportStore.toJson}) into rows 2 to 5 of a
 * 6-row menu: the summary in the middle of row 2, a red/lime ratio bar in row 3, one card per world in
 * row 4 and one item per keep reason in row 5. Used by the scan preview and by History.
 */
public final class ReportView {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");
    /** Keep reasons that aren't a protection source, so they don't show up in keptBySource. */
    private static final List<Verdict> OTHER_KEEPS =
            List.of(Verdict.KEEP_INHABITED, Verdict.KEEP_BLOCK_ENTITY, Verdict.KEEP_UNREADABLE);

    private final GuiText text;
    private final ZoneId zone;

    public ReportView(GuiText text, ZoneId zone) {
        this.text = text;
        this.zone = zone;
    }

    private Lore lore() {
        return new Lore(text);
    }

    /** Whether the report is about a trim that ran (rather than a scan preview). */
    public static boolean isTrim(JsonObject report) {
        return "trim".equals(str(report, "type"));
    }

    /**
     * The summary item: what a list of reports shows for one report, too.
     *
     * @param extra adds lines or click hints to the lore, or null
     */
    public ItemStack summary(JsonObject report, Consumer<Lore> extra) {
        boolean trim = isTrim(report);
        JsonObject totals = obj(report, "totals");
        long chunks = num(totals, "chunks");
        long delete = num(totals, "toDelete");
        Lore lore = lore().desc(trim ? "gui.report.summary-trim-desc" : "gui.report.summary-desc")
                .value("when", when(str(report, "startedAt")))
                .value("by", str(report, "startedBy"))
                .value("state", text.get("gui.report.state-" + state(str(report, "state"))))
                .value("worlds", worldNames(report))
                .value("threshold", thresholds(report))
                .value("chunks-scanned", chunks)
                .value(trim ? "chunks-deleted" : "chunks-to-delete", text.get("gui.report.red-number",
                        Placeholder.unparsed("value", Format.number(delete))))
                .value("chunks-kept", num(totals, "kept"))
                .value("unreadable", num(totals, "unreadable"))
                .value(trim ? "space-freed" : "space-to-free", Format.bytes(num(totals, "bytesFreed")))
                .value("took", Format.duration(Duration.ofMillis(num(report, "durationMillis"))));
        for (String warning : strings(report, "protectionWarnings")) {
            lore.warnText(warning);
        }
        long errors = 0;
        for (JsonObject world : worlds(report)) {
            errors += strings(world, "errors").size();
        }
        if (errors > 0) {
            lore.warn("gui.report.errors", Placeholder.unparsed("count", Format.number(errors)));
        }
        if (extra != null) {
            extra.accept(lore);
        }
        return Items.of(trim ? Material.WRITTEN_BOOK : Material.FILLED_MAP)
                .name(text.get(trim ? "gui.report.trim-name" : "gui.report.scan-name",
                        Placeholder.unparsed("id", str(report, "id"))))
                .lore(lore)
                .build();
    }

    /** Fills slots 9 to 44 of a 6-row menu. */
    public void draw(JsonObject report, BiConsumer<Integer, ItemStack> set) {
        boolean trim = isTrim(report);
        set.accept(13, summary(report, null));

        // Ratio bar: 7 panes, red for the share that is (or would be) deleted.
        JsonObject totals = obj(report, "totals");
        long chunks = num(totals, "chunks");
        long delete = num(totals, "toDelete");
        int red = redPanes(chunks, delete);
        String percent = chunks == 0 ? "0" : String.valueOf(Math.round(delete * 100.0 / chunks));
        String keptPercent = chunks == 0 ? "0" : String.valueOf(100 - Math.round(delete * 100.0 / chunks));
        ItemStack redPane = Items.of(Material.RED_STAINED_GLASS_PANE)
                .name(text.get(trim ? "gui.report.ratio-deleted" : "gui.report.ratio-delete",
                        Placeholder.unparsed("percent", percent),
                        Placeholder.unparsed("count", Format.number(delete))))
                .build();
        ItemStack limePane = Items.of(Material.LIME_STAINED_GLASS_PANE)
                .name(text.get("gui.report.ratio-keep", Placeholder.unparsed("percent", keptPercent),
                        Placeholder.unparsed("count", Format.number(num(totals, "kept")))))
                .build();
        for (int i = 0; i < 7; i++) {
            set.accept(19 + i, i < red ? redPane : limePane);
        }

        List<ItemStack> worldCards = new ArrayList<>();
        for (JsonObject world : worlds(report)) {
            worldCards.add(worldCard(world, trim));
        }
        centered(worldCards, 27, set, "gui.report.more-worlds");

        centered(reasons(report), 36, set, "gui.report.more-reasons");
    }

    /** How many of 7 panes are red; never all of one color unless that's really the whole share. */
    static int redPanes(long chunks, long delete) {
        if (chunks <= 0 || delete <= 0) {
            return 0;
        }
        if (delete >= chunks) {
            return 7;
        }
        int red = (int) Math.round(delete * 7.0 / chunks);
        return Math.max(1, Math.min(6, red));
    }

    private ItemStack worldCard(JsonObject world, boolean trim) {
        JsonObject settings = obj(world, "settings");
        Lore lore = lore().desc("gui.report.world-desc")
                .value("chunks-scanned", num(world, "chunks"))
                .value(trim ? "chunks-deleted" : "chunks-to-delete", text.get("gui.report.red-number",
                        Placeholder.unparsed("value", Format.number(num(world, "toDelete")))))
                .value("chunks-kept", num(world, "kept"))
                .value("unreadable", num(world, "unreadable"))
                .value("threshold", threshold(settings))
                .value("region-files", num(world, "regionFiles"))
                .value("size-on-disk", Format.bytes(num(world, "regionBytes")))
                .value(trim ? "space-freed" : "space-to-free", Format.bytes(num(world, "bytesFreed")));
        List<String> errors = strings(world, "errors");
        for (int i = 0; i < Math.min(2, errors.size()); i++) {
            lore.warnText(errors.get(i));
        }
        if (errors.size() > 2) {
            lore.warn("gui.report.more-errors", Placeholder.unparsed("count", String.valueOf(errors.size() - 2)));
        }
        return Items.of(Icons.world(str(world, "environment")))
                .name(text.get("gui.report.world-name", Placeholder.unparsed("world", str(world, "name"))))
                .lore(lore)
                .build();
    }

    /** One item per reason that kept chunks, most chunks first. */
    private List<ItemStack> reasons(JsonObject report) {
        Map<String, Long> bySource = new HashMap<>();
        Map<Verdict, Long> byVerdict = new HashMap<>();
        long kept = 0;
        for (JsonObject world : worlds(report)) {
            kept += num(world, "kept");
            JsonObject sources = obj(world, "keptBySource");
            for (String source : sources.keySet()) {
                bySource.merge(source, num(sources, source), Long::sum);
            }
            JsonObject counts = obj(world, "counts");
            for (Verdict verdict : OTHER_KEEPS) {
                long count = num(counts, verdict.name());
                if (count > 0) {
                    byVerdict.merge(verdict, count, Long::sum);
                }
            }
        }
        record Reason(Material icon, Component name, long count) {
        }
        List<Reason> reasons = new ArrayList<>();
        bySource.forEach((source, count) -> reasons.add(new Reason(Icons.keptBy(source),
                text.get("gui.report.reason-name", Placeholder.unparsed("reason", source)), count)));
        byVerdict.forEach((verdict, count) -> reasons.add(new Reason(Icons.verdict(verdict),
                text.get("gui.report.reason-name", Placeholder.unparsed("reason", text.raw("verdict." + verdict.name()))),
                count)));
        reasons.sort((a, b) -> Long.compare(b.count(), a.count()));
        List<ItemStack> items = new ArrayList<>();
        for (Reason reason : reasons) {
            String share = kept == 0 ? "0" : String.valueOf(Math.round(reason.count() * 100.0 / kept));
            items.add(Items.of(reason.icon()).name(reason.name())
                    .lore(lore().desc("gui.report.reason-desc")
                            .value("chunks-kept", reason.count())
                            .value("share-of-kept", share + "%"))
                    .build());
        }
        return items;
    }

    /** Puts up to 9 items in a row, centered; with more, the 9th says how many didn't fit. */
    private void centered(List<ItemStack> items, int rowStart, BiConsumer<Integer, ItemStack> set, String moreKey) {
        List<ItemStack> shown = items;
        if (items.size() > 9) {
            shown = new ArrayList<>(items.subList(0, 8));
            shown.add(Items.of(Material.PAPER)
                    .name(text.get(moreKey, Placeholder.unparsed("count", String.valueOf(items.size() - 8))))
                    .build());
        }
        int start = rowStart + (9 - shown.size()) / 2;
        for (int i = 0; i < shown.size(); i++) {
            set.accept(start + i, shown.get(i));
        }
    }

    // ---- JSON helpers ----

    private String worldNames(JsonObject report) {
        List<String> names = new ArrayList<>();
        for (JsonObject world : worlds(report)) {
            names.add(str(world, "name"));
        }
        return names.isEmpty() ? "-" : String.join(", ", names);
    }

    private String thresholds(JsonObject report) {
        List<String> distinct = new ArrayList<>();
        for (JsonObject world : worlds(report)) {
            String value = threshold(obj(world, "settings"));
            if (!distinct.contains(value)) {
                distinct.add(value);
            }
        }
        if (distinct.isEmpty()) {
            return "-";
        }
        return distinct.size() == 1 ? distinct.getFirst() : text.raw("gui.common.per-world");
    }

    private static String threshold(JsonObject settings) {
        long ticks = num(settings, "thresholdTicks");
        return settings.has("thresholdTicks") && ticks >= 0 ? TimeParser.formatHuman(ticks) : "?";
    }

    private String when(String iso) {
        try {
            return WHEN.format(Instant.parse(iso).atZone(zone));
        } catch (DateTimeParseException | NullPointerException e) {
            return "?";
        }
    }

    private static String state(String state) {
        return switch (state) {
            case "COMPLETED" -> "completed";
            case "CANCELLED" -> "cancelled";
            case "FAILED" -> "failed";
            default -> "unknown";
        };
    }

    static List<JsonObject> worlds(JsonObject report) {
        List<JsonObject> out = new ArrayList<>();
        if (report.has("worlds") && report.get("worlds").isJsonArray()) {
            for (JsonElement element : report.getAsJsonArray("worlds")) {
                if (element.isJsonObject()) {
                    out.add(element.getAsJsonObject());
                }
            }
        }
        return out;
    }

    static JsonObject obj(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonObject() ? json.getAsJsonObject(key) : new JsonObject();
    }

    static String str(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : "?";
    }

    static long num(JsonObject json, String key) {
        try {
            return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsLong() : 0L;
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    static List<String> strings(JsonObject json, String key) {
        List<String> out = new ArrayList<>();
        if (json.has(key) && json.get(key).isJsonArray()) {
            JsonArray array = json.getAsJsonArray(key);
            for (JsonElement element : array) {
                if (element.isJsonPrimitive()) {
                    out.add(element.getAsString());
                }
            }
        }
        return out;
    }
}
