package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Selector;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Something people say without being spoken to. It never changes anything, so nobody misses much
 * who doesn't hear it.
 *
 * @param id Its ID: that of its file, a slash and its name.
 * @param file The file it is in.
 * @param isSeen Whether someone says it because they start to see something, rather than now and
 *     then.
 * @param state The state that has to be in, or if nothing has to be seen, the state that whoever
 *     says it has to be in.
 * @param patient What has to be seen.
 * @param by Who can say it.
 * @param with The kinds of others who take part and so have to be close, by their roles.
 * @param test What else has to be true, or null if nothing.
 * @param urgency How much it matters. Only what matters most is said.
 * @param restSpeaker How many rounds pass before the same person says it again.
 * @param restRoom How many rounds pass before anyone close by does.
 * @param chance How many times out of a hundred it is said when it could be.
 */
public record Bark(
        @NonNull String id,
        @NonNull PackFile file,
        boolean isSeen,
        @NonNull State state,
        @NonNull Selector patient,
        @NonNull Selector by,
        @NonNull SortedMap<String, String> with,
        Formula test,
        int urgency,
        int restSpeaker,
        int restRoom,
        int chance) {

    /** What formulas call what is seen. */
    public static final String PATIENT = "patient";

    /** From here on, one is said even while someone close by is in a conversation. */
    public static final int INTERRUPTS = 50;

    /** Makes the map unchangeable. */
    public Bark {
        with = Collections.unmodifiableSortedMap(new TreeMap<>(with));
    }
}
