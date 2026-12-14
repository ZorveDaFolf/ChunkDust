package dev.zorve.chunkdust.gui;

import com.google.gson.JsonObject;
import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.scan.ScanResult;
import java.io.IOException;
import java.util.Optional;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** {@code ChunkDust > History > <id>}: one saved report, drawn like the scan preview. */
public final class ReportMenu extends Menu {

    private final String reportId;
    private final Runnable back;
    private JsonObject report;
    private boolean loaded;

    /** @param back reopens the menu this came from */
    public ReportMenu(Gui gui, Player player, String reportId, Runnable back) {
        super(gui, player);
        this.reportId = reportId;
        this.back = back;
    }

    @Override
    protected int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.title(gui.text().get("gui.title.history"), Component.text(reportId));
    }

    @Override
    protected void draw() {
        accent(Material.PURPLE_STAINED_GLASS_PANE);
        bottom(back);
        if (!loaded) {
            loaded = true;
            try {
                Optional<JsonObject> json = gui.plugin().reportStore().load(reportId);
                report = json.orElse(null);
            } catch (IOException | RuntimeException e) {
                gui.plugin().getLogger().log(Level.WARNING, "Couldn't read report " + reportId, e);
                report = null;
            }
        }
        if (report == null) {
            set(22, Items.of(Material.BARRIER).name(text("gui.report.missing", Placeholder.unparsed("id", reportId)))
                    .build());
            return;
        }
        new ReportView(gui.text(), gui.plugin().pluginConfig().timezone()).draw(report, this::set);
        if (!ReportView.isTrim(report)) {
            exportButton(this, gui, reportId, bottomRow() + 1);
        }
    }

    /**
     * The export button: left-click JSON, right-click CSV. Per-chunk details only exist for the latest scan
     * since the last restart, so for older reports it says so and does nothing.
     */
    static void exportButton(Menu menu, Gui gui, String reportId, int slot) {
        ScanResult last = gui.plugin().scanService().lastResult();
        boolean available = last != null && last.id().equals(reportId);
        Lore lore = menu.lore().desc("gui.report.export-desc");
        if (available) {
            lore.hint("export-json").hint("export-csv");
        } else {
            lore.warn("gui.report.export-unavailable");
        }
        menu.guarded(slot, DustCommand.PERM_REPORT_EXPORT,
                Items.of(Material.WRITABLE_BOOK).name(menu.text("gui.report.export")).lore(lore).build(), click -> {
                    if (!available) {
                        gui.deny(menu.player());
                        return;
                    }
                    String format = click.right() ? "csv" : "json";
                    gui.commands().scans().export(menu.player(), reportId, format);
                });
    }
}
