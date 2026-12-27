package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Something a character can do to a thing it can touch, with whatever it holds or with bare hands.
 *
 * @param id Its ID.
 * @param file The file it is in.
 * @param patient What it can be done to.
 * @param instrument What it takes to do it, or null if bare hands will do as well as anything.
 * @param needs What has to be true, the first that isn't being told.
 * @param cost How many of a round's actions it takes.
 * @param until The state after which there is no point in going on. Null for doing it once.
 * @param check The ID of the check that says how it goes, or null.
 * @param outcomes What comes of it, for each degree of the check, or {@link #ALWAYS} without one.
 */
public record ActionKind(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull Selector patient,
        Selector instrument,
        @NonNull List<Need> needs,
        int cost,
        State until,
        String check,
        @NonNull SortedMap<String, Outcome> outcomes) {

    /** What the outcome is under if there is no check. */
    public static final String ALWAYS = "";

    /**
     * Something that has to be true before anyone can do this.
     *
     * @param test What.
     * @param say The ID of the message for whoever tries without it.
     */
    public record Need(@NonNull Formula test, @NonNull String say) {}

    /** Makes the collections unchangeable. */
    public ActionKind {
        needs = List.copyOf(needs);
        outcomes = Collections.unmodifiableSortedMap(new TreeMap<>(outcomes));
    }

    /**
     * Every message it can lead to by itself.
     *
     * @return The IDs.
     */
    public List<String> messages() {
        return Stream.concat(
                        needs.stream().map(Need::say),
                        outcomes.values().stream().map(Outcome::say).filter(Objects::nonNull))
                .toList();
    }

    /**
     * What comes of it.
     *
     * @param degree How the check went, or {@link #ALWAYS}.
     * @return What happens, which may be nothing.
     */
    public Outcome outcome(@NonNull String degree) {
        return ((Map<String, Outcome>) outcomes).getOrDefault(degree, Outcome.NOTHING);
    }
}
