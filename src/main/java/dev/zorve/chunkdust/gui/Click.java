package dev.zorve.chunkdust.gui;

import org.bukkit.event.inventory.ClickType;

/** A click on a menu button. */
public record Click(ClickType type) {

    public boolean left() {
        return type == ClickType.LEFT || type == ClickType.SHIFT_LEFT;
    }

    public boolean right() {
        return type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT;
    }

    public boolean shift() {
        return type.isShiftClick();
    }

    /** The Q key (drop), with or without Ctrl. */
    public boolean drop() {
        return type == ClickType.DROP || type == ClickType.CONTROL_DROP;
    }

    /**
     * The shared number clicks: left +step, right -step, shift-left +big, shift-right -big.
     *
     * @return the change, or 0 for any other click
     */
    public long delta(long step, long big) {
        return switch (type) {
            case LEFT -> step;
            case RIGHT -> -step;
            case SHIFT_LEFT -> big;
            case SHIFT_RIGHT -> -big;
            default -> 0;
        };
    }
}
