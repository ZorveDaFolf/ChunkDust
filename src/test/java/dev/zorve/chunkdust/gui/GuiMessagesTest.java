package dev.zorve.chunkdust.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * Every menu text key the code names must exist in the bundled messages.yml, read the way the server
 * reads it. (YAML turns keys like {@code on} or {@code no} into booleans, which this catches too.)
 */
class GuiMessagesTest {

    private static final Path SOURCES = Path.of("src/main/java/dev/zorve/chunkdust/gui");
    private static final Pattern FULL_KEY = Pattern.compile("\"(gui\\.[a-z0-9.\\-]+[a-z0-9])\"");
    private static final Pattern HINT = Pattern.compile("\\.hint\\(\"([a-z0-9\\-]+)\"");
    private static final Pattern LABEL = Pattern.compile("\\.value\\(\"([a-z0-9\\-]+)\"");
    private static final Pattern CRUMBS = Pattern.compile("crumbs\\(([^)]*)\\)");
    private static final Pattern QUOTED = Pattern.compile("\"([a-z0-9\\-]+)\"");

    @Test
    void everyMenuKeyExists() throws IOException {
        YamlConfiguration messages = new YamlConfiguration();
        try (InputStream in = GuiMessagesTest.class.getResourceAsStream("/messages.yml")) {
            assertTrue(in != null, "messages.yml isn't on the test classpath");
            messages.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (org.bukkit.configuration.InvalidConfigurationException e) {
            throw new AssertionError("messages.yml doesn't parse", e);
        }
        TreeSet<String> missing = new TreeSet<>();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> list = Files.list(SOURCES)) {
            list.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
        }
        for (Path file : files) {
            String source = Files.readString(file);
            String name = file.getFileName().toString();
            check(messages, missing, name, FULL_KEY, source, "");
            check(messages, missing, name, HINT, source, "gui.hint.");
            check(messages, missing, name, LABEL, source, "gui.label.");
            Matcher crumbs = CRUMBS.matcher(source);
            while (crumbs.find()) {
                check(messages, missing, name, QUOTED, crumbs.group(1), "gui.title.");
            }
        }
        // Config paths that happen to start with "gui." aren't messages.
        missing.removeIf(entry -> entry.endsWith(" gui.sounds"));
        assertTrue(missing.isEmpty(), "Missing in messages.yml: " + missing);
    }

    private static void check(YamlConfiguration messages, TreeSet<String> missing, String file, Pattern pattern,
                              String text, String prefix) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            String key = prefix + matcher.group(1);
            if (!messages.isString(key) && !messages.isList(key)) {
                missing.add(file + ": " + key);
            }
        }
    }
}
