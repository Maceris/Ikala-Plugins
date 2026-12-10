package com.ikalagaming.factory.render.looks;

import com.ikalagaming.factory.kvt.KvtSchemas;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.TreeStringSerialization;
import com.ikalagaming.factory.registry.ContentSchemas;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
 * @param light The light it gives off, or null for none.
 * @param effects The particle effects it shows, like flames and smoke; empty for none.
 * @param formLights The light of each form that gives off its own, by form name, like a torch on a
 *     wall whose flame sits elsewhere than on a floor; forms left out give off {@code light}.
 * @param formEffects The effects of each form that shows its own, by form name; forms left out show
 *     {@code effects}.
 */
@Slf4j
public record BlockLook(
        @NonNull String model,
        String texture,
        String material,
        @NonNull Map<String, String> forms,
        @NonNull Map<String, Slot> slots,
        Light light,
        @NonNull List<Effect> effects,
        @NonNull Map<String, Light> formLights,
        @NonNull Map<String, List<Effect>> formEffects) {

    /**
     * What one material slot is drawn with.
     *
     * @param texture The texture's name, or null for none.
     * @param material The material's name, or null for the default matte one.
     */
    public record Slot(String texture, String material) {}

    /**
     * A place in a block's cell, in sixteenths of a meter from its low corner, as the block faces
     * north.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     */
    public record Point(double x, double y, double z) {}

    /**
     * The point light a block gives off.
     *
     * @param red Its color's red, linear.
     * @param green Its color's green, linear.
     * @param blue Its color's blue, linear.
     * @param intensity How bright it is, in candela.
     * @param range How far it reaches in meters, or 0 for as far as its intensity carries.
     * @param flicker The most of its intensity a flicker takes away, 0 to 1.
     * @param at Where it is in the cell.
     */
    public record Light(
            double red,
            double green,
            double blue,
            double intensity,
            double range,
            double flicker,
            @NonNull Point at) {}

    /**
     * A particle effect a block shows.
     *
     * @param effect The effect's name, under the namespace's {@value ContentSchemas#EFFECTS_FOLDER}
     *     folder.
     * @param at Where it comes from in the cell.
     */
    public record Effect(@NonNull String effect, @NonNull Point at) {}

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

    /** Copies the maps and list, so the look can't change. */
    public BlockLook {
        forms = Map.copyOf(forms);
        slots = Map.copyOf(slots);
        effects = List.copyOf(effects);
        formLights = Map.copyOf(formLights);
        final Map<String, List<Effect>> copied = new LinkedHashMap<>();
        formEffects.forEach((form, list) -> copied.put(form, List.copyOf(list)));
        formEffects = Collections.unmodifiableMap(copied);
    }

    /**
     * A look whose forms differ only in model.
     *
     * @param model The model's name.
     * @param texture The texture's name, or null.
     * @param material The material's name, or null.
     * @param forms The model of each form, by form name.
     * @param slots What each material slot is drawn with, by slot name.
     * @param light The light it gives off, or null.
     * @param effects The particle effects it shows.
     */
    public BlockLook(
            @NonNull String model,
            String texture,
            String material,
            @NonNull Map<String, String> forms,
            @NonNull Map<String, Slot> slots,
            Light light,
            @NonNull List<Effect> effects) {
        this(model, texture, material, forms, slots, light, effects, Map.of(), Map.of());
    }

    /**
     * A look with one model and no slots, light or effects.
     *
     * @param model The model's name.
     * @param texture The texture's name, or null.
     * @param material The material's name, or null.
     */
    public BlockLook(@NonNull String model, String texture, String material) {
        this(model, texture, material, Map.of(), Map.of(), null, List.of(), Map.of(), Map.of());
    }

    /**
     * Whether it gives off light or shows effects, so its blocks need more than a mesh.
     *
     * @return True if it or any of its forms has a light or an effect.
     */
    public boolean hasEffects() {
        return light != null
                || !effects.isEmpty()
                || !formLights.isEmpty()
                || formEffects.values().stream().anyMatch(list -> !list.isEmpty());
    }

    /**
     * The light a form gives off.
     *
     * @param form The form's name, or null for a block without forms.
     * @return The form's own light, or else the look's; null for none.
     */
    public Light lightOf(String form) {
        final Light own = form == null ? null : formLights.get(form);
        return own == null ? light : own;
    }

    /**
     * The effects a form shows.
     *
     * @param form The form's name, or null for a block without forms.
     * @return The form's own effects, or else the look's.
     */
    public List<Effect> effectsOf(String form) {
        return form == null ? effects : formEffects.getOrDefault(form, effects);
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
        final Map<String, Light> formLights = new LinkedHashMap<>();
        final Map<String, List<Effect>> formEffects = new LinkedHashMap<>();
        if (values.get(ContentSchemas.KEY_LOOK_FORMS) instanceof Map<?, ?> found) {
            for (Map.Entry<?, ?> entry : found.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> form
                        && form.get(KEY_MODEL) instanceof String model) {
                    final String name = String.valueOf(entry.getKey());
                    forms.put(name, model);
                    final Light light = lightOf(form.get(ContentSchemas.KEY_LIGHT));
                    if (light != null) {
                        formLights.put(name, light);
                    }
                    if (form.get(ContentSchemas.KEY_EFFECTS) != null) {
                        formEffects.put(name, effectsOf(form.get(ContentSchemas.KEY_EFFECTS)));
                    }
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
        final List<Effect> effects = effectsOf(values.get(ContentSchemas.KEY_EFFECTS));
        return new BlockLook(
                values.text(KEY_MODEL),
                values.text(KEY_TEXTURE),
                values.text(KEY_MATERIAL),
                forms,
                slots,
                lightOf(values.get(ContentSchemas.KEY_LIGHT)),
                effects,
                formLights,
                formEffects);
    }

    /**
     * Read a list of effects.
     *
     * @param value The list, or null.
     * @return The effects; empty for none.
     * @throws IllegalArgumentException If an effect names none.
     */
    private static List<Effect> effectsOf(Object value) {
        final List<Effect> effects = new ArrayList<>();
        if (value instanceof List<?> found) {
            for (Object entry : found) {
                if (!(entry instanceof Map<?, ?> effect)
                        || !(effect.get(ContentSchemas.KEY_EFFECT) instanceof String name)) {
                    throw new IllegalArgumentException(
                            "An effect needs a " + ContentSchemas.KEY_EFFECT);
                }
                effects.add(new Effect(name, pointOf(effect.get(ContentSchemas.KEY_AT))));
            }
        }
        return effects;
    }

    /**
     * Read a light, with the defaults of {@link ContentSchemas#LIGHT} for what it leaves out.
     *
     * @param value The light's object, or null.
     * @return The light, or null if there is none or it has no intensity.
     */
    private static Light lightOf(Object value) {
        if (!(value instanceof Map<?, ?> fields)) {
            return null;
        }
        final double intensity = numberOf(fields.get(ContentSchemas.KEY_INTENSITY), 0);
        if (intensity <= 0) {
            return null;
        }
        final List<?> color =
                fields.get(ContentSchemas.KEY_COLOR) instanceof List<?> rgb && rgb.size() == 3
                        ? rgb
                        : List.of(1, 1, 1);
        return new Light(
                numberOf(color.get(0), 1),
                numberOf(color.get(1), 1),
                numberOf(color.get(2), 1),
                intensity,
                numberOf(fields.get(ContentSchemas.KEY_RANGE), 0),
                Math.clamp(numberOf(fields.get(ContentSchemas.KEY_FLICKER), 0), 0, 1),
                pointOf(fields.get(ContentSchemas.KEY_AT)));
    }

    /**
     * Read a place in a cell.
     *
     * @param value Three numbers in sixteenths, or null for the middle of the cell.
     * @return The place.
     */
    private static Point pointOf(Object value) {
        if (value instanceof List<?> xyz && xyz.size() == 3) {
            return new Point(
                    numberOf(xyz.get(0), 8), numberOf(xyz.get(1), 8), numberOf(xyz.get(2), 8));
        }
        return new Point(8, 8, 8);
    }

    /**
     * A value as a number.
     *
     * @param value The value.
     * @param otherwise What to give if it isn't a number.
     * @return The number.
     */
    private static double numberOf(Object value, double otherwise) {
        return value instanceof Number number ? number.doubleValue() : otherwise;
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
