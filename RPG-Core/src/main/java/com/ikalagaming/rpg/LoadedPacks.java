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
import com.ikalagaming.rpg.talk.TalkReader;
import com.ikalagaming.rpg.talk.Talks;

import lombok.Getter;
import lombok.NonNull;
import lombok.experimental.Accessors;

import java.util.Collections;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a playthrough's packs hold, read and ready to use. Only what people talk about can ever
 * change, when whoever writes it saves a file while the game goes on.
 */
@Getter
@Accessors(fluent = true)
public final class LoadedPacks {

    /** The packs. */
    private final PackSet packs;

    /** What things can be. */
    private final Definitions definitions;

    /** The maps by ID. */
    private final SortedMap<String, GameMap> maps;

    /** How things work. */
    private final Rules rules;

    /** What people talk about. */
    private volatile Talks talks;

    /**
     * Put together what was read.
     *
     * @param packs The packs.
     * @param definitions What things can be.
     * @param maps The maps by ID.
     * @param rules How things work.
     * @param talks What people talk about.
     */
    public LoadedPacks(
            @NonNull PackSet packs,
            @NonNull Definitions definitions,
            @NonNull SortedMap<String, GameMap> maps,
            @NonNull Rules rules,
            @NonNull Talks talks) {
        this.packs = packs;
        this.definitions = definitions;
        this.maps = Collections.unmodifiableSortedMap(new TreeMap<>(maps));
        this.rules = rules;
        this.talks = talks;
    }

    /**
     * The same, for someone else. The game and each player need their own, so that conversations
     * change for each of them between two steps, and not in the middle of one.
     *
     * @return A copy, which shares all that never changes.
     */
    public LoadedPacks copy() {
        return new LoadedPacks(packs, definitions, maps, rules, talks);
    }

    /**
     * Go on with other conversations.
     *
     * @param now What people talk about, read from the same packs with the same maps, things and
     *     rules.
     */
    public void take(@NonNull Talks now) {
        talks = now;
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
                    Rules.none(Definitions.NONE),
                    Talks.NONE);
        }
        final Definitions definitions = reader.read();
        final SortedMap<String, GameMap> maps =
                new MapReader(packs, definitions, reader, problems).read();
        final RuleReader ruleReader = new RuleReader(packs, definitions, maps, reader, problems);
        final Rules rules = ruleReader.read();
        final LoadedPacks out =
                new LoadedPacks(
                        packs,
                        definitions,
                        maps,
                        rules,
                        new TalkReader(packs, definitions, reader, ruleReader, problems).read());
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
     * Every message that rules, actions and conversations can have for players.
     *
     * @return Their IDs.
     */
    public Set<String> messages() {
        final Set<String> out = new TreeSet<>(rules.messages());
        out.addAll(talks.messages());
        return out;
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
