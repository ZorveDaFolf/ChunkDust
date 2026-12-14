package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.config.PluginConfig;
import dev.zorve.chunkdust.util.TimeParser;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * Wizard step 2: the threshold. Row 3 is a dial (a candle whose stack size shows the minutes) with a
 * custom value on the left and "each world's own" on the right; row 4 has presets.
 */
final class ThresholdStep extends WizardStep {

    private record Preset(long ticks, Material dye) {
    }

    private static final Preset[] PRESETS = {
            new Preset(600L, Material.LIME_DYE),
            new Preset(1200L, Material.GREEN_DYE),
            new Preset(3600L, Material.YELLOW_DYE),
            new Preset(6000L, Material.ORANGE_DYE),
            new Preset(12000L, Material.RED_DYE),
            new Preset(36000L, Material.BLACK_DYE)
    };
    private static final int[] PRESET_SLOTS = {28, 29, 30, 32, 33, 34};
    /** From this threshold on, a preset is called aggressive. */
    private static final long AGGRESSIVE = 6000L;

    ThresholdStep(Wizard wizard) {
        super(wizard, 2);
    }

    @Override
    protected void drawStep() {
        drawWorldThresholds();
        drawDial();
        button(20, Items.of(Material.NAME_TAG).name(text("gui.wizard.custom"))
                .lore(lore().desc("gui.wizard.custom-desc").hint("type")).build(), this::askCustom);
        boolean own = wizard.threshold == null;
        button(24, Items.of(Material.WRITABLE_BOOK).name(text("gui.wizard.own"))
                .glint(own)
                .lore(lore().desc("gui.wizard.own-desc").hint("use")).build(), () -> {
                    wizard.threshold = null;
                    redraw();
                });
        for (int i = 0; i < PRESETS.length; i++) {
            Preset preset = PRESETS[i];
            String time = TimeParser.formatHuman(preset.ticks());
            Lore lore = lore().desc("gui.wizard.preset-desc", Placeholder.unparsed("time", time));
            if (preset.ticks() >= AGGRESSIVE) {
                lore.warn("gui.wizard.aggressive");
            }
            lore.hint("use");
            boolean chosen = wizard.threshold != null && wizard.threshold == preset.ticks();
            button(PRESET_SLOTS[i], Items.of(preset.dye()).name(text("gui.wizard.preset", Placeholder.unparsed("time", time)))
                    .glint(chosen).lore(lore).build(), () -> {
                        wizard.threshold = preset.ticks();
                        redraw();
                    });
        }
        bottom(() -> wizard.open(1));
        next(wizard.pickedWorlds().isEmpty() ? "gui.wizard.pick-a-world" : null, () -> wizard.open(3));
    }

    /** The book in row 2: each picked world's own threshold from the config. */
    private void drawWorldThresholds() {
        PluginConfig config = gui.plugin().pluginConfig();
        Lore lore = lore().desc("gui.wizard.world-thresholds-desc");
        for (World world : wizard.pickedWorlds()) {
            lore.line("gui.wizard.world-threshold", Placeholder.unparsed("world", world.getName()),
                    Placeholder.unparsed("time", TimeParser.formatHuman(config.world(world.getName()).thresholdTicks())));
        }
        set(13, Items.of(Material.BOOK).name(text("gui.wizard.world-thresholds")).lore(lore).build());
    }

    private void drawDial() {
        Long shown = wizard.shownThreshold();
        Items dial;
        if (shown == null) {
            dial = Items.of(Material.CANDLE).name(text("gui.wizard.dial-mixed"));
        } else {
            dial = Items.of(Material.CANDLE)
                    .amount(Math.max(1, shown / TimeParser.TICKS_PER_MINUTE))
                    .name(text("gui.wizard.dial", Placeholder.unparsed("time", TimeParser.formatHuman(shown)),
                            Placeholder.unparsed("ticks", String.valueOf(shown))));
        }
        Lore lore = lore().desc("gui.wizard.dial-desc");
        if (wizard.threshold == null) {
            lore.line("gui.wizard.dial-own");
        }
        if (shown != null && shown >= AGGRESSIVE) {
            lore.warn("gui.wizard.aggressive");
        }
        lore.hint("dial-left").hint("dial-right").hint("dial-shift").hint("type-q");
        button(22, dial.lore(lore).build(), click -> {
            if (click.drop()) {
                askCustom();
                return;
            }
            long delta = click.delta(10L * TimeParser.TICKS_PER_SECOND, TimeParser.TICKS_PER_MINUTE);
            if (delta == 0) {
                return;
            }
            long start = shown != null ? shown : Wizard.DEFAULT_THRESHOLD;
            wizard.threshold = Math.max(0L, start + delta);
            redraw();
        });
    }

    private void askCustom() {
        gui.prompt().ask(player, "gui.wizard.custom-question", answer -> {
            try {
                wizard.threshold = TimeParser.parseTicks(answer);
            } catch (IllegalArgumentException e) {
                gui.plugin().messages().send(player, "general.invalid-time",
                        Placeholder.unparsed("error", String.valueOf(e.getMessage())));
                gui.deny(player);
            }
            wizard.open(2);
        }, () -> wizard.open(2));
    }
}
