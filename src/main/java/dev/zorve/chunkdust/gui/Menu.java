package dev.zorve.chunkdust.gui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * A chest menu for one player. Subclasses put items in {@link #draw()}; every slot they leave empty gets
 * filler glass. Every way of moving items is blocked by {@link MenuListener}. Buttons run one tick after
 * the click, on the player's own thread, because inventories must not be opened or closed inside the
 * click event.
 */
public abstract class Menu implements InventoryHolder {

    protected final Gui gui;
    protected final Player player;
    private final Map<Integer, Consumer<Click>> actions = new HashMap<>();
    private Inventory inventory;
    /** Current page of a paged list, see {@link #paged}. */
    protected int page;

    protected Menu(Gui gui, Player player) {
        this.gui = gui;
        this.player = player;
    }

    /** Rows of the chest, 1 to 6. */
    protected abstract int rows();

    protected abstract Component title();

    /** Puts the items in. Called when the menu opens and on every {@link #redraw()}. */
    protected abstract void draw();

    /** Live menus are drawn again once per second while they're open. */
    protected boolean live() {
        return false;
    }

    /** Called when the player closes the menu or another menu replaces it. */
    protected void closed() {
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /** Opens the menu. Call on the player's own thread. */
    public final void open() {
        inventory = Bukkit.createInventory(this, rows() * 9, title());
        redraw();
        player.openInventory(inventory);
        if (live()) {
            gui.refreshWhileOpen(this);
        }
    }

    /** Draws everything again. Call on the player's own thread. */
    public final void redraw() {
        if (inventory == null) {
            return;
        }
        actions.clear();
        inventory.clear();
        draw();
        ItemStack filler = Items.filler();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (inventory.getItem(slot) == null) {
                inventory.setItem(slot, filler);
            }
        }
    }

    /** Whether this menu is what the player is looking at right now. */
    public final boolean isOpen() {
        return inventory != null && player.isOnline()
                && player.getOpenInventory().getTopInventory().getHolder(false) == this;
    }

    public final Player player() {
        return player;
    }

    /** Whether a slot has a button. */
    final boolean hasAction(int slot) {
        return actions.containsKey(slot);
    }

    final void run(int slot, Click click) {
        Consumer<Click> action = actions.get(slot);
        if (action != null) {
            action.accept(click);
        }
    }

    // ---- helpers for subclasses ----

    protected final int size() {
        return rows() * 9;
    }

    /** First slot of the bottom row. */
    protected final int bottomRow() {
        return size() - 9;
    }

    protected final GuiText text() {
        return gui.text();
    }

    protected final Component text(String key, TagResolver... tags) {
        return gui.text().get(key, tags);
    }

    protected final Lore lore() {
        return new Lore(gui.text());
    }

    protected final void set(int slot, ItemStack item) {
        inventory.setItem(slot, item);
    }

    protected final void button(int slot, ItemStack item, Consumer<Click> action) {
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    protected final void button(int slot, ItemStack item, Runnable action) {
        button(slot, item, click -> action.run());
    }

    /**
     * A button that needs a permission. Without it the button turns into gray glass with the same name and
     * a line saying which permission is missing, and clicking it plays the "no" sound.
     */
    protected final void guarded(int slot, String permission, ItemStack item, Consumer<Click> action) {
        if (player.hasPermission(permission)) {
            button(slot, item, action);
        } else {
            button(slot, locked(item, permission), click -> gui.deny(player));
        }
    }

    protected final void guarded(int slot, String permission, ItemStack item, Runnable action) {
        guarded(slot, permission, item, click -> action.run());
    }

    /** Gray glass named like the item, saying which permission is missing. */
    protected final ItemStack locked(ItemStack item, String permission) {
        ItemMeta meta = item.getItemMeta();
        Component name = meta != null && meta.hasDisplayName() ? meta.displayName() : Component.text(" ");
        return Items.of(Material.GRAY_STAINED_GLASS_PANE)
                .name(name)
                .lore(lore().warn("gui.common.need-permission", Placeholder.unparsed("permission", permission)))
                .build();
    }

    /** The top row in one glass color. */
    protected final void accent(Material glass) {
        ItemStack pane = Items.pane(glass);
        for (int slot = 0; slot < 9; slot++) {
            set(slot, pane);
        }
    }

    /**
     * The bottom row every menu has: Back in the first slot (if {@code back} isn't null) and Close in the
     * middle.
     */
    protected final void bottom(Runnable back) {
        if (back != null) {
            button(bottomRow(), Items.of(Material.OAK_DOOR).name(text("gui.common.back")).build(), back);
        }
        button(bottomRow() + 4, Items.of(Material.BARRIER).name(text("gui.common.close")).build(),
                () -> player.closeInventory());
    }

    /**
     * The entries of the current page. Draws the paging arrows in bottom-row slots 7 and 9 when there's
     * more than one page; an arrow that can't be used shows as gray dye.
     */
    protected final <T> List<T> paged(List<T> all, int perPage) {
        int pages = Math.max(1, (all.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        if (pages > 1) {
            TagResolver[] tags = {
                    Placeholder.unparsed("page", String.valueOf(page + 1)),
                    Placeholder.unparsed("pages", String.valueOf(pages))
            };
            int prev = bottomRow() + 6;
            int next = bottomRow() + 8;
            if (page > 0) {
                button(prev, Items.of(Material.ARROW).name(text("gui.common.previous", tags)).build(), () -> {
                    page--;
                    redraw();
                });
            } else {
                set(prev, Items.of(Material.GRAY_DYE).name(text("gui.common.previous", tags)).build());
            }
            if (page < pages - 1) {
                button(next, Items.of(Material.ARROW).name(text("gui.common.next", tags)).build(), () -> {
                    page++;
                    redraw();
                });
            } else {
                set(next, Items.of(Material.GRAY_DYE).name(text("gui.common.next", tags)).build());
            }
        }
        int from = page * perPage;
        return all.subList(Math.min(from, all.size()), Math.min(from + perPage, all.size()));
    }

    /** An on/off item: lime dye when on, gray dye when off, the state in the name. */
    protected final Items toggle(String nameKey, boolean on) {
        return Items.of(on ? Material.LIME_DYE : Material.GRAY_DYE)
                .name(text(nameKey, Placeholder.component("state", text(on ? "gui.common.state-on" : "gui.common.state-off"))));
    }

    /** Opens another menu (call from a button). */
    protected final void open(Menu menu) {
        menu.open();
    }
}
