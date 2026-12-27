package com.ikalagaming.rpg.content;

import com.ikalagaming.rpg.RpgStrings;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Collection;
import java.util.TreeSet;

/** Checks the IDs that files name others by. */
@RequiredArgsConstructor
public final class References {

    /** The packs, which say who may use what. */
    private final PackSet packs;

    /** Told about IDs that are wrong. */
    private final Problems problems;

    /**
     * Check an ID.
     *
     * @param file The file that names it.
     * @param field The field it is in.
     * @param id The ID, or null if the file names none, which is fine.
     * @param known Every ID of the kind it should be.
     * @param folder The folder that kind is in, such as {@code blueprints}, for the message.
     * @return True if there is such an ID, even if this pack shouldn't use it.
     */
    public boolean check(
            @NonNull PackFile file,
            @NonNull String field,
            String id,
            @NonNull Collection<String> known,
            @NonNull String folder) {
        if (id == null) {
            return false;
        }
        if (!known.contains(id)) {
            problems.add(file, field, ProblemKind.ID_UNKNOWN, id, folder, suggestion(id, known));
            return false;
        }
        final String namespace = id.substring(0, id.indexOf(':'));
        if (!packs.mayUse(file.pack(), namespace)) {
            problems.add(file, field, ProblemKind.ID_NOT_NEEDED, id, namespace, file.pack());
        }
        return true;
    }

    /**
     * What a mistyped name was probably meant to be.
     *
     * @param given The name.
     * @param known The names there are.
     * @return A sentence that says so, starting with a space, or nothing if none is close.
     */
    public static String suggestion(@NonNull String given, @NonNull Collection<String> known) {
        String best = null;
        // About one mistake in every four letters
        int least = Math.max(2, given.length() / 4) + 1;
        for (String candidate : new TreeSet<>(known)) {
            final int colon = candidate.indexOf(':');
            // Leaving out the pack is the likeliest mistake of all
            final int distance =
                    colon >= 0 && candidate.substring(colon + 1).equals(given)
                            ? 0
                            : distance(given, candidate);
            if (distance < least) {
                least = distance;
                best = candidate;
            }
        }
        return best == null ? "" : " " + RpgStrings.format("DID_YOU_MEAN", best);
    }

    /**
     * How many letters to add, remove or change to turn one word into another.
     *
     * @param from The one word.
     * @param to The other.
     * @return The number.
     */
    static int distance(@NonNull String from, @NonNull String to) {
        int[] previous = new int[to.length() + 1];
        for (int i = 0; i <= to.length(); ++i) {
            previous[i] = i;
        }
        for (int i = 1; i <= from.length(); ++i) {
            final int[] current = new int[to.length() + 1];
            current[0] = i;
            for (int j = 1; j <= to.length(); ++j) {
                final int change = from.charAt(i - 1) == to.charAt(j - 1) ? 0 : 1;
                current[j] =
                        Math.min(
                                previous[j - 1] + change,
                                Math.min(previous[j], current[j - 1]) + 1);
            }
            previous = current;
        }
        return previous[to.length()];
    }
}
