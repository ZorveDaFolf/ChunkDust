package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.protection.ProtectionException;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.ScanService;
import dev.zorve.chunkdust.util.Format;
import java.time.Duration;
import java.time.Instant;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;

/**
 * Wizard step 3: the scan. While it runs, row 3 is a progress bar and the item above it shows region files
 * done and an ETA (the player also gets a boss bar, so the menu can be closed). When it's done, the report
 * is drawn like in History, with Export, Change threshold and Next (or "Turn this into a trim").
 */
final class PreviewStep extends WizardStep {

    PreviewStep(Wizard wizard) {
        super(wizard, 3);
    }

    @Override
    protected boolean live() {
        return true;
    }

    @Override
    protected void drawStep() {
        // A failed scan isn't retried on its own (needsScan is false until Retry or a new pick), a scan
        // blocked by someone else's scan only on Retry.
        if (wizard.needsScan() && !wizard.busy) {
            wizard.startScan();
        }
        bottom(() -> wizard.open(2));
        if (wizard.busy) {
            drawBusy();
        } else if (wizard.scanning) {
            drawProgress();
        } else if (wizard.failure != null) {
            drawFailure();
        } else if (wizard.hasResult()) {
            drawResult();
        }
    }

    private void drawBusy() {
        set(22, Items.of(Material.CLOCK).name(text("gui.wizard.busy"))
                .lore(lore().desc("gui.wizard.busy-desc")).build());
        retryButton();
    }

    private void retryButton() {
        button(31, Items.of(Material.RECOVERY_COMPASS).name(text("gui.wizard.retry"))
                .lore(lore().hint("retry")).build(), () -> {
                    wizard.busy = false;
                    wizard.failure = null;
                    wizard.scanKey = null;
                    redraw();
                });
    }

    private void drawProgress() {
        ScanService.Progress progress = gui.plugin().scanService().progress();
        boolean ours = progress != null && progress.scanId() != null && progress.scanId().equals(wizard.scanId);
        int done = ours ? progress.done() : 0;
        int total = ours ? progress.total() : 0;
        int filled = total == 0 ? 0 : (int) ((long) done * 7 / total);
        for (int i = 0; i < 7; i++) {
            set(19 + i, Items.pane(i < filled ? Material.CYAN_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE));
        }
        Lore lore = lore().desc("gui.wizard.scanning-desc");
        if (total == 0) {
            lore.line("gui.wizard.reading-protections");
        } else {
            lore.value("region-files", text("gui.wizard.files-done",
                    Placeholder.unparsed("done", Format.number(done)), Placeholder.unparsed("total", Format.number(total))));
            lore.value("eta", eta(progress, done, total));
        }
        set(13, Items.of(Material.CLOCK).name(text("gui.wizard.scanning",
                Placeholder.unparsed("percent", total == 0 ? "0" : String.valueOf(done * 100L / total)))).lore(lore).build());
        guarded(31, DustCommand.PERM_SCAN_STOP, Items.of(Material.RED_CANDLE).name(text("gui.wizard.stop"))
                .lore(lore().desc("gui.wizard.stop-desc")).build(), () -> {
                    gui.plugin().scanService().cancel();
                    redraw();
                });
    }

    private String eta(ScanService.Progress progress, int done, int total) {
        if (done == 0) {
            return "?";
        }
        long elapsed = Duration.between(progress.startedAt(), Instant.now()).toMillis();
        long left = elapsed * (total - done) / done;
        return Format.duration(Duration.ofMillis(left));
    }

    private void drawFailure() {
        Lore lore = lore().desc("gui.wizard.failed-desc");
        if (wizard.failure instanceof ProtectionException protection) {
            for (String problem : protection.problems()) {
                lore.warnText(problem);
            }
            lore.line("gui.wizard.protection-hint");
        } else if (wizard.failure.getMessage() != null) {
            lore.warnText(wizard.failure.getMessage());
        }
        set(22, Items.of(Material.BARRIER).name(text("gui.wizard.failed")).lore(lore).build());
        retryButton();
    }

    private void drawResult() {
        ScanResult result = wizard.result;
        new ReportView(gui.text(), gui.plugin().pluginConfig().timezone()).draw(wizard.resultJson, this::set);
        ReportMenu.exportButton(this, gui, result.id(), bottomRow() + 1);
        button(bottomRow() + 2, Items.of(Material.CANDLE).name(text("gui.wizard.change-threshold"))
                .lore(lore().desc("gui.wizard.change-threshold-desc")).build(), () -> wizard.open(2));

        String blocked = wizard.problem == null ? null : Wizard.problemKey(wizard.problem);
        if (wizard.mode == Wizard.Mode.TRIM) {
            next(blocked, () -> {
                wizard.recheckProblem();
                if (wizard.problem != null) {
                    gui.deny(player);
                    redraw();
                } else {
                    wizard.open(4);
                }
            });
            return;
        }
        Lore lore = lore().desc("gui.wizard.to-trim-desc");
        if (blocked != null) {
            lore.warn(blocked);
        } else {
            lore.hint("next");
        }
        guarded(bottomRow() + 5, DustCommand.PERM_RUN, Items.of(Material.BRUSH).name(text("gui.wizard.to-trim"))
                .lore(lore).build(), () -> {
                    wizard.recheckProblem();
                    if (wizard.problem != null) {
                        gui.deny(player);
                        redraw();
                        return;
                    }
                    wizard.mode = Wizard.Mode.TRIM;
                    wizard.open(4);
                });
    }
}
