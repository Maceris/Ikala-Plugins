package com.ikalagaming.converter.index;

import com.ikalagaming.converter.content.BlockContent;
import com.ikalagaming.converter.content.GameValues;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.TreeStringSerialization;
import com.ikalagaming.factory.registry.ContentSchemas;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenFields;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;

/**
 * The game's asset types, read through Factory-Core: block looks, blocks and game materials, and
 * every other content file. Only made while Factory-Core is loaded; see {@link
 * com.ikalagaming.converter.content.GameContent}.
 */
public final class GameTypes {
    /** The look type's name. */
    public static final String LOOK = "look";

    /**
     * The name of a water look: how water looks in a biome, under {@code looks/water}. It names no
     * other file, and isn't a block look.
     */
    public static final String WATER_LOOK = "water look";

    /** The block type's name. */
    public static final String BLOCK = "block";

    /** The game material type's name. */
    public static final String GAME_MATERIAL = "game material";

    /** The item type's name. */
    public static final String ITEM = "item";

    /** The blocks folder. */
    private static final String BLOCKS_FOLDER = "blocks";

    /** The game materials folder. */
    private static final String MATERIALS_FOLDER = "materials";

    /** The items folder. */
    private static final String ITEMS_FOLDER = "items";

    /** A content file's extension. */
    private static final String KVT = ".kvt";

    /** The key a look names its model with, and the label of the reference it makes. */
    public static final String MODEL_KEY = "model";

    /** Not made. */
    private GameTypes() {}

    /**
     * The game's types, tried before the editor's.
     *
     * @return The types.
     */
    public static List<AssetType> all() {
        final List<AssetType> types = new ArrayList<>();
        // Before block looks, which would take its folder, as the first type to match wins
        types.add(new Kvt(WATER_LOOK, ContentSchemas.WATER_LOOKS_FOLDER));
        types.add(
                // Look IDs are under looks, like lotomation:block/stone
                new Kvt(LOOK, "looks") {
                    @Override
                    List<AssetIndex.Ref> adjust(
                            List<AssetIndex.Ref> refs, Path file, @Nullable String id)
                            throws IOException {
                        // As the game reads it: no model is the default; a fluid's shape is
                        // made in code, so it names none
                        final String model = text(read(file), MODEL_KEY);
                        final List<AssetIndex.Ref> out = new ArrayList<>();
                        if (model == null) {
                            out.add(
                                    AssetIndex.Ref.id(
                                            MODEL_KEY,
                                            EditorTypes.MODEL,
                                            BlockContent.DEFAULT_MODEL));
                        }
                        for (AssetIndex.Ref ref : refs) {
                            if (!(MODEL_KEY.equals(ref.label())
                                    && BlockContent.FLUID.equals(model))) {
                                out.add(ref);
                            }
                        }
                        return out;
                    }
                });
        types.add(
                new Kvt(BLOCK, BLOCKS_FOLDER) {
                    @Override
                    List<AssetIndex.Ref> adjust(
                            List<AssetIndex.Ref> refs, Path file, @Nullable String id) {
                        if (id == null) {
                            return refs;
                        }
                        // Its look has its ID, under looks/block
                        final List<AssetIndex.Ref> out = new ArrayList<>(refs);
                        final int colon = id.indexOf(':');
                        out.add(
                                AssetIndex.Ref.id(
                                                LOOK,
                                                LOOK,
                                                id.substring(0, colon)
                                                        + ":block/"
                                                        + id.substring(colon + 1))
                                        .optional(true));
                        return out;
                    }
                });
        types.add(new Kvt(GAME_MATERIAL, MATERIALS_FOLDER));
        types.add(new Kvt(ITEM, ITEMS_FOLDER));
        for (Kind kind : Kind.values()) {
            types.add(new Kvt(worldgenType(kind), WorldgenFields.folder(kind)));
        }
        types.add(
                new AssetType() {
                    @Override
                    public String name() {
                        return "content";
                    }

                    @Override
                    public boolean matches(
                            AssetIndex.@NonNull Root root, @NonNull String relative) {
                        return root.content() && relative.endsWith(KVT);
                    }
                });
        return List.copyOf(types);
    }

    /**
     * A world generation kind's type name, like {@code terrain style}.
     *
     * @param kind The kind.
     * @return Its name.
     */
    public static String worldgenType(@NonNull Kind kind) {
        return kind.getFolder().replace('_', ' ');
    }

    /**
     * The type whose files a schema's reference to a kind's folder names. Tags have none: they are
     * a shared vocabulary in each plugin's {@code tags.yml}, not files.
     *
     * @param folder The folder, like {@code materials}.
     * @return The type's name, or null if no type has that folder.
     */
    static @Nullable String typeOfFolder(String folder) {
        return switch (folder) {
            case "models" -> EditorTypes.MODEL;
            case "textures" -> EditorTypes.TEXTURE;
            case "render_materials" -> EditorTypes.RENDER_MATERIAL;
            case BLOCKS_FOLDER -> BLOCK;
            case MATERIALS_FOLDER -> GAME_MATERIAL;
            case ITEMS_FOLDER -> ITEM;
            default -> {
                for (Kind kind : Kind.values()) {
                    if (WorldgenFields.folder(kind).equals(folder)) {
                        yield worldgenType(kind);
                    }
                }
                yield null;
            }
        };
    }

    /**
     * A name written without a namespace, in the namespace of the file naming it.
     *
     * @param name The name.
     * @param id The naming file's ID.
     * @return The ID.
     */
    static String qualify(String name, String id) {
        return name.contains(":") ? name : id.substring(0, id.indexOf(':') + 1) + name;
    }

    /**
     * A texture ID without a map named after it, like {@code #normal}.
     *
     * @param texture The ID.
     * @return The texture's ID.
     */
    static String stripMap(String texture) {
        final int hash = texture.indexOf('#');
        return hash < 0 ? texture : texture.substring(0, hash);
    }

    /**
     * Read a content file.
     *
     * @param file The file.
     * @return Its tree.
     * @throws IOException If it can't be read or isn't a tree.
     */
    static Node read(Path file) throws IOException {
        return TreeStringSerialization.fromString(Files.readString(file))
                .orElseThrow(() -> new IOException("it isn't a key value tree"));
    }

    /**
     * Text in a tree.
     *
     * @param node The tree.
     * @param key The key.
     * @return The text, or null if missing or not text.
     */
    static @Nullable String text(Node node, String key) {
        final Object value = node.hasChild(key) ? node.get(key) : null;
        return value instanceof String text ? text : null;
    }

    /**
     * A content file type with IDs under a folder, whose references are the reference fields its
     * schema declares, labeled by their paths.
     */
    private static class Kvt implements AssetType {
        /** The type's name. */
        private final String name;

        /** Its folder. */
        private final String kind;

        /**
         * Make the type.
         *
         * @param name The type's name.
         * @param kind Its folder.
         */
        Kvt(String name, String kind) {
            this.name = name;
            this.kind = kind;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String kind() {
            return kind;
        }

        @Override
        public List<String> extensions() {
            return List.of(KVT);
        }

        @Override
        public boolean matches(AssetIndex.@NonNull Root root, @NonNull String relative) {
            return root.content() && AssetIndex.idOf(root, relative, this) != null;
        }

        @Override
        public List<AssetIndex.Ref> references(
                @NonNull Path file, AssetIndex.@NonNull Root root, @NonNull String relative)
                throws IOException {
            final String id = AssetIndex.idOf(root, relative, this);
            final GameValues values = GameValues.of(root, file).orElse(null);
            final List<AssetIndex.Ref> refs = new ArrayList<>();
            if (values != null) {
                for (Schema.Reference ref : values.references(file)) {
                    final String type = typeOfFolder(ref.refersTo());
                    // A # name is a group the files themselves join, like a biome tag
                    if (type == null || ref.id().startsWith(WorldgenCompiler.TAG_PREFIX)) {
                        continue;
                    }
                    String named = id == null ? ref.id() : qualify(ref.id(), id);
                    if (EditorTypes.TEXTURE.equals(type)) {
                        named = stripMap(named);
                    }
                    refs.add(AssetIndex.Ref.id(ref.path(), type, named));
                }
            }
            return adjust(refs, file, id);
        }

        /**
         * Change what the schema finds, for references the game makes up.
         *
         * @param refs What the schema's fields name.
         * @param file The file.
         * @param id Its ID, or null.
         * @return The references.
         * @throws IOException If the file can't be read.
         */
        List<AssetIndex.Ref> adjust(List<AssetIndex.Ref> refs, Path file, @Nullable String id)
                throws IOException {
            return refs;
        }
    }
}
