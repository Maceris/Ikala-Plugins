package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * All a player knows at one moment. It never changes.
 *
 * @param version Goes up whenever any of it changes.
 * @param world What the player knows, with the character they play as the one who acts.
 * @param known The same for putting things into words.
 * @param self The character they play.
 * @param own Every character of theirs.
 * @param situation The party and the clock.
 * @param plans What each of their characters has to do.
 * @param stops How often each of their characters was told to stop, which ends following others.
 * @param talks The conversations in earshot, and those that were just over.
 * @param tasks The quests.
 * @param bargains What their characters trade in.
 * @param question What was asked about something they typed, or null.
 */
public record Moment(
        int version,
        @NonNull KnownWorld world,
        @NonNull Known known,
        @NonNull ThingId self,
        @NonNull List<ThingId> own,
        @NonNull ToClient.Situation situation,
        @NonNull Map<ThingId, ToClient.Plan> plans,
        @NonNull Map<ThingId, Integer> stops,
        @NonNull List<Conversation> talks,
        @NonNull List<Task> tasks,
        @NonNull List<Bargain> bargains,
        Question question) {

    /**
     * What was asked about something typed.
     *
     * @param text The question.
     * @param options What it could be, or nothing if it isn't one of a few.
     * @param texts How each of those is written.
     */
    public record Question(
            @NonNull String text, @NonNull List<ThingId> options, @NonNull List<String> texts) {
        /** Makes the lists unchangeable. */
        public Question {
            options = List.copyOf(options);
            texts = List.copyOf(texts);
        }
    }

    /** Makes the collections unchangeable. */
    public Moment {
        own = List.copyOf(own);
        plans = Map.copyOf(plans);
        stops = Map.copyOf(stops);
        talks = List.copyOf(talks);
        tasks = List.copyOf(tasks);
        bargains = List.copyOf(bargains);
    }

    /**
     * The trade that matters most: that of the character they play, or else of another of theirs.
     *
     * @return It, or null if nobody trades.
     */
    public Bargain bargain() {
        for (Bargain one : bargains) {
            if (one.who().equals(self)) {
                return one;
            }
        }
        return bargains.isEmpty() ? null : bargains.getFirst();
    }

    /**
     * The conversation that matters most: that of the character they play, or else of another of
     * theirs, or else of anyone.
     *
     * @return It, or null if nobody talks.
     */
    public Conversation talk() {
        Conversation out = null;
        for (Conversation one : talks) {
            if (one.who().equals(self)) {
                return one;
            }
            if (out == null || own.contains(one.who()) && !own.contains(out.who())) {
                out = one;
            }
        }
        return out;
    }

    /**
     * The conversation of a character.
     *
     * @param who The character.
     * @return It, or null if they don't talk.
     */
    public Conversation talkOf(@NonNull ThingId who) {
        for (Conversation one : talks) {
            if (one.who().equals(who)) {
                return one;
            }
        }
        return null;
    }

    /**
     * What the player knows of the character they play.
     *
     * @return It.
     */
    public ThingView who() {
        return known.things().get(self);
    }

    /**
     * What a character waits for its player to roll for.
     *
     * @param who One of the player's characters.
     * @return What it is about to do, or null if it doesn't wait.
     */
    public Step.Act rolling(@NonNull ThingId who) {
        final ToClient.Member member = member(who);
        final ToClient.Plan plan = plans.get(who);
        return member != null
                        && member.rolling()
                        && plan != null
                        && !plan.steps().isEmpty()
                        && plan.steps().getFirst() instanceof Step.Act act
                ? act
                : null;
    }

    /**
     * The next of the player's characters who shares a turn with another and isn't done with it.
     *
     * @param who The other.
     * @return It, or null if there is none.
     */
    public ThingId nextInTurn(@NonNull ThingId who) {
        final ToClient.Member member = member(who);
        if (member == null || member.mode() != ToClient.Mode.TURN) {
            return null;
        }
        final int first = own.indexOf(who);
        for (int i = 1; i < own.size(); ++i) {
            final ToClient.Member other = member(own.get((first + i) % own.size()));
            if (other != null
                    && other.mode() == ToClient.Mode.TURN
                    && other.encounter() == member.encounter()
                    && !other.ended()) {
                return other.who();
            }
        }
        return null;
    }

    /**
     * What the clock does for a character.
     *
     * @param who The character.
     * @return It, or null if it isn't in the party.
     */
    public ToClient.Member member(@NonNull ThingId who) {
        return situation.party().stream()
                .filter(member -> member.who().equals(who))
                .findFirst()
                .orElse(null);
    }
}
