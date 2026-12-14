package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.command.DustCommand;
import dev.zorve.chunkdust.util.Format;
import dev.zorve.chunkdust.util.TimeParser;
import java.util.Locale;
import java.util.function.LongFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Shared buttons for menus that change config.yml. On/off settings use lime and gray dye; number settings
 * use the shared clicks (left +, right -, shift for big steps) and Q to type a value. Every change needs
 * {@code chunkdust.settings}, is written to config.yml and applies right away.
 */
abstract class SettingsBase extends Menu {

    /** How a number setting is shown and stepped. */
    record NumberSpec(long step, long big, long min, long max, LongFunction<String> format) {
    }

    static final NumberSpec BLOCKS = new NumberSpec(16, 160, 0, 30_000_000, value -> Format.number(value) + " blocks");

    static NumberSpec plain(long min, long max) {
        return new NumberSpec(1, 10, min, max, Format::number);
    }

    static final NumberSpec TICKS = new NumberSpec(10L * TimeParser.TICKS_PER_SECOND, TimeParser.TICKS_PER_MINUTE, 0,
            Long.MAX_VALUE / 2, TimeParser::formatHuman);

    SettingsBase(Gui gui, Player player) {
        super(gui, player);
    }

    /**
     * An on/off setting.
     *
     * @param key        names the messages: {@code gui.setting.<key>} and {@code gui.setting.<key>-desc}
     * @param isDefault  true if the value comes from somewhere else (shows "(default)"); null if the setting
     *                   can't be reset
     */
    protected final void toggleSetting(int slot, String key, String path, boolean value, Boolean isDefault) {
        Lore lore = lore().desc("gui.setting." + key + "-desc");
        if (Boolean.TRUE.equals(isDefault)) {
            lore.line("gui.common.from-default");
        }
        lore.hint("toggle");
        if (Boolean.FALSE.equals(isDefault)) {
            lore.hint("reset");
        }
        guarded(slot, DustCommand.PERM_SETTINGS, toggle("gui.setting." + key, value).lore(lore).build(), click -> {
            if (click.type() == org.bukkit.event.inventory.ClickType.SHIFT_RIGHT) {
                if (Boolean.FALSE.equals(isDefault)) {
                    save(path, null);
                }
                return;
            }
            if (click.left() || click.right()) {
                save(path, !value);
            }
        });
    }

    /**
     * A number setting.
     *
     * @param isDefault see {@link #toggleSetting}; with a non-null value, typing "default" resets it
     * @param writer    turns the new number into what's written to the file (a number, or "5m" for times)
     */
    protected final void numberSetting(int slot, Material material, String key, String path, long value,
                                       NumberSpec spec, Boolean isDefault, LongFunction<Object> writer) {
        String shown = spec.format().apply(value);
        Lore lore = lore().desc("gui.setting." + key + "-desc");
        if (Boolean.TRUE.equals(isDefault)) {
            lore.line("gui.common.from-default");
        }
        lore.hint("number-left", Placeholder.unparsed("step", spec.format().apply(spec.step())))
                .hint("number-right", Placeholder.unparsed("step", spec.format().apply(spec.step())))
                .hint("number-shift", Placeholder.unparsed("step", spec.format().apply(spec.big())))
                .hint(isDefault != null ? "type-q-default" : "type-q");
        Items item = Items.of(material).name(text("gui.setting." + key, Placeholder.unparsed("value", shown)));
        guarded(slot, DustCommand.PERM_SETTINGS, item.lore(lore).build(), click -> {
            if (click.drop()) {
                askNumber(key, path, spec, isDefault != null, writer);
                return;
            }
            long delta = click.delta(spec.step(), spec.big());
            if (delta == 0) {
                return;
            }
            long next = Math.max(spec.min(), Math.min(spec.max(), value + delta));
            if (next != value) {
                save(path, writer.apply(next));
            } else {
                gui.deny(player);
            }
        });
    }

    /** Asks for a number in chat. Times accept 30s/5m/1h/6000t, the rest plain numbers. */
    private void askNumber(String key, String path, NumberSpec spec, boolean resettable, LongFunction<Object> writer) {
        gui.prompt().ask(player, "gui.setting." + key + "-question", answer -> {
            String text = answer.trim().toLowerCase(Locale.ROOT);
            if (resettable && text.equals("default")) {
                save(path, null);
                reopen();
                return;
            }
            try {
                long parsed = spec == TICKS ? TimeParser.parseTicks(text)
                        : Long.parseLong(text.replace(",", "").replace("blocks", "").trim());
                if (parsed < spec.min() || parsed > spec.max()) {
                    throw new NumberFormatException();
                }
                save(path, writer.apply(parsed));
            } catch (IllegalArgumentException e) {
                player.sendMessage(gui.text().get("gui.setting.bad-number",
                        Placeholder.unparsed("min", spec.format().apply(spec.min())),
                        Placeholder.unparsed("max", spec.max() >= Long.MAX_VALUE / 2 ? "-" : spec.format().apply(spec.max()))));
                gui.deny(player);
            }
            reopen();
        }, this::reopen);
    }

    /** Writes one value (null removes it) and draws the menu again. */
    protected final void save(String path, Object value) {
        String error = gui.config().set(path, value);
        if (error != null) {
            gui.plugin().messages().send(player, "gui.common.save-failed", Placeholder.unparsed("error", error));
            gui.deny(player);
        }
        if (isOpen()) {
            redraw();
        }
    }

    /** Opens this menu again after a chat question. */
    protected abstract void reopen();

    /** "spawn" or "x, z" for a center value. */
    protected static Component centerText(String text) {
        return Component.text(text);
    }
}
