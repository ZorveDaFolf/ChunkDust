package dev.zorve.chunkdust.gui;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Small builder for menu items. */
public final class Items {

    private final Material material;
    private Component name = Component.text(" ");
    private final List<Component> lore = new ArrayList<>();
    private int amount = 1;
    private boolean glint;

    private Items(Material material) {
        this.material = material;
    }

    public static Items of(Material material) {
        return new Items(material);
    }

    /** Light gray glass with no name: fills empty slots. */
    public static ItemStack filler() {
        return of(Material.LIGHT_GRAY_STAINED_GLASS_PANE).build();
    }

    /** Glass with no name, in a color. */
    public static ItemStack pane(Material glass) {
        return of(glass).build();
    }

    public Items name(Component name) {
        this.name = GuiText.plain(name);
        return this;
    }

    public Items lore(List<Component> lines) {
        for (Component line : lines) {
            lore.add(GuiText.plain(line));
        }
        return this;
    }

    public Items lore(Lore lines) {
        return lore(lines.build());
    }

    /** Stack size, kept between 1 and 64. */
    public Items amount(long amount) {
        this.amount = (int) Math.max(1, Math.min(64, amount));
        return this;
    }

    public Items glint(boolean glint) {
        this.glint = glint;
        return this;
    }

    public ItemStack build() {
        ItemStack item = new ItemStack(material, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
            if (glint) {
                meta.setEnchantmentGlintOverride(true);
            }
            // Hide vanilla tooltip extras (attributes, banner patterns, potion effects and so on).
            meta.addItemFlags(ItemFlag.values());
            item.setItemMeta(meta);
        }
        return item;
    }
}
