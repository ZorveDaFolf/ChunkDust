package dev.zorve.chunkdust.gui;

import dev.zorve.chunkdust.message.Messages;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

/**
 * Menu text from the {@code gui:} section of messages.yml. Item names and lore aren't italic and are gray
 * unless the message picks a color.
 */
public final class GuiText {

    private final Messages messages;

    GuiText(Messages messages) {
        this.messages = messages;
    }

    /** One line, ready for an item name or lore line. */
    public Component get(String key, TagResolver... tags) {
        return plain(messages.get(key, tags));
    }

    /** The raw MiniMessage text of a key. */
    public String raw(String key) {
        return messages.raw(key);
    }

    /** A key that may hold several lines: a YAML list, or one string with line breaks. */
    public List<Component> lines(String key, TagResolver... tags) {
        List<Component> out = new ArrayList<>();
        for (String line : messages.rawLines(key)) {
            out.add(plain(messages.parse(line, tags)));
        }
        return out;
    }

    /** Removes the italics items get by default and makes uncolored text gray. */
    public static Component plain(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
                .colorIfAbsent(NamedTextColor.GRAY);
    }
}
