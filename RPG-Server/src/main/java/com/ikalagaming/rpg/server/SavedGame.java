package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a save holds beside the state of the maps, as {@link RecordTrees} writes it.
 *
 * @param session What there is one of.
 * @param encounters The encounters.
 * @param rolls Where the dice are.
 * @param characters The characters that are in the party or have something to do.
 * @param clocks How long things have been in their states.
 * @param accounts Who has ever joined over a network.
 */
record SavedGame(
        @NonNull Session session,
        @NonNull Encounters encounters,
        @NonNull Rolls rolls,
        @NonNull List<SavedCharacter> characters,
        @NonNull List<SavedClocks> clocks,
        @NonNull List<Accounts.Account> accounts) {

    /** Makes the lists unchangeable. */
    SavedGame {
        characters = List.copyOf(characters);
        clocks = List.copyOf(clocks);
        accounts = List.copyOf(accounts);
    }

    /**
     * How long a thing has been in its states.
     *
     * @param what What it is called.
     * @param states For each state that counts.
     */
    record SavedClocks(@NonNull ThingId what, @NonNull List<SavedClock> states) {
        /** Makes the list unchangeable. */
        SavedClocks {
            states = List.copyOf(states);
        }
    }

    /**
     * How long a thing has been in a state.
     *
     * @param state The state as written.
     * @param steps For how many steps of time.
     */
    record SavedClock(@NonNull String state, int steps) {}

    /**
     * A character.
     *
     * @param who What it is called.
     * @param control Who is in charge of it, or null.
     * @param orders What it has to do.
     * @param turns That it takes turns, or null.
     * @param rest For how many steps of time it can't do the next thing.
     * @param work What it has begun and not finished, or null.
     * @param known What it knows.
     */
    record SavedCharacter(
            @NonNull ThingId who,
            Control control,
            @NonNull Orders orders,
            InTurns turns,
            int rest,
            Work work,
            @NonNull List<Knowledge.Known> known) {
        /** Makes the list unchangeable. */
        SavedCharacter {
            known = List.copyOf(known);
        }
    }

    /**
     * Gather what to save.
     *
     * @param state The playthrough.
     * @param surroundings Sorts things.
     * @return What to save.
     */
    static SavedGame of(@NonNull GameState state, @NonNull Surroundings surroundings) {
        final List<SavedCharacter> characters = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.ORDERS))) {
            final Rest rest = state.get(Parts.REST, who);
            characters.add(
                    new SavedCharacter(
                            surroundings.id(who),
                            state.get(Parts.CONTROL, who),
                            state.get(Parts.ORDERS, who),
                            state.get(Parts.IN_TURNS, who),
                            rest == null ? 0 : rest.steps(),
                            state.get(Parts.WORK, who),
                            List.copyOf(state.get(Parts.KNOWLEDGE, who).things().values())));
        }
        final List<SavedClocks> clocks = new ArrayList<>();
        for (long thing : surroundings.sorted(state.having(Parts.CLOCKS))) {
            clocks.add(
                    new SavedClocks(
                            surroundings.id(thing),
                            state.get(Parts.CLOCKS, thing).steps().entrySet().stream()
                                    .map(one -> new SavedClock(one.getKey(), one.getValue()))
                                    .toList()));
        }
        return new SavedGame(
                state.shared(Parts.SESSION),
                state.shared(Parts.ENCOUNTERS),
                state.shared(Parts.ROLLS),
                characters,
                clocks,
                state.shared(Parts.ACCOUNTS).all());
    }

    /**
     * Put what was saved into a playthrough. Characters and things that later versions of the packs
     * no longer have are left out.
     *
     * @param state The playthrough.
     */
    void restore(@NonNull GameState state) {
        state.share(Parts.SESSION, session);
        state.share(Parts.ENCOUNTERS, encounters);
        state.share(Parts.ROLLS, rolls);
        state.share(Parts.ACCOUNTS, new Accounts(accounts));
        for (SavedClocks one : clocks) {
            final SortedMap<String, Integer> steps = new TreeMap<>();
            one.states().forEach(clock -> steps.put(clock.state(), clock.steps()));
            state.find(one.what())
                    .ifPresent(thing -> state.attach(Parts.CLOCKS, thing, new Clocks(steps)));
        }
        for (SavedCharacter character : characters) {
            final OptionalLong found = state.find(character.who());
            if (found.isEmpty()) {
                continue;
            }
            final long who = found.getAsLong();
            state.attach(Parts.ORDERS, who, character.orders());
            final Map<ThingId, Knowledge.Known> known = new LinkedHashMap<>();
            for (Knowledge.Known one : character.known()) {
                final ThingView view = one.view();
                if (state.getPacks().maps().containsKey(view.at().map())
                        && state.getPacks()
                                .definitions()
                                .blueprints()
                                .containsKey(view.blueprint())) {
                    known.put(view.id(), one);
                }
            }
            state.attach(Parts.KNOWLEDGE, who, new Knowledge(known));
            if (character.rest() > 0) {
                state.attach(Parts.REST, who, new Rest(character.rest()));
            }
            if (character.work() != null) {
                state.attach(Parts.WORK, who, character.work());
            }
            if (character.control() != null) {
                state.attach(Parts.CONTROL, who, character.control());
            }
            if (character.turns() != null
                    && encounters.all().stream()
                            .anyMatch(one -> one.id() == character.turns().encounter())) {
                state.attach(Parts.IN_TURNS, who, character.turns());
            }
        }
    }
}
