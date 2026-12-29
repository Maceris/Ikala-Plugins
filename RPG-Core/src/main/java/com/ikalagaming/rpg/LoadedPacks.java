package com.ikalagaming.rpg;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapReader;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.RuleReader;
import com.ikalagaming.rpg.rules.Rules;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a playthrough's packs hold, read and ready to use. None of it ever changes.
 *
 * @param packs The packs.
 * @param definitions What things can be.
 * @param maps The maps by ID.
 * @param rules How things work.
 */
public record LoadedPacks(
        @NonNull PackSet packs,
        @NonNull Definitions definitions,
        @NonNull SortedMap<String, GameMap> maps,
        @NonNull Rules rules) {

    /** Makes the maps unchangeable. */
    public LoadedPacks {
        maps = Collections.unmodifiableSortedMap(new TreeMap<>(maps));
    }

    /**
     * Read packs to play them.
     *
     * @param packs The packs.
     * @return What they hold.
     * @throws PackException If anything in them is broken. Warnings are left to the pack check.
     */
    public static LoadedPacks load(@NonNull PackSet packs) throws PackException {
        final Problems problems = new Problems();
        final LoadedPacks out = read(packs, problems);
        if (!problems.errors().isEmpty()) {
            throw new PackException(problems.errors());
        }
        return out;
    }

    /**
     * Read packs to check them.
     *
     * @param packs The packs.
     * @param problems Told about whatever is wrong.
     * @return Everything in them that is good. If their tags or states aren't, that is nothing.
     */
    public static LoadedPacks read(@NonNull PackSet packs, @NonNull Problems problems) {
        final DefinitionReader reader = new DefinitionReader(packs, problems);
        if (!reader.readWords()) {
            return new LoadedPacks(
                    packs,
                    Definitions.NONE,
                    Collections.emptySortedMap(),
                    Rules.none(Definitions.NONE));
        }
        final Definitions definitions = reader.read();
        final SortedMap<String, GameMap> maps =
                new MapReader(packs, definitions, reader, problems).read();
        final LoadedPacks out =
                new LoadedPacks(
                        packs,
                        definitions,
                        maps,
                        new RuleReader(packs, definitions, maps, reader, problems).read());
        packs.campaign()
                .ifPresent(
                        campaign -> {
                            out.checkStart(campaign, problems);
                            if (definitions.turns() == null) {
                                problems.add(
                                        campaign.file(),
                                        "needs",
                                        ProblemKind.TURNS_MISSING,
                                        DefinitionReader.TURNS_FILE);
                            }
                        });
        return out;
    }

    /**
     * Check that a campaign starts somewhere.
     *
     * @param campaign The campaign.
     * @param problems Told if it doesn't.
     */
    private void checkStart(@NonNull PackManifest campaign, @NonNull Problems problems) {
        final GameMap map = maps.get(campaign.start().map());
        if (map == null || !map.areas().containsKey(campaign.start().area())) {
            problems.add(
                    campaign.file(),
                    "start",
                    ProblemKind.PACK_START_NOWHERE,
                    campaign.start().map(),
                    campaign.start().area());
        }
        for (String id : campaign.start().party()) {
            if (!canBePlayed(id)) {
                problems.add(
                        campaign.file(),
                        "start.party",
                        ProblemKind.PACK_START_NOBODY,
                        id,
                        Relation.HELD_BY.getHolderTag());
            }
        }
    }

    /**
     * Whether a player can be in charge of a kind of thing.
     *
     * @param id The ID of a blueprint, which there may not be.
     * @return True if so.
     */
    public boolean canBePlayed(@NonNull String id) {
        final Blueprint kind = definitions.blueprints().get(id);
        return kind != null && kind.canBeMade() && kind.has(Relation.HELD_BY.getHolderTag());
    }

    /**
     * A kind of thing.
     *
     * @param id Its ID.
     * @return The blueprint.
     * @throws IllegalArgumentException If there is none.
     */
    public Blueprint blueprint(@NonNull String id) {
        final Blueprint out = definitions.blueprints().get(id);
        if (out == null) {
            throw new IllegalArgumentException("There is no blueprint " + id);
        }
        return out;
    }
}
