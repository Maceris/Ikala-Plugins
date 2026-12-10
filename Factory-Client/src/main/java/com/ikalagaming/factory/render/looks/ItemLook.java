package com.ikalagaming.factory.render.looks;

import com.ikalagaming.factory.kvt.KvtSchemas;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.TreeStringSerialization;
import com.ikalagaming.factory.registry.ContentSchemas;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * How an item looks when it has a look of its own, as any item that isn't a block does and a
 * block's item may, read from its file in {@value ContentSchemas#ITEM_LOOKS_FOLDER}: a picture its
 * icon shows and its model lying in the world is made from, a pixel thick. See the fields in {@link
 * ContentSchemas#ITEM_LOOK}.
 *
 * @param texture The picture's texture name, or null for none.
 * @param material The material's name, or null for the default.
 */
@Slf4j
public record ItemLook(String texture, String material) {

    /** The key of the picture. */
    public static final String KEY_TEXTURE = BlockLook.KEY_TEXTURE;

    /** The key of the material. */
    public static final String KEY_MATERIAL = BlockLook.KEY_MATERIAL;

    /**
     * Read a look from the text of its file.
     *
     * @param text The file's text.
     * @return The look, or empty if the text isn't a KVT tree.
     * @throws IllegalArgumentException If a value is the wrong kind.
     */
    public static Optional<ItemLook> parse(@NonNull String text) {
        return TreeStringSerialization.fromString(text).map(ItemLook::fromTree);
    }

    /**
     * Read a look from its tree.
     *
     * @param root The tree.
     * @return The look.
     * @throws IllegalArgumentException If a value is the wrong kind.
     */
    private static ItemLook fromTree(@NonNull Node root) {
        final Schema.Values values = KvtSchemas.read(root, ContentSchemas.ITEM_LOOK);
        for (Schema.Problem problem : values.problems()) {
            if (problem.error()) {
                throw new IllegalArgumentException(problem.message());
            }
            log.warn("Item look: {}", problem.message());
        }
        return new ItemLook(values.text(KEY_TEXTURE), values.text(KEY_MATERIAL));
    }
}
