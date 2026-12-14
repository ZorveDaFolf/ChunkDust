package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.protection.ProtectionSnapshot;
import dev.zorve.chunkdust.scan.ScanResult;
import dev.zorve.chunkdust.scan.WorldScanResult;
import dev.zorve.chunkdust.trim.TrimService;
import dev.zorve.chunkdust.util.Format;
import java.util.stream.Collectors;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;

/**
 * Wizard step 4 (Trim only): a TNT item that queues the trim. It only reacts to shift-click; a normal click
 * plays the "no" sound and flashes "Shift-click to confirm" in its name.
 */
final class ConfirmStep extends WizardStep {

    private static final long FLASH_MILLIS = 2000L;

    private long flashUntil;
    private boolean confirming;

    ConfirmStep(Wizard wizard) {
        super(wizard, 4);
    }

    @Override
    protected boolean live() {
        return true; // turns the flashed name back
    }

    @Override
    protected void drawStep() {
        bottom(() -> wizard.open(3));
        ScanResult result = wizard.hasResult() ? wizard.result : null;
        if (result == null) {
            // The picks changed since the scan: go through the preview again.
            set(22, Items.of(Material.BARRIER).name(text("gui.wizard.rescan"))
                    .lore(lore().desc("gui.wizard.rescan-desc")).build());
            return;
        }
        set(20, Items.of(Material.BOOK).name(text("gui.wizard.what-next"))
                .lore(lore().desc("gui.wizard.what-next-desc")).build());
        button(24, Items.of(Material.RED_CANDLE).name(text("gui.wizard.cancel"))
                .lore(lore().desc("gui.wizard.cancel-desc")).build(), wizard.home);

        String chunks = Format.number(result.toDelete());
        Lore lore = lore().desc("gui.wizard.confirm-desc")
                .value("worlds", result.worlds().stream().filter(w -> w.toDelete() > 0)
                        .map(WorldScanResult::worldName).collect(Collectors.joining(", ")))
                .value("threshold", thresholdText())
                .value("chunks-to-delete", text("gui.report.red-number", Placeholder.unparsed("value", chunks)))
                .value("chunks-kept", result.kept())
                .value("space-to-free", Format.bytes(result.bytesFreed()));
        if (result.hasErrors()) {
            lore.warn("gui.wizard.confirm-errors");
        }
        if (wizard.problem != null) {
            lore.warn(Wizard.problemKey(wizard.problem));
        }
        lore.warn("gui.wizard.backup");
        lore.hint("shift-confirm");
        boolean flashing = System.currentTimeMillis() < flashUntil;
        Items tnt = Items.of(Material.TNT)
                .name(text(flashing ? "gui.wizard.confirm-flash" : "gui.wizard.confirm", Placeholder.unparsed("chunks", chunks)))
                .lore(lore);
        guarded(22, DustCommand.PERM_RUN, tnt.build(), click -> {
            if (!click.shift()) {
                flashUntil = System.currentTimeMillis() + FLASH_MILLIS;
                gui.deny(player);
                redraw();
                return;
            }
            confirm(result);
        });
    }

    private void confirm(ScanResult result) {
        if (confirming) {
            return;
        }
        confirming = true;
        TrimService trims = gui.plugin().trimService();
        ProtectionSnapshot snapshot = gui.plugin().scanService().snapshotOf(result.id());
        TrimService.Problem problem = trims.offerProblem(result, snapshot);
        if (problem != null) {
            wizard.problem = problem;
            confirming = false;
            gui.deny(player);
            redraw();
            return;
        }
        // The same path as /dust run + /dust confirm, with the code handed over right away.
        TrimService.Offer offer = trims.offer(player, result, snapshot);
        TrimService.Confirmed confirmed = trims.confirm(player, offer.code());
        switch (confirmed.state()) {
            case QUEUED -> {
                gui.commands().trims().onQueued(player, confirmed.job());
                new QueuedMenu(gui, player, confirmed.job(), wizard.home).open();
            }
            case FAILED -> {
                confirming = false;
                gui.plugin().messages().send(player, "trim.queue-failed",
                        Placeholder.unparsed("error", String.valueOf(confirmed.error())));
                gui.deny(player);
                redraw();
            }
            default -> {
                confirming = false;
                wizard.recheckProblem();
                gui.deny(player);
                redraw();
            }
        }
    }
}
