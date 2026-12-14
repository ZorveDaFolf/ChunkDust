package dev.zorve.chunkdust.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * A yes/no screen for actions that can't be undone from the menu (deleting a zone, cancelling the queued
 * trim). The item in the middle says what's about to happen.
 */
public final class ConfirmMenu extends Menu {

    private final Component title;
    private final ItemStack subject;
    private final Runnable yes;
    private final Runnable no;

    /**
     * @param title   full title, usually from {@link Gui#title}
     * @param subject what's being confirmed, shown in the middle
     * @param yes     runs on "Yes"
     * @param no      runs on "No" and Back (usually reopens the menu this came from)
     */
    public ConfirmMenu(Gui gui, Player player, Component title, ItemStack subject, Runnable yes, Runnable no) {
        super(gui, player);
        this.title = title;
        this.subject = subject;
        this.yes = yes;
        this.no = no;
    }

    @Override
    protected int rows() {
        return 3;
    }

    @Override
    protected Component title() {
        return title;
    }

    @Override
    protected void draw() {
        accent(Material.RED_STAINED_GLASS_PANE);
        set(13, subject);
        button(11, Items.of(Material.LIME_CONCRETE).name(text("gui.confirm.accept"))
                .lore(lore().desc("gui.confirm.accept-desc")).build(), yes);
        button(15, Items.of(Material.RED_CONCRETE).name(text("gui.confirm.decline"))
                .lore(lore().desc("gui.confirm.decline-desc")).build(), no);
        bottom(no);
    }
}
