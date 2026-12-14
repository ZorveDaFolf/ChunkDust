package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.trim.TrimJob;
import dev.zorve.chunkdust.util.Format;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Shown after a trim was queued from the menu: the job, and Restart now / Restart later. */
final class QueuedMenu extends Menu {

    private final TrimJob job;
    private final Runnable home;

    QueuedMenu(Gui gui, Player player, TrimJob job, Runnable home) {
        super(gui, player);
        this.job = job;
        this.home = home;
    }

    @Override
    protected int rows() {
        return 3;
    }

    @Override
    protected Component title() {
        return gui.crumbs("trim", "queued");
    }

    @Override
    protected void draw() {
        accent(Material.ORANGE_STAINED_GLASS_PANE);
        set(13, Items.of(Material.WRITTEN_BOOK).name(text("gui.queued.job", Placeholder.unparsed("id", job.id())))
                .lore(lore().desc("gui.queued.job-desc")
                        .value("worlds", job.worlds().stream().map(TrimJob.WorldEntry::name)
                                .collect(Collectors.joining(", ")))
                        .value("chunks-to-delete", text("gui.report.red-number",
                                Placeholder.unparsed("value", Format.number(job.expectedChunks()))))
                        .warn("gui.wizard.backup"))
                .build());
        if (gui.plugin().trimService().restartsAfterQueue()) {
            set(11, Items.of(Material.CLOCK).name(text("gui.queued.restarting"))
                    .lore(lore().desc("gui.queued.restarting-desc")).build());
        } else {
            guarded(11, DustCommand.PERM_RESTART, Items.of(Material.LIME_CONCRETE).name(text("gui.queued.restart-now"))
                    .lore(lore().desc("gui.queued.restart-now-desc").hint("restart")).build(), () -> {
                        player.closeInventory();
                        gui.commands().trims().restartNow();
                    });
            button(15, Items.of(Material.CLOCK).name(text("gui.queued.restart-later"))
                    .lore(lore().desc("gui.queued.restart-later-desc")).build(), () -> player.closeInventory());
        }
        bottom(home);
    }
}
