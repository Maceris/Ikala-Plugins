package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.pack.TrustedPacks;
import com.ikalagaming.scripting.IkalaScriptCompiler;
import com.ikalagaming.scripting.ScriptManager;

import lombok.NonNull;
import lombok.experimental.UtilityClass;
import org.antlr.v4.runtime.CharStreams;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reads the scripts of packs, which do what files can't say. */
@UtilityClass
public class ScriptReader {

    /** The folder with scripts. */
    public static final String SCRIPTS_FOLDER = TrustedPacks.SCRIPTS_FOLDER;

    /** What the file of a script ends in. */
    public static final String EXTENSION = ".iks";

    /** What goes between the file of a script and where in it to start. */
    static final char LABEL = '#';

    /** What scripts call the game. */
    public static final String GAME = "game";

    /** Where a script has the game say something, with the ID of the message. */
    private static final Pattern SAYS =
            Pattern.compile("\\b" + GAME + "\\s*\\.\\s*say\\s*\\([^,()]*,\\s*\"([^\"]+)\"");

    /**
     * What scripts of packs can use besides the game, such as {@code Math}.
     *
     * @return The values by name.
     */
    public static Map<String, Object> globals() {
        return ScriptManager.globalsFor(null);
    }

    /**
     * Read all of them.
     *
     * @param packs The packs.
     * @param problems Told about whatever is wrong.
     * @return The programs by ID, where one that is no good is null.
     */
    static SortedMap<String, Script> read(@NonNull PackSet packs, @NonNull Problems problems) {
        final SortedMap<String, Script> out = new TreeMap<>();
        final Set<String> names = new HashSet<>(globals().keySet());
        names.add(GAME);
        PackFiles.list(packs, SCRIPTS_FOLDER, EXTENSION, problems)
                .forEach((id, file) -> out.put(id, compile(file, names, problems)));
        return out;
    }

    private static Script compile(
            @NonNull PackFile file, @NonNull Set<String> names, @NonNull Problems problems) {
        final String text;
        try {
            text = Files.readString(file.path());
        } catch (IOException e) {
            problems.add(file, "", ProblemKind.FILE_UNREADABLE, e.getMessage());
            return null;
        }
        final IkalaScriptCompiler.CompileResult result =
                IkalaScriptCompiler.compile(CharStreams.fromString(text), names);
        if (result.succeeded()) {
            return new Script(
                    file,
                    result.runtime().orElseThrow(),
                    SAYS.matcher(text)
                            .results()
                            .map(said -> PackIds.within(file.pack(), said.group(1)))
                            .collect(Collectors.toSet()));
        }
        result.errors()
                .forEach(
                        error ->
                                problems.add(
                                        file,
                                        error.location(),
                                        ProblemKind.SCRIPT_BAD,
                                        error.message()));
        return null;
    }
}
