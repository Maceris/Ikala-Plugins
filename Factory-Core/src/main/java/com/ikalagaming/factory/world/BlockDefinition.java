package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Defines a block.
 *
 * @param modName The name of the mod the item belongs to, used for the fully qualified name.
 * @param blockName The name of the block, at least unique within the mod.
 * @param material The material that the block is primarily composed of. May be null if we don't
 *     care or can't reasonably define that.
 * @param tags The tags that are applied to the block by default.
 * @param shape What of it stops movement, as it is facing north, for a block with one form; a block
 *     with forms has the first form's here.
 * @param medium What fills the rest of its cell.
 * @param breaking How it is broken.
 * @param states Its states, and how they turn it and pick its form.
 * @param outline What of it a player aims at and sees outlined, as it is facing north, for every
 *     form without an outline of its own; null to aim at its collision. Blocks without collision,
 *     like grass tufts, give one so they can be aimed at and broken.
 * @param climb The faces a body in its cell climbs by, as it is facing north: a mask of {@code 1 <<
 *     face}, faces numbered as {@code Aim.WEST} to {@code Aim.SOUTH}; 0 for a block nothing climbs.
 * @param support The faces that must be against a solid face of the neighbor beyond, as it is
 *     facing north, as a ladder needs its wall: a mask like {@code climb}; 0 for a block that
 *     stands anywhere.
 */
public record BlockDefinition(
        @NonNull String modName,
        @NonNull String blockName,
        String material,
        @NonNull List<String> tags,
        @NonNull BlockShape shape,
        @NonNull Medium medium,
        @NonNull BreakRule breaking,
        @NonNull States states,
        BlockShape outline,
        int climb,
        int support) {

    /**
     * A block's states: the keys and values, the rule that turns each state, its forms, and how
     * placing sets the state. See the Block States design doc.
     *
     * @param list The state keys and values.
     * @param orient How a state turns the block.
     * @param forms The forms by name, each a shape written facing north; empty for one unnamed
     *     form, the block's {@code shape}.
     * @param place How placing sets the state.
     * @param outlines The outlines of forms aimed at by something other than their collision or the
     *     block's outline, as each faces north, by form name.
     * @param supports The support faces of forms that need other faces than the block, as each
     *     faces north: a mask like the block's {@code support}, by form name.
     */
    public record States(
            @NonNull StateList list,
            @NonNull OrientKind orient,
            @NonNull Map<String, BlockShape> forms,
            @NonNull PlaceKind place,
            @NonNull Map<String, BlockShape> outlines,
            @NonNull Map<String, Integer> supports) {
        /** No states: one form, never turned, placed as it is. */
        public static final States NONE =
                new States(StateList.NONE, OrientKind.NONE, Map.of(), PlaceKind.PLAIN);

        /**
         * Copy the forms and check everything fits.
         *
         * @throws IllegalArgumentException If the orient kind lacks the states or forms it needs,
         *     the place kind lacks the states it sets, or the forms can't be picked by a state.
         */
        public States {
            outlines = Map.copyOf(outlines);
            supports = Map.copyOf(supports);
            final Optional<String> placing = place.problem(list);
            if (placing.isPresent()) {
                throw new IllegalArgumentException(placing.get());
            }
            forms = new LinkedHashMap<>(forms);
            final Optional<String> problem = orient.problem(list, forms.keySet());
            if (problem.isPresent()) {
                throw new IllegalArgumentException(problem.get());
            }
            if (forms.size() > 1 && orient.form(list, 0) == null && formKey(list, forms) == null) {
                throw new IllegalArgumentException(
                        "No state picks the form: one key's values must each name a form, as value"
                                + " or key_value");
            }
            forms = Collections.unmodifiableMap(forms);
        }

        /**
         * Simple states: keys and a rule to turn them, one form.
         *
         * @param list The state keys and values.
         * @param orient How a state turns the block.
         * @param place How placing sets the state.
         */
        public States(
                @NonNull StateList list, @NonNull OrientKind orient, @NonNull PlaceKind place) {
            this(list, orient, Map.of(), place);
        }

        /**
         * States whose forms differ only in collision.
         *
         * @param list The state keys and values.
         * @param orient How a state turns the block.
         * @param forms The forms by name, each a shape written facing north.
         * @param place How placing sets the state.
         */
        public States(
                @NonNull StateList list,
                @NonNull OrientKind orient,
                @NonNull Map<String, BlockShape> forms,
                @NonNull PlaceKind place) {
            this(list, orient, forms, place, Map.of(), Map.of());
        }

        /**
         * The key whose values name the forms, as {@code value} or {@code key_value}.
         *
         * @param list The state keys and values.
         * @param forms The forms.
         * @return The key, or null if none does.
         */
        private static String formKey(StateList list, Map<String, BlockShape> forms) {
            for (String key : list.keys()) {
                if (list.valuesOf(key).stream()
                        .allMatch(value -> formName(key, value, forms) != null)) {
                    return key;
                }
            }
            return null;
        }

        /**
         * The form a key's value names.
         *
         * @param key The key.
         * @param value The value.
         * @param forms The forms.
         * @return The form's name, or null if it names none.
         */
        private static String formName(String key, String value, Map<String, BlockShape> forms) {
            if (forms.containsKey(value)) {
                return value;
            }
            final String joined = key + "_" + value;
            return forms.containsKey(joined) ? joined : null;
        }

        /**
         * The form a state has.
         *
         * @param state The state's number.
         * @return The form's name, or null for a block with one unnamed form.
         */
        public String form(int state) {
            if (forms.isEmpty()) {
                return null;
            }
            final String picked = orient.form(list, state);
            if (picked != null) {
                return picked;
            }
            if (forms.size() == 1) {
                return forms.keySet().iterator().next();
            }
            final String key = formKey(list, forms);
            return formName(key, list.value(state, key), forms);
        }
    }

    /**
     * Defines a block that needs no support.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement, as it is facing north.
     * @param medium What fills the rest of its cell.
     * @param breaking How it is broken.
     * @param states Its states.
     * @param outline What of it is aimed at, or null for its collision.
     * @param climb The faces a body in its cell climbs by, as it is facing north.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium,
            @NonNull BreakRule breaking,
            @NonNull States states,
            BlockShape outline,
            int climb) {
        this(
                modName, blockName, material, tags, shape, medium, breaking, states, outline, climb,
                0);
    }

    /**
     * Defines a block nothing climbs.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement, as it is facing north.
     * @param medium What fills the rest of its cell.
     * @param breaking How it is broken.
     * @param states Its states.
     * @param outline What of it is aimed at, or null for its collision.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium,
            @NonNull BreakRule breaking,
            @NonNull States states,
            BlockShape outline) {
        this(modName, blockName, material, tags, shape, medium, breaking, states, outline, 0);
    }

    /**
     * Defines a block aimed at by its collision.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement, as it is facing north.
     * @param medium What fills the rest of its cell.
     * @param breaking How it is broken.
     * @param states Its states.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium,
            @NonNull BreakRule breaking,
            @NonNull States states) {
        this(modName, blockName, material, tags, shape, medium, breaking, states, null);
    }

    /**
     * Defines a block without states.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement.
     * @param medium What fills the rest of its cell.
     * @param breaking How it is broken.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium,
            @NonNull BreakRule breaking) {
        this(modName, blockName, material, tags, shape, medium, breaking, States.NONE);
    }

    /**
     * Defines a block broken the default way.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement, as it is facing north.
     * @param medium What fills the rest of its cell.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium) {
        this(modName, blockName, material, tags, shape, medium, BreakRule.DEFAULT);
    }

    /**
     * Defines a solid block.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags) {
        this(modName, blockName, material, tags, BlockShape.FULL, Medium.AIR);
    }

    /**
     * The shape of a form, unturned.
     *
     * @param form The form's name, or null for the block's one form.
     * @return The shape.
     */
    public BlockShape formShape(String form) {
        return form == null ? shape : states.forms().getOrDefault(form, shape);
    }

    /**
     * What of a form is aimed at, unturned: the block's outline, or else the form's collision.
     *
     * @param form The form's name, or null for the block's one form.
     * @return The shape.
     */
    public BlockShape formOutline(String form) {
        final BlockShape own = form == null ? null : states.outlines().get(form);
        if (own != null) {
            return own;
        }
        return outline == null ? formShape(form) : outline;
    }

    /**
     * The faces a form needs held, unturned: its own, or else the block's.
     *
     * @param form The form's name, or null for the block's one form.
     * @return A mask like {@link #support()}.
     */
    public int formSupport(String form) {
        return form == null ? support : states.supports().getOrDefault(form, support);
    }
}
