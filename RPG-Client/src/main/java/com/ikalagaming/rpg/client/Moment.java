package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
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
