package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What a player is told, which is only what their characters could know. None of it is text to
 * show: that is made from message IDs in the player's own language.
 */
public sealed interface ToClient {

    /**
     * The first thing a player hears.
     *
     * @param you The player's ID.
     * @param host The ID of the player whose game it is.
     */
    record Welcome(@NonNull String you, @NonNull String host) implements ToClient {}

    /**
     * Things the player's characters see for the first time, see change or lose sight of.
     *
     * @param things What they know about each now.
     */
    record Seen(@NonNull List<ThingView> things) implements ToClient {
        /** Makes the list unchangeable. */
        public Seen {
            things = List.copyOf(things);
        }
    }

    /**
     * Things that aren't where the player's characters thought they were.
     *
     * @param things What they are called.
     */
    record Forgotten(@NonNull List<ThingId> things) implements ToClient {
        /** Makes the list unchangeable. */
        public Forgotten {
            things = List.copyOf(things);
        }
    }

    /**
     * A thing lost some of what tells how well it is, such as hit points.
     *
     * @param thing The thing.
     * @param amount How much, in thousandths.
     * @param why What was done to it, as the rules call it, or empty if nothing was.
     */
    record Lost(@NonNull ThingId thing, int amount, @NonNull String why) implements ToClient {}

    /** What the clock is doing for a character. */
    enum Mode {
        /** Time passes by itself. */
        REAL_TIME,
        /** It is the characters' turn, until everyone in the encounter has ended it. */
        TURN,
        /** The rest of the world takes its turn. */
        WORLD_TURN,
        /** They wait at the edge of an encounter, and join it when the round ends. */
        JOINING
    }

    /**
     * A character of the party.
     *
     * @param who The character.
     * @param player The ID of the player in charge of it.
     * @param mode What the clock is doing for it.
     * @param encounter The number of the encounter it is in, or 0 without one.
     * @param round Which round of that it is, or 0.
     * @param moveLeft How far it can still walk this turn, in thousandths of a meter.
     * @param actionsLeft How many actions it still has this turn.
     * @param ended Whether its player has ended the turn.
     * @param rolling Whether it is about to do something and its player has yet to roll for that.
     */
    record Member(
            @NonNull ThingId who,
            @NonNull String player,
            @NonNull Mode mode,
            int encounter,
            int round,
            int moveLeft,
            int actionsLeft,
            boolean ended,
            boolean rolling) {}

    /**
     * The party and the clock.
     *
     * @param paused Whether everything is paused.
     * @param hostPauses Whether only the host may pause.
     * @param party The party.
     */
    record Situation(boolean paused, boolean hostPauses, @NonNull List<Member> party)
            implements ToClient {
        /** Makes the list unchangeable. */
        public Situation {
            party = List.copyOf(party);
        }
    }

    /**
     * What one of the player's own characters has to do.
     *
     * @param who The character.
     * @param steps The steps, the current one first.
     * @param held Whether it waits to be told to carry on.
     */
    record Plan(@NonNull ThingId who, @NonNull List<Step> steps, boolean held) implements ToClient {
        /** Makes the list unchangeable. */
        public Plan {
            steps = List.copyOf(steps);
        }
    }

    /**
     * Everything the player asked before their {@link ToServer.Check} was looked at, and they were
     * told what is new.
     *
     * @param number The number they sent.
     */
    record Checked(int number) implements ToClient {}

    /**
     * Something about a message, such as who it is about.
     *
     * @param name What the message calls it.
     * @param value The value, such as the ID of a player or a thing.
     */
    record Value(@NonNull String name, @NonNull String value) {}

    /**
     * Something happened that the transcript should mention.
     *
     * @param message The ID of the message.
     * @param values What it is about.
     * @param roll Any number. It decides between ways to say it, so that players with the same
     *     language hear much the same.
     */
    record Told(@NonNull String message, @NonNull List<Value> values, int roll)
            implements ToClient {
        /** Makes the list unchangeable. */
        public Told {
            values = List.copyOf(values);
        }

        /**
         * Something that happened.
         *
         * @param message The ID of the message.
         * @param values What it is about.
         * @param time When it happened, which is what {@link #roll} comes from.
         * @return It.
         */
        public static Told at(@NonNull String message, @NonNull List<Value> values, long time) {
            // One step of time is far from the next, so that the ways to say it don't take turns
            return new Told(message, values, Long.hashCode(time * 0x9E3779B97F4A7C15L) >>> 1);
        }
    }
}
