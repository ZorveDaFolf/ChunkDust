package dev.zorve.chunkdust.gui;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * Builds lore in the layout every menu uses: what the button does, a blank line, {@code label: value}
 * lines, warnings, a blank line, then click hints. Blank lines are only added between parts that have
 * something in them.
 */
public final class Lore {

    private final GuiText text;
    private final List<Component> description = new ArrayList<>();
    private final List<Component> values = new ArrayList<>();
    private final List<Component> warnings = new ArrayList<>();
    private final List<Component> hints = new ArrayList<>();

    Lore(GuiText text) {
        this.text = text;
    }

    /** Description lines from a key (one line or a list). */
    public Lore desc(String key, TagResolver... tags) {
        description.addAll(text.lines(key, tags));
        return this;
    }

    /** {@code label: value}, the label from {@code gui.label.<label>}. */
    public Lore value(String label, Component value) {
        values.add(text.get("gui.lore.value",
                Placeholder.component("label", text.get("gui.label." + label)),
                Placeholder.component("value", value)));
        return this;
    }

    public Lore value(String label, String value) {
        return value(label, Component.text(value));
    }

    public Lore value(String label, long value) {
        return value(label, dev.zorve.chunkdust.util.Format.number(value));
    }

    /** A line that goes with the values, written in full in messages.yml. */
    public Lore line(String key, TagResolver... tags) {
        values.addAll(text.lines(key, tags));
        return this;
    }

    /** A red line starting with "!", the text from a key. */
    public Lore warn(String key, TagResolver... tags) {
        warnings.add(text.get("gui.lore.warning", Placeholder.component("text", text.get(key, tags))));
        return this;
    }

    /** A red line starting with "!", with text that isn't from messages.yml (an error from a plugin). */
    public Lore warnText(String plain) {
        List<String> parts = wrap(plain, WRAP);
        warnings.add(text.get("gui.lore.warning", Placeholder.unparsed("text", parts.getFirst())));
        for (int i = 1; i < parts.size(); i++) {
            warnings.add(text.get("gui.lore.warning-more", Placeholder.unparsed("text", parts.get(i))));
        }
        return this;
    }

    /** Characters per lore line before text from outside messages.yml is wrapped. */
    static final int WRAP = 40;

    /** Splits text into lines of at most {@code width} characters, at spaces where possible. */
    static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            while (word.length() > width) {
                if (!line.isEmpty()) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                lines.add(word.substring(0, width));
                word = word.substring(width);
            }
            if (!line.isEmpty() && line.length() + 1 + word.length() > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (!line.isEmpty()) {
                line.append(' ');
            }
            line.append(word);
        }
        if (!line.isEmpty() || lines.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    /** A click hint from {@code gui.hint.<key>}. */
    public Lore hint(String key, TagResolver... tags) {
        hints.add(text.get("gui.lore.hint", Placeholder.component("text", text.get("gui.hint." + key, tags))));
        return this;
    }

    public boolean hasWarnings() {
        return !warnings.isEmpty();
    }

    public List<Component> build() {
        List<Component> out = new ArrayList<>(description);
        List<Component> middle = new ArrayList<>(values);
        middle.addAll(warnings);
        if (!middle.isEmpty()) {
            if (!out.isEmpty()) {
                out.add(Component.empty());
            }
            out.addAll(middle);
        }
        if (!hints.isEmpty()) {
            if (!out.isEmpty()) {
                out.add(Component.empty());
            }
            out.addAll(hints);
        }
        return out;
    }
}
