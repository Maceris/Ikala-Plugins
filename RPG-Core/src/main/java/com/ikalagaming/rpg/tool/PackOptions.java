package com.ikalagaming.rpg.tool;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackLibrary;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * What programs that read packs are told on the command line: words, flags, and options with a
 * value. These are the same for all of them, and each can have more of its own:
 *
 * <pre>
 * --packs folder      looks for packs there instead of the usual places, can be repeated
 * --with pack         loads an expansion too, can be repeated
 * --language code     the language to use
 * </pre>
 */
@Getter
@RequiredArgsConstructor
public final class PackOptions {

    /** What isn't an option. */
    private final List<String> words = new ArrayList<>();

    /** The folders to look for packs in. */
    private final List<Path> folders = new ArrayList<>();

    /** Expansions to load too. */
    private final List<String> with = new ArrayList<>();

    /** The language to use. */
    private String language = PackLanguage.SOURCE;

    /** The flags that were given. */
    @Getter(AccessLevel.NONE)
    private final Set<String> given = new HashSet<>();

    /** The options without a value. */
    @NonNull private final Set<String> flags;

    /**
     * Reads options of the program's own, from their names and values. It says whether they make
     * sense, and can throw an {@link IllegalArgumentException} if they don't.
     */
    @NonNull private final BiPredicate<String, String> own;

    /**
     * Whether a flag was given.
     *
     * @param flag The flag, as it is written.
     * @return True if so.
     */
    public boolean has(@NonNull String flag) {
        return given.contains(flag);
    }

    /**
     * Read the arguments.
     *
     * @param args The arguments.
     * @return False if they make no sense.
     */
    public boolean read(@NonNull List<String> args) {
        for (int i = 0; i < args.size(); ++i) {
            final String arg = args.get(i);
            if (flags.contains(arg)) {
                given.add(arg);
            } else if (!arg.startsWith("-")) {
                words.add(arg);
            } else if (++i >= args.size() || !readOption(arg, args.get(i))) {
                return false;
            }
        }
        if (folders.isEmpty()) {
            folders.add(AppPaths.install().resolve(PackLibrary.FOLDER));
            folders.add(AppPaths.home().resolve(PackLibrary.FOLDER));
        }
        return true;
    }

    private boolean readOption(@NonNull String option, @NonNull String value) {
        try {
            switch (option) {
                case "--packs" -> folders.add(Path.of(value));
                case "--with" -> with.add(value);
                case "--language" -> language = value;
                default -> {
                    return own.test(option, value);
                }
            }
            return true;
        } catch (IllegalArgumentException e) {
            // A path or a number that isn't one
            return false;
        }
    }
}
