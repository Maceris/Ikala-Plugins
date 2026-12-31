package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.rules.Formula;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Something to be done for someone.
 *
 * @param id Its ID.
 * @param file The file it is in.
 * @param of Whose it is.
 * @param giver The ID of whose wish it is, or null if it is nobody's.
 * @param steps How far it can have come between being accepted and achieved, in order.
 * @param introduces The IDs of those it names. Whoever has heard of the quest knows what they are
 *     called.
 * @param achieved What has to be true for it to be achieved, or null if only something that happens
 *     can say so.
 * @param botched What makes it impossible, or null if nothing does.
 */
public record Quest(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull Owner of,
        String giver,
        @NonNull List<String> steps,
        @NonNull List<String> introduces,
        Formula achieved,
        Formula botched) {

    /** Nobody has heard of it, which every quest starts as. */
    public static final String UNKNOWN = "unknown";

    /** It came up. */
    public static final String MENTIONED = "mentioned";

    /** Someone agreed to do it. */
    public static final String ACCEPTED = "accepted";

    /** What was asked for is done. */
    public static final String ACHIEVED = "achieved";

    /** Whose wish it was knows, and it is over. */
    public static final String COMPLETED = "completed";

    /** It can't be done any more. */
    public static final String BOTCHED = "botched";

    /** Not a state of its own, but any from accepted to achieved. */
    public static final String ACTIVE = "active";

    /** What a step can't be called. */
    static final Set<String> TAKEN =
            Set.of(UNKNOWN, MENTIONED, ACCEPTED, ACHIEVED, COMPLETED, BOTCHED, ACTIVE);

    /** In the texts about it, what it is called. */
    public static final String NAME = "name";

    /** In a condition, whose wish it is. */
    public static final String GIVER = "giver";

    /** Makes the lists unchangeable. */
    public Quest {
        steps = List.copyOf(steps);
        introduces = List.copyOf(introduces);
    }

    /**
     * The states it can be in, from the first to the last, and then {@link #BOTCHED}.
     *
     * @return The states.
     */
    public List<String> states() {
        final List<String> out = new ArrayList<>(List.of(UNKNOWN, MENTIONED, ACCEPTED));
        out.addAll(steps);
        out.addAll(List.of(ACHIEVED, COMPLETED, BOTCHED));
        return out;
    }
}
