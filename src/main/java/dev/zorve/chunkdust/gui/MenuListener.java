package dev.zorve.chunkdust.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/**
 * Keeps menu items where they are. While a menu is open every click is cancelled, also clicks in the
 * player's own inventory: that covers shift-clicks into the menu, number keys, the offhand swap key and
 * double-click collecting. Drags are cancelled too.
 */
final class MenuListener implements Listener {

    private final Gui gui;

    MenuListener(Gui gui) {
        this.gui = gui;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize() || !menu.hasAction(slot)
                || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Click click = new Click(event.getClick());
        gui.click(player);
        // Opening or closing inventories inside the click event isn't safe, so the button runs next tick.
        gui.tasks().forPlayer(player, () -> {
            if (menu.isOpen()) {
                menu.run(slot, click);
            }
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof Menu menu) {
            menu.closed();
        }
    }
}
