package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** The characters players are in charge of. */
@RequiredArgsConstructor
final class Party {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Tells players what happened. */
    private final Narrator narrator;

    /**
     * Everyone in the party.
     *
     * @return The characters, sorted.
     */
    List<Long> members() {
        return surroundings.sorted(state.having(Parts.CONTROL));
    }

    /**
     * Everyone a player is in charge of.
     *
     * @param player The player.
     * @return The characters, sorted.
     */
    List<Long> of(@NonNull String player) {
        final List<Long> out = members();
        out.removeIf(who -> !isOf(who, player));
        return out;
    }

    /**
     * Whether a player is in charge of a character.
     *
     * @param who The character.
     * @param player The player.
     * @return True if they are.
     */
    boolean isOf(long who, @NonNull String player) {
        final Control control = state.get(Parts.CONTROL, who);
        return control != null && control.player().equals(player);
    }

    /**
     * Find a party member by an ID that may be anything.
     *
     * @param id The ID.
     * @return The character, or null if there is none.
     */
    Long find(@NonNull ThingId id) {
        return members().stream()
                .filter(who -> surroundings.id(who).equals(id))
                .findFirst()
                .orElse(null);
    }

    /**
     * Stop a character until it is told to carry on.
     *
     * @param who The character.
     */
    void hold(long who) {
        state.attach(Parts.ORDERS, who, state.get(Parts.ORDERS, who).hold());
    }

    /**
     * Tell a character's player something about it. Nobody hears it about others.
     *
     * @param who The character.
     * @param message The ID of the message.
     * @param more What else it is about.
     */
    void tell(long who, @NonNull String message, @NonNull ToClient.Value... more) {
        final Control control = state.get(Parts.CONTROL, who);
        if (control == null) {
            return;
        }
        final List<ToClient.Value> values = new ArrayList<>();
        values.add(new ToClient.Value(MessageIds.WHO, surroundings.id(who).toString()));
        values.addAll(List.of(more));
        narrator.tell(control.player(), new ToClient.Told(message, values));
    }
}
