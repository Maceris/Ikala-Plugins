package com.ikalagaming.content;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * A plugin's {@value #FILE_NAME}: the tags it declares, nested under their parents. Tags are a
 * shared vocabulary, not content: {@code frozen} is just {@code frozen}, never namespaced, and a
 * tag either exists or it doesn't. Any plugin may declare one, and declaring one that exists
 * changes nothing; nesting under a tag declares that tag too, so a mod can add {@code cryogenic}
 * under the base game's {@code cold}. Comments describe the tags. {@link TagRegistry#declareTag}
 * merges the declarations.
 *
 * <pre>
 * cold: # Typically or inherently cold. Like ice cream.
 *   frozen: # Liquid at room temperature, frozen solid. Like ice.
 * flammable: # Can be burned. Like wood, oil.
 * </pre>
 */
@Slf4j
public final class TagFile {
    /** The file's name, directly in a plugin's data folder. */
    public static final String FILE_NAME = "tags.yml";

    /** What a tag's name may be. */
    private static final Pattern NAME = Pattern.compile(RegistryConstants.RESOURCE_NAME_FORMAT);

    /** Not made. */
    private TagFile() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * One tag as a file declares it.
     *
     * @param name The tag's name.
     * @param parent The tag it is nested under, or null for one at the top, which says nothing
     *     about its parent.
     */
    public record Declaration(@NonNull String name, String parent) {}

    /**
     * The tags a content folder's file declares. A bad name, or a value that is neither empty nor
     * more tags, is skipped with a warning, along with the tags under it.
     *
     * @param folder The content folder, a plugin's data folder.
     * @return The declarations in the file's order, so each parent comes before its children; empty
     *     if there is no file or it can't be read.
     */
    public static List<Declaration> read(@NonNull Path folder) {
        final List<Declaration> out = new ArrayList<>();
        final Path file = folder.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return out;
        }
        final Object root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = new Yaml().load(reader);
        } catch (IOException | YAMLException e) {
            log.warn("Couldn't read {}: {}", file, e.getMessage());
            return out;
        }
        if (root == null) {
            return out;
        }
        if (!(root instanceof Map<?, ?> map)) {
            log.warn("{} must map tag names to the tags under them", file);
            return out;
        }
        return declarations(map, problem -> log.warn("{}: {}", file, problem));
    }

    /**
     * The tags a file that was already parsed declares, for callers that report problems their own
     * way. What is skipped is the same as in {@link #read}.
     *
     * @param root What the file holds: tag names and the tags under each.
     * @param problems Told about each tag that was skipped.
     * @return The declarations in the file's order, so each parent comes before its children.
     */
    public static List<Declaration> declarations(
            @NonNull Map<?, ?> root, @NonNull Consumer<String> problems) {
        final List<Declaration> out = new ArrayList<>();
        collect(root, null, problems, out);
        return out;
    }

    /**
     * Add the tags of one level of the file.
     *
     * @param level The tags at this level and what is under each.
     * @param parent The tag they are under, or null at the top.
     * @param problems Told about each tag that was skipped.
     * @param out Where to add them.
     */
    private static void collect(
            @NonNull Map<?, ?> level,
            String parent,
            @NonNull Consumer<String> problems,
            @NonNull List<Declaration> out) {
        for (Map.Entry<?, ?> entry : level.entrySet()) {
            final String name = String.valueOf(entry.getKey());
            if (!NAME.matcher(name).matches()) {
                problems.accept(ContentStrings.format("TAG_BAD_NAME", name));
                continue;
            }
            final Object under = entry.getValue();
            if (under != null && !(under instanceof Map<?, ?>)) {
                problems.accept(ContentStrings.format("TAG_BAD_VALUE", name));
                continue;
            }
            out.add(new Declaration(name, parent));
            if (under instanceof Map<?, ?> children) {
                collect(children, name, problems, out);
            }
        }
    }
}
