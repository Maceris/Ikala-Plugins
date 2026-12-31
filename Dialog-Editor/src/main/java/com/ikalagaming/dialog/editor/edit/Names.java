package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;

/** Finds names for new lines and replies, which files call them by. */
public final class Names {

    /** The most words of a text that go into its name. */
    private static final int MOST_WORDS = 4;

    /** The longest a name gets by itself. */
    private static final int LONGEST = 28;

    /** What names can be. */
    private static final String FORMAT = "[a-z][a-z0-9_]*";

    /**
     * Whether files can call something that.
     *
     * @param name The name.
     * @return True if so.
     */
    public static boolean isGood(@NonNull String name) {
        return name.matches(FORMAT);
    }

    /**
     * Make a name out of a text.
     *
     * @param text The text.
     * @param usual What to use if there is nothing in it that names can have.
     * @param taken The names there are already.
     * @return A name that isn't taken.
     */
    public static String suggest(
            @NonNull String text, @NonNull String usual, @NonNull Collection<String> taken) {
        final String plain =
                Normalizer.normalize(text, Normalizer.Form.NFD)
                        .replaceAll("\\p{M}+|['\u2019]|\\{[^}]*}", "")
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9]+", " ")
                        .strip();
        final StringBuilder out = new StringBuilder();
        int words = 0;
        for (String word : plain.split(" ")) {
            if (words == MOST_WORDS || out.length() + word.length() >= LONGEST) {
                break;
            }
            out.append(out.isEmpty() ? "" : "_").append(word);
            ++words;
        }
        final String name = isGood(out.toString()) ? out.toString() : usual;
        String free = name;
        for (int i = 2; taken.contains(free); ++i) {
            free = name + "_" + i;
        }
        return free;
    }

    private Names() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
