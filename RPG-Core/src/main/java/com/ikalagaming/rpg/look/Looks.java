package com.ikalagaming.rpg.look;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;

import java.util.Collections;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How everything in some packs looks. Whatever has no look, or one that is broken, is simply not in
 * here, and gets drawn plainly.
 *
 * @param things The looks of kinds of things, by the ID of the blueprint.
 * @param terrain The IDs of paints for kinds of ground and floor, by the ID of those.
 * @param materials The IDs of paints for things without a look, by the name of their material.
 * @param walls The looks of kinds of walls, by the ID of those.
 * @param ceilings The looks of kinds of ceilings, by the ID of those.
 * @param paints The paints, by ID.
 */
public record Looks(
        @NonNull SortedMap<String, ThingLook> things,
        @NonNull SortedMap<String, String> terrain,
        @NonNull SortedMap<String, String> materials,
        @NonNull SortedMap<String, WallLook> walls,
        @NonNull SortedMap<String, CeilingLook> ceilings,
        @NonNull SortedMap<String, Paint> paints) {

    /** The folder looks are in. */
    public static final String FOLDER = "looks";

    /** The folder with the models, textures and drawings that looks name. */
    public static final String ART_FOLDER = "art";

    /** Makes the maps unchangeable. */
    public Looks {
        things = Collections.unmodifiableSortedMap(new TreeMap<>(things));
        terrain = Collections.unmodifiableSortedMap(new TreeMap<>(terrain));
        materials = Collections.unmodifiableSortedMap(new TreeMap<>(materials));
        walls = Collections.unmodifiableSortedMap(new TreeMap<>(walls));
        ceilings = Collections.unmodifiableSortedMap(new TreeMap<>(ceilings));
        paints = Collections.unmodifiableSortedMap(new TreeMap<>(paints));
    }

    /**
     * Read the looks in packs.
     *
     * @param packs The packs.
     * @param problems Told about whatever is wrong, none of which keeps anyone from playing.
     * @return The looks that are good.
     */
    public static Looks read(@NonNull LoadedPacks packs, @NonNull Problems problems) {
        return new LookReader(packs, problems).read();
    }

    /**
     * How a kind of thing looks.
     *
     * @param packs The packs.
     * @param blueprint The kind of thing.
     * @return Its look, or else that of the closest kind it builds on that has one.
     */
    public Optional<ThingLook> of(@NonNull LoadedPacks packs, @NonNull Blueprint blueprint) {
        Blueprint next = blueprint;
        while (next != null) {
            final ThingLook look = things.get(next.id());
            if (look != null) {
                return Optional.of(look);
            }
            next = next.parent() == null ? null : packs.blueprint(next.parent());
        }
        return Optional.empty();
    }

    /**
     * What a slot of a model is painted with.
     *
     * @param look The look of the thing.
     * @param slot The slot's name.
     * @return The ID of a paint, which there may not be, or {@link ThingLook#NOTHING}.
     */
    public static String paintOf(@NonNull ThingLook look, @NonNull String slot) {
        final String given = look.paints().get(slot);
        return given == null ? look.pack() + PackIds.SEPARATOR + slot : given;
    }
}
