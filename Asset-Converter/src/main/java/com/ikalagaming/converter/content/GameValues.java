package com.ikalagaming.converter.content;

import com.ikalagaming.content.TagFile;
import com.ikalagaming.content.kvt.KvtSchemas;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetValues;
import com.ikalagaming.factory.registry.ContentSchemas;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenFields;
import com.ikalagaming.factory.world.gen.data.WorldgenSchemas;
import com.ikalagaming.factory.world.gen.data.WorldgenTypes;
import com.ikalagaming.util.SafeFiles;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;

/**
 * The game's content files' values, read and written through the schemas Factory-Core declares
 * beside its readers. Uses Factory-Core's classes, so only touch it when {@link
 * GameContent#available()}.
 */
public final class GameValues implements AssetValues {
    /** The kind folders with schemas, longest first, so looks/water is tried before looks. */
    private static final List<String> FOLDERS =
            List.of(
                    ContentSchemas.WATER_LOOKS_FOLDER,
                    ContentSchemas.LOOKS_FOLDER,
                    "materials",
                    "blocks",
                    "items");

    /** The schema. */
    private final Schema schema;

    /**
     * The tags a content folder declares in its tag file.
     *
     * @param folder The content folder.
     * @return The tags' names, in the file's order.
     */
    public static List<String> tagsOf(@NonNull Path folder) {
        return TagFile.read(folder).stream().map(TagFile.Declaration::name).toList();
    }

    /** How new numbers are stored. */
    private final NodeType numbers;

    /**
     * The field a whole file is, as a world generation file is one value, or null when the file's
     * keys are the schema's fields.
     */
    private final @Nullable Field root;

    /**
     * Read and write files of a kind.
     *
     * @param schema The kind's schema.
     * @param numbers How new numbers are stored.
     * @param root The field the whole file is, or null.
     */
    private GameValues(Schema schema, NodeType numbers, @Nullable Field root) {
        this.schema = schema;
        this.numbers = numbers;
        this.root = root;
    }

    /**
     * The values of a content file, if its kind has a schema.
     *
     * @param entry The file's entry.
     * @param snapshot The index, for the file's root.
     * @return The values, or empty if the file isn't in a kind with one.
     */
    public static Optional<AssetValues> of(
            AssetIndex.@NonNull Entry entry, AssetIndex.@NonNull Snapshot snapshot) {
        return of(snapshot.roots().get(entry.root()), entry.file()).map(AssetValues.class::cast);
    }

    /**
     * The values of a content file, if its kind has a schema.
     *
     * @param root The file's root.
     * @param file The file, absolute.
     * @return The values, or empty if the file isn't in a kind with one.
     */
    public static Optional<GameValues> of(AssetIndex.@NonNull Root root, @NonNull Path file) {
        if (!root.content() || !file.toString().endsWith(".kvt")) {
            return Optional.empty();
        }
        String relative = root.folder().relativize(file).toString().replace('\\', '/');
        if (relative.startsWith("overrides/")) {
            // overrides/<namespace>/<kind>/...
            final int slash = relative.indexOf('/', "overrides/".length());
            relative = slash < 0 ? relative : relative.substring(slash + 1);
        }
        for (String folder : FOLDERS) {
            if (relative.startsWith(folder + "/")) {
                final Schema schema = ContentSchemas.forFolder(folder).orElseThrow();
                // Water looks hold floats, as the game reads them
                final NodeType numbers =
                        ContentSchemas.WATER_LOOKS_FOLDER.equals(folder)
                                ? NodeType.FLOAT
                                : NodeType.DOUBLE;
                return Optional.of(new GameValues(schema, numbers, null));
            }
        }
        // A world generation file is one value: its kind's root field
        for (Kind kind : Kind.values()) {
            if (relative.startsWith(WorldgenFields.folder(kind) + "/")) {
                WorldgenTypes.ensureRegistered();
                final Field field = WorldgenSchemas.root(kind);
                return Optional.of(
                        new GameValues(
                                Schema.of(kind.getFolder().replace('_', ' '), field),
                                NodeType.DOUBLE,
                                field));
            }
        }
        return Optional.empty();
    }

    @Override
    public Schema schema() {
        return schema;
    }

    /**
     * Where a schema path is in the file's text, as {@link com.ikalagaming.content.kvt.KvtText}
     * finds values: a world generation file's paths drop its root field's name, since the file is
     * that field's value.
     *
     * @param path The schema's path, like {@code density.args[1].id}.
     * @return The path in the text, like {@code args[1].id}.
     */
    public String textPath(@NonNull String path) {
        if (root == null) {
            return path;
        }
        final String name = root.name();
        if (path.equals(name)) {
            return "";
        }
        return path.startsWith(name + ".") ? path.substring(name.length() + 1) : path;
    }

    @Override
    public Schema.Values read(@NonNull Path file) throws IOException {
        return read(Files.readString(file, StandardCharsets.UTF_8), file);
    }

    /**
     * Read a file's text.
     *
     * @param text The text.
     * @param file The file, for messages.
     * @return The values.
     * @throws IOException If it isn't KVT.
     */
    private Schema.Values read(String text, Path file) throws IOException {
        return schema.read(raw(tree(text, file)));
    }

    /**
     * Read a file's tree.
     *
     * @param text Its text.
     * @param file The file, for messages.
     * @return The tree.
     * @throws IOException If it isn't KVT.
     */
    private static Node tree(String text, Path file) throws IOException {
        return TreeStringSerialization.fromString(text)
                .orElseThrow(() -> new IOException(file.getFileName() + " isn't KVT"));
    }

    /**
     * A tree's keys and values as the schema reads them: a world generation file is its root
     * field's value.
     *
     * @param tree The tree.
     * @return The values.
     */
    private Map<String, Object> raw(Node tree) {
        return root == null ? KvtSchemas.raw(tree) : Map.of(root.name(), KvtSchemas.raw(tree));
    }

    /**
     * The IDs a file names in its schema's reference fields, with their paths. A world generation
     * file's paths start with its root field's name, as its problems' do.
     *
     * @param file The file.
     * @return The references.
     * @throws IOException If it can't be read.
     */
    public List<Schema.Reference> references(@NonNull Path file) throws IOException {
        return schema.references(raw(tree(Files.readString(file, StandardCharsets.UTF_8), file)));
    }

    /**
     * The kinds of content with schemas, as their folders, like {@code materials} or {@code
     * worldgen/density}.
     *
     * @return The folders.
     */
    public static List<String> folders() {
        final List<String> out = new ArrayList<>(FOLDERS);
        for (Kind kind : Kind.values()) {
            out.add(WorldgenFields.folder(kind));
        }
        return out;
    }

    /**
     * Write by editing the file's text in place: only what changed from what the file holds now is
     * written, keeping its layout and comments.
     *
     * @param file The file.
     * @param values The new values.
     * @throws IOException If it can't be read or written.
     */
    @Override
    public void write(@NonNull Path file, @NonNull Map<String, Object> values) throws IOException {
        if (!Files.isRegularFile(file)) {
            final String made = KvtSchemas.write(null, schema, values, numbers);
            tree(made, file);
            SafeFiles.write(file, made);
            return;
        }
        final String original = Files.readString(file, StandardCharsets.UTF_8);
        final Schema.Values now = read(original, file);
        final String edited;
        try {
            edited =
                    root == null
                            ? KvtSchemas.edit(original, schema, now.given(), values, numbers)
                            : KvtSchemas.edit(
                                    original,
                                    root,
                                    now.given().get(root.name()),
                                    values.get(root.name()),
                                    numbers);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
        // Never leave a file the game can't read
        tree(edited, file);
        SafeFiles.write(file, edited);
    }
}
