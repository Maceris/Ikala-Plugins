package com.ikalagaming.factory.render.looks;

import com.ikalagaming.factory.kvt.KvtSchemas;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.TreeStringSerialization;
import com.ikalagaming.factory.registry.ContentSchemas;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * What a block looks like, read from its look file: a model, the one texture its texture
 * coordinates take their colors from, and the material over it; or, for a block whose states take
 * different shapes, a model per form, and for a model with named material slots, a texture and
 * material per slot. See the Block Looks and Block States design docs.
 *
 * <p>A look file is text KVT, such as {@code {model:"lotomation:block/cube_bottom_top",
 * texture:"lotomation:block/grass", material:"lotomation:block/grass"}}. Names are namespaced paths
 * under the namespace's {@code models}, {@code textures} and {@code materials} folders, without the
 * extension. Which part of the texture each face shows is the model's business, so a stair or a
 * lectern needs nothing more than a cube does.
 *
 * @param model The model's name, or {@value #FLUID} for a fluid, whose shape is made in code since
 *     it follows the fluid's level.
 * @param texture The texture's name, or null for none.
 * @param material The material's name, or null for the default matte one.
 * @param forms The model of each of the block's forms, by form name; forms left out use {@code
 *     model}.
 * @param slots What each of a model's material slots is drawn with, by slot name; slots left out
 *     take the look's own texture and material.
 */
@Slf4j
public record BlockLook(
        @NonNull String model,
        String texture,
        String material,
        @NonNull Map<String, String> forms,
        @NonNull Map<String, Slot> slots) {

    /**
     * What one material slot is drawn with.
     *
     * @param texture The texture's name, or null for none.
     * @param material The material's name, or null for the default matte one.
     */
    public record Slot(String texture, String material) {}

    /** The key for the model. */
    public static final String KEY_MODEL = "model";

    /** The key for the texture. */
    public static final String KEY_TEXTURE = "texture";

    /** The key for the material. */
    public static final String KEY_MATERIAL = "material";

    /** The model of a fluid, whose shape is made in code. */
    public static final String FLUID = ContentSchemas.FLUID_MODEL;

    /** The model of a form drawn as nothing. */
    public static final String NO_MODEL = ContentSchemas.NO_MODEL;

    /** The model when a look doesn't say: a full block with the whole texture on every face. */
    public static final String DEFAULT_MODEL = ContentSchemas.DEFAULT_MODEL;

    /** Copies the maps, so the look can't change. */
    public BlockLook {
        forms = Map.copyOf(forms);
        slots = Map.copyOf(slots);
    }

    /**
     * A look with one model and no slots.
     *
     * @param model The model's name.
     * @param texture The texture's name, or null.
     * @param material The material's name, or null.
     */
    public BlockLook(@NonNull String model, String texture, String material) {
        this(model, texture, material, Map.of(), Map.of());
    }

    /**
     * The model a form is drawn with.
     *
     * @param form The form's name, or null for a block without forms.
     * @return The form's model, or the look's own if it names none for the form.
     */
    public String modelOf(String form) {
        return form == null ? model : forms.getOrDefault(form, model);
    }

    /**
     * What a slot is drawn with.
     *
     * @param slot The slot's name, or null for a model without slots.
     * @return The slot's texture and material, each falling back to the look's own.
     */
    public Slot slot(String slot) {
        final Slot given = slot == null ? null : slots.get(slot);
        if (given == null) {
            return new Slot(texture, material);
        }
        return new Slot(
                given.texture() == null ? texture : given.texture(),
                given.material() == null ? material : given.material());
    }

    /**
     * Whether it is a fluid.
     *
     * @return True if its model is {@value #FLUID}.
     */
    public boolean isFluid() {
        return FLUID.equals(model);
    }

    /**
     * Read a look file.
     *
     * @param text The file's text.
     * @return The look, or empty if the text isn't a KVT tree.
     * @throws IllegalArgumentException If a value isn't text.
     */
    public static Optional<BlockLook> parse(@NonNull String text) {
        return TreeStringSerialization.fromString(text).map(BlockLook::fromTree);
    }

    /**
     * Read a look from its tree.
     *
     * @param root The tree.
     * @return The look.
     * @throws IllegalArgumentException If a value isn't text.
     */
    private static BlockLook fromTree(@NonNull Node root) {
        final Schema.Values values = KvtSchemas.read(root, ContentSchemas.LOOK);
        for (Schema.Problem problem : values.problems()) {
            if (problem.error()) {
                throw new IllegalArgumentException(problem.message());
            }
            log.warn("Look: {}", problem.message());
        }
        final Map<String, String> forms = new LinkedHashMap<>();
        if (values.get(ContentSchemas.KEY_LOOK_FORMS) instanceof Map<?, ?> found) {
            for (Map.Entry<?, ?> entry : found.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> form
                        && form.get(KEY_MODEL) instanceof String model) {
                    forms.put(String.valueOf(entry.getKey()), model);
                } else {
                    throw new IllegalArgumentException(
                            "Form " + entry.getKey() + " needs a " + KEY_MODEL);
                }
            }
        }
        final Map<String, Slot> slots = new LinkedHashMap<>();
        if (values.get(ContentSchemas.KEY_SLOTS) instanceof Map<?, ?> found) {
            for (Map.Entry<?, ?> entry : found.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> slot)) {
                    throw new IllegalArgumentException(
                            "Slot " + entry.getKey() + " isn't an object");
                }
                slots.put(
                        String.valueOf(entry.getKey()),
                        new Slot(textOf(slot.get(KEY_TEXTURE)), textOf(slot.get(KEY_MATERIAL))));
            }
        }
        return new BlockLook(
                values.text(KEY_MODEL),
                values.text(KEY_TEXTURE),
                values.text(KEY_MATERIAL),
                forms,
                slots);
    }

    /**
     * A value as text.
     *
     * @param value The value, or null.
     * @return It as text, or null.
     */
    private static String textOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
