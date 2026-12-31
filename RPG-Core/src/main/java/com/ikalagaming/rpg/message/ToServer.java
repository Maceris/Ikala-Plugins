package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/** What a player asks for. The server decides whether it happens. */
public sealed interface ToServer {

    /**
     * Tell a character to do something.
     *
     * @param who The character.
     * @param step What to do.
     * @param then Whether to do it after what the character already has to do, rather than instead.
     */
    record Order(@NonNull ThingId who, @NonNull Step step, boolean then) implements ToServer {}

    /**
     * Forget everything a character has to do.
     *
     * @param who The character.
     */
    record Stop(@NonNull ThingId who) implements ToServer {}

    /**
     * Carry on with what a character was doing before turns or running out of movement stopped it.
     *
     * @param who The character.
     */
    record CarryOn(@NonNull ThingId who) implements ToServer {}

    /**
     * Take turns around a character, or no longer want to.
     *
     * @param who The character.
     * @param on Whether to take turns.
     */
    record TakeTurns(@NonNull ThingId who, boolean on) implements ToServer {}

    /**
     * End the turn of all of the player's characters in an encounter.
     *
     * @param who One of them, since they can be in different encounters.
     */
    record EndTurns(@NonNull ThingId who) implements ToServer {}

    /**
     * End the turn of one character, or take that back while others still have theirs.
     *
     * @param who The character.
     * @param on Whether to end it.
     */
    record EndTurn(@NonNull ThingId who, boolean on) implements ToServer {}

    /**
     * Roll the dice for something a character is about to do.
     *
     * @param who The character, which is {@link ToClient.Member#rolling rolling}.
     */
    record Roll(@NonNull ThingId who) implements ToServer {}

    /**
     * Pick a reply in a conversation. One that waits for dice has to be taken back before another
     * can be picked.
     *
     * @param who The character who talks.
     * @param number The {@link ToClient.Talk#number number} the conversation had when it was
     *     picked. If something else was said since, nothing happens.
     * @param reply The name of the reply, or null to take back the one that waits for dice.
     */
    record Answer(@NonNull ThingId who, int number, String reply) implements ToServer {}

    /**
     * Break off a conversation.
     *
     * @param who The character who talks.
     */
    record EndTalk(@NonNull ThingId who) implements ToServer {}

    /**
     * Swap things and money with whomever a character trades with. All of it happens or none. The
     * other only takes what is worth at least as much to them as what they give.
     *
     * @param who The character, which has to trade with someone.
     * @param gives Things of the character, or of the player's others who are close by.
     * @param pays How much money the character adds, in the smallest coin.
     * @param gets Things of the other.
     * @param earns How much money the other adds.
     */
    record Deal(
            @NonNull ThingId who,
            @NonNull List<ThingId> gives,
            int pays,
            @NonNull List<ThingId> gets,
            int earns)
            implements ToServer {
        /** Makes the lists unchangeable. */
        public Deal {
            gives = List.copyOf(gives);
            gets = List.copyOf(gets);
        }
    }

    /**
     * Pause everything, or carry on.
     *
     * @param on Whether to pause.
     */
    record Pause(boolean on) implements ToServer {}

    /**
     * Set whether only the host may pause. Only the host may ask this.
     *
     * @param hostOnly True to keep it to the host.
     */
    record KeepPausing(boolean hostOnly) implements ToServer {}

    /**
     * Give a character to a player. The host may give anyone's.
     *
     * @param who The character.
     * @param player The ID of the player to be in charge of it.
     */
    record Give(@NonNull ThingId who, @NonNull String player) implements ToServer {}

    /**
     * Ask to be told once everything asked before this was looked at, and what is new because of it
     * was told.
     *
     * @param number Any number, which comes back.
     */
    record Check(int number) implements ToServer {}
}
