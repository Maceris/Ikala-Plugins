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

/**
 * What a save holds beside the state of the maps, as {@link RecordTrees} writes it.
 *
 * @param session What there is one of.
 * @param encounters The encounters.
 * @param rolls Where the dice are.
 * @param characters The characters that are in the party or have something to do.
 */
record SavedGame(
        @NonNull Session session,
        @NonNull Encounters encounters,
        @NonNull Rolls rolls,
        @NonNull List<SavedCharacter> characters) {

    /** Makes the list unchangeable. */
    SavedGame {
        characters = List.copyOf(characters);
    }

    /**
     * A character.
     *
     * @param who What it is called.
     * @param control Who is in charge of it, or null.
     * @param orders What it has to do.
     * @param turns That it takes turns, or null.
     * @param rest For how many steps of time it can't do the next thing.
     * @param known What it knows.
     */
    record SavedCharacter(
            @NonNull ThingId who,
            Control control,
            @NonNull Orders orders,
            InTurns turns,
            int rest,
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
                            List.copyOf(state.get(Parts.KNOWLEDGE, who).things().values())));
        }
        return new SavedGame(
                state.shared(Parts.SESSION),
                state.shared(Parts.ENCOUNTERS),
                state.shared(Parts.ROLLS),
                characters);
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
