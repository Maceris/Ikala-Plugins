package com.ikalagaming.rpg.look;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How a kind of thing looks: a solid model, or a flat drawing that stands on its lower edge.
 *
 * @param pack The pack that has the look, whose paints its model's slots mean by default.
 * @param model The model's file, or null if it is a drawing.
 * @param drawing The drawing's file, or null if it is a model.
 * @param height How high a drawing is, in meters.
 * @param top How high up things on it are drawn, in meters, or null for as high as it is. A chair's
 *     is its seat.
 * @param middleAcross How far right of the model's origin the middle of the thing is, in meters.
 * @param middleDeep How far in front of the origin.
 * @param paints The IDs of the paints for the model's slots. A slot with {@link #NOTHING} isn't
 *     drawn.
 * @param light The light it gives, or null.
 * @param changes What is different in some states.
 */
public record ThingLook(
        @NonNull String pack,
        PackFile model,
        PackFile drawing,
        double height,
        Double top,
        double middleAcross,
        double middleDeep,
        @NonNull SortedMap<String, String> paints,
        Glow light,
        @NonNull List<Change> changes) {

    /** Instead of a paint, for a slot that isn't there. */
    public static final String NOTHING = "none";

    /**
     * What is different in a state.
     *
     * @param state The state.
     * @param model The model it has then, or null if that is the same.
     * @param drawing The drawing it has then, or null if that is the same.
     * @param paints The paints that differ.
     * @param light The light it gives then, or null if that is the same.
     */
    public record Change(
            @NonNull State state,
            PackFile model,
            PackFile drawing,
            @NonNull SortedMap<String, String> paints,
            Glow light) {
        /** Makes the paints unchangeable. */
        public Change {
            paints = Collections.unmodifiableSortedMap(new TreeMap<>(paints));
        }
    }

    /** Makes the collections unchangeable. */
    public ThingLook {
        paints = Collections.unmodifiableSortedMap(new TreeMap<>(paints));
        changes = List.copyOf(changes);
    }

    /**
     * How it looks in some states.
     *
     * @param states The states it is in.
     * @return The look, with nothing left to change. If states disagree, the one further down in
     *     the file wins.
     */
    public ThingLook in(@NonNull Collection<State> states) {
        PackFile model = this.model;
        PackFile drawing = this.drawing;
        final SortedMap<String, String> paints = new TreeMap<>(this.paints);
        Glow light = this.light;
        for (Change change : changes) {
            if (states.contains(change.state())) {
                if (change.model() != null || change.drawing() != null) {
                    model = change.model();
                    drawing = change.drawing();
                }
                paints.putAll(change.paints());
                light = change.light() == null ? light : change.light();
            }
        }
        return new ThingLook(
                pack,
                model,
                drawing,
                height,
                top,
                middleAcross,
                middleDeep,
                paints,
                light,
                List.of());
    }
}
