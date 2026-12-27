package com.ikalagaming.content;

import com.ikalagaming.content.kvt.KvtSchemas;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;

/**
 * Loads the definitions every game has, tags and materials, and has the parts that loading a game's
 * own kinds needs: reading a file, checking it against its schema, and putting parents first.
 *
 * <ul>
 *   <li>{@code tags.yml}: tag names nested under their parents, see {@link TagFile}.
 *   <li>{@code materials/<name>.kvt}: {@code {parent:"metal"}} or {@code {tags:[T;"solid"],
 *       properties:{ignite_point:300.0}, products:{burnt:"game:ash"}}}, every key optional.
 * </ul>
 *
 * <p>Tag and material names are shared by every plugin, so mods agree on what {@code solid} or
 * {@code bronze} means. A later folder's material file with the same name replaces an earlier one;
 * a tag is never replaced, it just exists.
 */
@Slf4j
public final class ContentLoader {

    /** The extension of definition files. */
    public static final String EXTENSION = ".kvt";

    /**
     * The kind schema fields that name tags refer to. Tags aren't files in a folder of this name,
     * they are declared in each content folder's {@link TagFile}.
     */
    public static final String TAGS_KIND = "tags";

    /** The folder of material definitions. */
    public static final String MATERIALS_FOLDER = "materials";

    /** The key of a definition's tags. */
    public static final String KEY_TAGS = "tags";

    /** The key of a definition's parent. */
    public static final String KEY_PARENT = "parent";

    /** The key of a material's properties. */
    public static final String KEY_PROPERTIES = "properties";

    /** The key of what a material turns into. */
    public static final String KEY_PRODUCTS = "products";

    /** The unused name of the field that describes a map's values. */
    private static final String VALUE = "value";

    /** Logs a problem as what, which file, and the problem. */
    private static final String PROBLEM_LOG = "{} {}: {}";

    /** A material: what things are made of. */
    public static final Schema MATERIAL =
            Schema.of(
                    "material",
                    Field.textList(KEY_TAGS, TAGS_KIND, "Its tags, like solid or flammable"),
                    Field.reference(
                            KEY_PARENT,
                            MATERIALS_FOLDER,
                            null,
                            "The material this one is a kind of, whose tags, properties and products"
                                    + " it has too"),
                    Field.map(
                            KEY_PROPERTIES,
                            Field.number(
                                    VALUE,
                                    0,
                                    -Double.MAX_VALUE,
                                    Double.MAX_VALUE,
                                    "The property's value"),
                            "Numbers that rules compare against, by name, like ignite_point"),
                    Field.map(
                            KEY_PRODUCTS,
                            Field.text(VALUE, null, "What it turns into"),
                            "What it turns into, by what happened to it, like burnt"));

    /**
     * Declare every folder's tags, in folder order, so a tag keeps the parent it was first declared
     * under.
     *
     * @param folders The content folders, in load order.
     * @param tagRegistry Where we are registering tags.
     */
    public static void loadTags(@NonNull List<Path> folders, @NonNull TagRegistry tagRegistry) {
        for (Path folder : folders) {
            for (TagFile.Declaration tag : TagFile.read(folder)) {
                tagRegistry.declareTag(tag.name(), tag.parent());
            }
        }
        log.debug(ContentStrings.format("LOADED_TAGS"));
    }

    /**
     * Load and register materials, each after its parent.
     *
     * @param folders The content folders, in load order.
     * @param materialRegistry Where we are registering materials.
     */
    public static void loadMaterials(
            @NonNull List<Path> folders, @NonNull MaterialRegistry materialRegistry) {
        final SortedMap<String, Schema.Values> materials = new TreeMap<>();
        shared(folders, MATERIALS_FOLDER)
                .forEach((name, root) -> materials.put(name, KvtSchemas.read(root, MATERIAL)));
        addMaterials(materials, materialRegistry);
    }

    /**
     * Register materials that were read through {@link #MATERIAL}, whatever format their files are
     * in, each after its parent. One with errors is left out, with a warning.
     *
     * @param materials The materials' values by name.
     * @param materialRegistry Where we are registering materials.
     */
    public static void addMaterials(
            @NonNull Map<String, Schema.Values> materials,
            @NonNull MaterialRegistry materialRegistry) {
        for (String name : parentsFirst(materials, values -> values.text(KEY_PARENT))) {
            try {
                final Schema.Values values = checked(materials.get(name), MATERIAL, name);
                materialRegistry.addMaterial(
                        name,
                        values.texts(KEY_TAGS),
                        values.text(KEY_PARENT),
                        entries(values.get(KEY_PROPERTIES), Number.class, Number::doubleValue),
                        entries(values.get(KEY_PRODUCTS), String.class, Function.identity()));
            } catch (IllegalArgumentException e) {
                log.warn(
                        PROBLEM_LOG,
                        ContentStrings.format("MAT_INVALID_STRUCTURE"),
                        name,
                        e.getMessage());
            }
        }
        log.debug(ContentStrings.format("LOADED_MATERIALS"));
    }

    /**
     * The entries of a map field that have the right type.
     *
     * @param value The field's value, or null if it wasn't given.
     * @param type The type the entries should have.
     * @param convert Makes what is kept from an entry's value.
     * @return The entries.
     * @param <A> The type read.
     * @param <B> The type kept.
     */
    private static <A, B> Map<String, B> entries(
            Object value, @NonNull Class<A> type, @NonNull Function<A, B> convert) {
        final Map<String, B> out = new TreeMap<>();
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (type.isInstance(entry.getValue())) {
                    out.put(
                            String.valueOf(entry.getKey()),
                            convert.apply(type.cast(entry.getValue())));
                }
            }
        }
        return out;
    }

    /**
     * Definitions whose names every plugin shares, such as materials: each folder's files by name,
     * a later folder's in place of an earlier one's.
     *
     * @param folders The content folders, in load order.
     * @param kind The kind's folder.
     * @return The parsed files by name, sorted.
     */
    public static SortedMap<String, Node> shared(
            @NonNull List<Path> folders, @NonNull String kind) {
        final SortedMap<String, Node> out = new TreeMap<>();
        for (Path folder : folders) {
            final ContentFolders.Listing listing =
                    ContentFolders.files(List.of(folder), kind, EXTENSION);
            warnSkipped(listing);
            for (Map.Entry<String, Path> entry : listing.files().entrySet()) {
                final String name = entry.getKey().substring(entry.getKey().indexOf(':') + 1);
                read(entry.getValue()).ifPresent(root -> out.put(name, root));
            }
        }
        return out;
    }

    /**
     * The parent a definition's {@value #KEY_PARENT} names.
     *
     * @param root The definition's tree.
     * @return The parent's name, or null if it names none.
     */
    public static String parentOf(@NonNull Node root) {
        return root.hasChild(KEY_PARENT) && root.get(KEY_PARENT) instanceof String parent
                ? parent
                : null;
    }

    /**
     * Names in an order where each comes after its parent, otherwise sorted.
     *
     * @param definitions The definitions by name.
     * @param parentOf The name of a definition's parent, or null if it has none. A parent that
     *     isn't one of the definitions is ignored.
     * @return The names.
     * @param <T> What a definition is.
     */
    public static <T> List<String> parentsFirst(
            @NonNull Map<String, T> definitions, @NonNull Function<T, String> parentOf) {
        final List<String> out = new ArrayList<>();
        final Set<String> visited = new HashSet<>();
        for (String name : new TreeSet<>(definitions.keySet())) {
            addParentsFirst(name, definitions, parentOf, visited, out);
        }
        return out;
    }

    /**
     * Add a name after its parent.
     *
     * @param name The name.
     * @param definitions The definitions by name.
     * @param parentOf The name of a definition's parent, or null.
     * @param visited Names already added or being added, which stops at cycles.
     * @param out The order so far.
     * @param <T> What a definition is.
     */
    private static <T> void addParentsFirst(
            @NonNull String name,
            @NonNull Map<String, T> definitions,
            @NonNull Function<T, String> parentOf,
            @NonNull Set<String> visited,
            @NonNull List<String> out) {
        if (!definitions.containsKey(name) || !visited.add(name)) {
            return;
        }
        final String parent = parentOf.apply(definitions.get(name));
        if (parent != null) {
            addParentsFirst(parent, definitions, parentOf, visited, out);
        }
        out.add(name);
    }

    /**
     * Read a definition file.
     *
     * @param file The file.
     * @return Its tree, or empty if it can't be read, with a warning.
     */
    public static Optional<Node> read(@NonNull Path file) {
        final String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn(ContentStrings.format("FILE_NOT_FOUND", file));
            return Optional.empty();
        }
        Optional<Node> root;
        try {
            root = TreeStringSerialization.fromString(text);
        } catch (RuntimeException e) {
            root = Optional.empty();
        }
        if (root.isEmpty()) {
            log.warn("Couldn't read {}, it isn't valid KVT", file);
        }
        return root;
    }

    /**
     * Warn about files that were skipped.
     *
     * @param listing The files of a kind.
     */
    public static void warnSkipped(@NonNull ContentFolders.Listing listing) {
        for (ContentFolders.Skipped skipped : listing.skipped()) {
            log.warn("Skipped {}: {}", skipped.file(), skipped.problem());
        }
    }

    /**
     * A definition's values, read through its schema, warning about unknown fields.
     *
     * @param root The definition's tree.
     * @param schema Its kind's schema.
     * @param name The definition, for warnings.
     * @param lenient Fields whose bad values only warn, the default used in their place.
     * @return The values.
     * @throws IllegalArgumentException If another field's value is bad or a required one missing.
     */
    public static Schema.Values read(
            @NonNull Node root,
            @NonNull Schema schema,
            @NonNull String name,
            @NonNull String... lenient) {
        return checked(KvtSchemas.read(root, schema), schema, name, lenient);
    }

    /**
     * Values read through a schema, whatever the file's format was, once their problems are dealt
     * with: warnings are logged, and errors stop the definition.
     *
     * @param values The values as read.
     * @param schema The schema they were read through.
     * @param name The definition, for warnings.
     * @param lenient Fields whose bad values only warn, the default used in their place.
     * @return The same values.
     * @throws IllegalArgumentException If another field's value is bad or a required one missing.
     */
    public static Schema.Values checked(
            @NonNull Schema.Values values,
            @NonNull Schema schema,
            @NonNull String name,
            @NonNull String... lenient) {
        final List<String> errors = new ArrayList<>();
        for (Schema.Problem problem : values.problems()) {
            if (!problem.error() || List.of(lenient).contains(problem.field())) {
                log.warn(PROBLEM_LOG, schema.name(), name, problem.message());
            } else {
                errors.add(problem.message());
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        return values;
    }

    /** Private constructor so that this class is not instantiated. */
    private ContentLoader() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
