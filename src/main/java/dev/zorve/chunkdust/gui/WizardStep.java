package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.util.TimeParser;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * One step of the wizard. The top row is a step bar: lime glass for done steps, yellow for the current one,
 * gray for steps still to come. Hovering a done step shows what was picked there and clicking it goes back.
 */
abstract class WizardStep extends Menu {

    protected final Wizard wizard;
    private final int step;

    WizardStep(Wizard wizard, int step) {
        super(wizard.gui, wizard.player);
        this.wizard = wizard;
        this.step = step;
    }

    @Override
    protected final int rows() {
        return 6;
    }

    @Override
    protected Component title() {
        return gui.title(gui.plugin().messages().get("gui.wizard.title",
                Placeholder.component("mode", gui.plugin().messages().get(modeTitleKey())),
                Placeholder.unparsed("step", String.valueOf(step)),
                Placeholder.unparsed("steps", String.valueOf(wizard.steps()))));
    }

    private String modeTitleKey() {
        return wizard.mode == Wizard.Mode.TRIM ? "gui.title.trim" : "gui.title.scan";
    }

    @Override
    protected final void draw() {
        accent(wizard.mode == Wizard.Mode.TRIM ? Material.ORANGE_STAINED_GLASS_PANE : Material.CYAN_STAINED_GLASS_PANE);
        drawStepBar();
        drawStep();
    }

    protected abstract void drawStep();

    /** Steps at slots 1, 3, 5, 7 (trim) or 2, 4, 6 (scan), with connecting glass in between. */
    private void drawStepBar() {
        int steps = wizard.steps();
        int first = steps == 4 ? 1 : 2;
        for (int i = 1; i <= steps; i++) {
            int slot = first + (i - 1) * 2;
            int target = i;
            if (i < step) {
                button(slot, Items.of(Material.LIME_STAINED_GLASS_PANE)
                        .name(text("gui.wizard.step-done", stepName(i)))
                        .lore(picked(i).hint("go-back")).build(), () -> wizard.open(target));
            } else if (i == step) {
                set(slot, Items.of(Material.YELLOW_STAINED_GLASS_PANE)
                        .name(text("gui.wizard.step-current", stepName(i))).build());
            } else {
                set(slot, Items.of(Material.GRAY_STAINED_GLASS_PANE)
                        .name(text("gui.wizard.step-later", stepName(i))).build());
            }
            if (i < steps) {
                set(slot + 1, Items.pane(i < step ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE));
            }
        }
    }

    private net.kyori.adventure.text.minimessage.tag.resolver.TagResolver stepName(int i) {
        return net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(
                Placeholder.unparsed("number", String.valueOf(i)),
                Placeholder.component("name", text("gui.wizard.step-" + i)));
    }

    /** What was picked in a done step, for the step bar. */
    private Lore picked(int i) {
        Lore lore = lore();
        if (i == 1) {
            List<String> names = wizard.pickedWorlds().stream().map(World::getName).toList();
            lore.value("worlds", names.isEmpty() ? "-" : String.join(", ", names));
        } else if (i == 2) {
            lore.value("threshold", thresholdText());
        } else if (i == 3 && wizard.result != null) {
            lore.value("chunks-to-delete", text("gui.report.red-number",
                    Placeholder.unparsed("value", dev.zorve.chunkdust.util.Format.number(wizard.result.toDelete()))));
        }
        return lore;
    }

    /** The threshold in words: a time, or "each world's own". */
    protected final Component thresholdText() {
        if (wizard.threshold != null) {
            return Component.text(TimeParser.formatHuman(wizard.threshold));
        }
        Long common = wizard.commonThreshold();
        return common != null
                ? text("gui.wizard.threshold-own-same", Placeholder.unparsed("time", TimeParser.formatHuman(common)))
                : text("gui.wizard.threshold-own");
    }

    /** The Next button in bottom-row slot 6: lime glass when it can be used, gray with the reason when not. */
    protected final void next(String blockedKey, Runnable action) {
        int slot = bottomRow() + 5;
        if (blockedKey == null) {
            button(slot, Items.of(Material.LIME_STAINED_GLASS_PANE).name(text("gui.wizard.next"))
                    .lore(lore().hint("next")).build(), action);
        } else {
            button(slot, Items.of(Material.GRAY_STAINED_GLASS_PANE).name(text("gui.wizard.next"))
                    .lore(lore().warn(blockedKey)).build(), () -> gui.deny(player));
        }
    }
}
