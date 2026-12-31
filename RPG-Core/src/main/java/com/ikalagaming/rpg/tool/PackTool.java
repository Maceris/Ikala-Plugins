package com.ikalagaming.rpg.tool;

import com.ikalagaming.dialog.DialogText;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.RpgStrings;
import com.ikalagaming.rpg.check.PackChecker;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Places;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.rpg.talk.Talks;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Order;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;

/**
 * Lists and checks packs and draws their maps, from the game's {@code bin/packs}. It runs without
 * the game or its plugins:
 *
 * <pre>
 * packs list                       shows the packs there are
 * packs check                      checks them all
 * packs check test_world           checks one, and what it needs
 * packs card fantasy:dagger        shows what there is to tell about a thing
 * packs look test_world:hub        shows what someone who comes to a map reads
 * packs draw test_world:hub        draws a map to hub.png
 * packs talk test_world:nell       shows a conversation as one text
 * packs explain test_world:hub "take the mug"    tells how that is understood
 * </pre>
 */
public final class PackTool {

    /** Everything went well. */
    static final int GOOD = 0;

    /** Something is wrong with the packs. */
    static final int BAD = 1;

    /** The command makes no sense. */
    static final int USAGE = 2;

    /** What someone has to be to say something. */
    private static final String CREATURE = Relation.HELD_BY.getHolderTag();

    /** Pixels in a meter, unless told otherwise. */
    private static final int USUAL_SCALE = 90;

    /** The most pixels in a meter. */
    private static final int BIGGEST_SCALE = 1000;

    /** Counts warnings as errors. */
    private static final String STRICT = "--strict";

    /** Where to report. */
    private final PrintStream out;

    /** Where to report what is wrong. */
    private final PrintStream err;

    /** What was asked. */
    private final PackOptions options = new PackOptions(Set.of(STRICT), this::readOption);

    /** Where to draw to, or null for a name from the map. */
    private Path output;

    /** Pixels in a meter. */
    private int scale = USUAL_SCALE;

    /** Does something with the packs that a command needs. */
    @FunctionalInterface
    private interface Command {
        /**
         * Do it.
         *
         * @param packs The packs.
         * @return The exit code.
         * @throws PackException If they are broken.
         */
        int run(@NonNull PackSet packs) throws PackException;
    }

    private PackTool(@NonNull PrintStream out, @NonNull PrintStream err) {
        this.out = out;
        this.err = err;
    }

    /**
     * Run from the command line. Exits with 0 if all went well, 1 if something is wrong with the
     * packs, and 2 if the arguments make no sense.
     *
     * @param args The arguments, see the class description.
     */
    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        // Before anything logs, or the files end up wherever this is run
        if (System.getProperty(AppPaths.LOG_DIR_PROPERTY) == null) {
            System.setProperty(AppPaths.LOG_DIR_PROPERTY, AppPaths.logs().toString());
        }
        System.exit(run(List.of(args), System.out, System.err));
    }

    /**
     * Do what the arguments ask.
     *
     * @param args The arguments.
     * @param out Where to report.
     * @param err Where to report what is wrong.
     * @return The exit code.
     */
    static int run(@NonNull List<String> args, @NonNull PrintStream out, @NonNull PrintStream err) {
        final PackTool tool = new PackTool(out, err);
        if (!tool.read(args)) {
            err.println(RpgStrings.format("PACKS_USAGE"));
            return USAGE;
        }
        return switch (tool.options.getWords().getFirst()) {
            case "list" -> tool.list();
            case "check" -> tool.check();
            case "explain" -> tool.withPacks(tool::explain);
            case "card" -> tool.withPacks(tool::card);
            case "look" -> tool.withPacks(tool::look);
            case "talk" -> tool.withPacks(tool::talk);
            default -> tool.withPacks(tool::draw);
        };
    }

    /**
     * Read the arguments.
     *
     * @param args The arguments.
     * @return False if they make no sense.
     */
    private boolean read(@NonNull List<String> args) {
        if (!options.read(args) || options.getWords().isEmpty()) {
            return false;
        }
        final List<String> words = options.getWords();
        return switch (words.getFirst()) {
            case "list" -> words.size() == 1;
            case "check" -> true;
            case "explain" -> words.size() == 3 && hasPack(words.get(1));
            case "card", "look", "talk", "draw" -> words.size() == 2 && hasPack(words.get(1));
            default -> false;
        };
    }

    private static boolean hasPack(@NonNull String id) {
        return id.indexOf(PackIds.SEPARATOR) > 0;
    }

    /**
     * Read an option that only this has.
     *
     * @param option The option.
     * @param value The value.
     * @return False if they make no sense.
     */
    private boolean readOption(@NonNull String option, @NonNull String value) {
        switch (option) {
            case "-o" -> output = Path.of(value);
            case "--scale" -> scale = Integer.parseInt(value);
            default -> {
                return false;
            }
        }
        return scale > 0 && scale <= BIGGEST_SCALE;
    }

    /**
     * Report problems.
     *
     * @param problems The problems.
     */
    private void report(@NonNull Collection<Problem> problems) {
        problems.forEach(err::println);
    }

    /**
     * Find the packs.
     *
     * @return The packs, or null if there are none, which is reported.
     */
    private PackLibrary find() {
        final PackLibrary library = PackLibrary.find(options.getFolders());
        if (library.packs().isEmpty() && library.problems().all().isEmpty()) {
            err.println(
                    RpgStrings.format(
                            "PACKS_NONE",
                            options.getFolders().stream()
                                    .map(folder -> folder.toAbsolutePath().normalize().toString())
                                    .collect(Collectors.joining(", "))));
            return null;
        }
        return library;
    }

    private int list() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        library.packs()
                .values()
                .forEach(
                        pack ->
                                out.println(
                                        RpgStrings.format(
                                                "PACKS_LINE",
                                                pack.id(),
                                                pack.version(),
                                                pack.kind().key(),
                                                pack.folder())));
        report(library.problems().all());
        return library.problems().errors().isEmpty() ? GOOD : BAD;
    }

    private int check() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final List<String> words = options.getWords();
        final Collection<String> ids =
                words.size() > 1 ? words.subList(1, words.size()) : library.packs().keySet();
        final Problems problems = PackChecker.check(library, ids);
        report(problems.all());
        final int errors = problems.errors().size();
        final int warnings = problems.all().size() - errors;
        out.println(RpgStrings.format("PACKS_CHECKED", ids.size(), errors, warnings));
        if (errors > 0) {
            out.println(RpgStrings.format("PACKS_AGAIN"));
        }
        return errors > 0 || options.has(STRICT) && warnings > 0 ? BAD : GOOD;
    }

    /**
     * Do something with the pack that the second word starts with, and what it needs.
     *
     * @param command What to do.
     * @return The exit code.
     */
    private int withPacks(@NonNull Command command) {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final List<String> ids = new ArrayList<>(options.getWith());
        ids.add(PackIds.packOf(options.getWords().get(1)));
        try {
            return command.run(PackSet.resolve(library, ids));
        } catch (PackException e) {
            report(e.getProblems());
            return BAD;
        }
    }

    private void noMap(@NonNull LoadedPacks packs, @NonNull String id) {
        err.println(
                RpgStrings.format(
                        "PACKS_NO_MAP", id, References.suggestion(id, packs.maps().keySet())));
    }

    /**
     * Tell how a text is understood by someone who knows everything on a map.
     *
     * @param set The packs.
     * @return The exit code.
     * @throws PackException If they are broken.
     */
    private int explain(@NonNull PackSet set) throws PackException {
        final String id = options.getWords().get(1);
        final LoadedPacks packs = LoadedPacks.load(set);
        if (!packs.maps().containsKey(id)) {
            noMap(packs, id);
            return BAD;
        }
        final PackLanguage found = language(packs);
        if (found == null) {
            return BAD;
        }
        explain(
                found.explain(
                        options.getWords().get(2),
                        KnownWorld.ofMap(packs, id, Point.ZERO).with(Places.all(packs, id)),
                        List.of()));
        return GOOD;
    }

    /**
     * Read the language that was asked for.
     *
     * @param packs The packs.
     * @return It, or null if it isn't any good, which is reported.
     */
    private PackLanguage language(@NonNull LoadedPacks packs) {
        final Problems problems = new Problems();
        final PackLanguage found =
                PackLanguage.read(packs, options.getLanguage(), problems).orElse(null);
        report(problems.all());
        if (found == null) {
            err.println(
                    RpgStrings.format(
                            "PACKS_NO_LANGUAGE",
                            PackLanguage.LANGUAGE_FILE,
                            options.getLanguage()));
        }
        return problems.errors().isEmpty() ? found : null;
    }

    /**
     * Show everything there is to tell about a kind of thing.
     *
     * @param set The packs.
     * @return The exit code.
     * @throws PackException If they are broken.
     */
    private int card(@NonNull PackSet set) throws PackException {
        final String id = options.getWords().get(1);
        final LoadedPacks packs = LoadedPacks.load(set);
        final Blueprint kind = packs.definitions().blueprints().get(id);
        if (kind == null || !kind.canBeMade()) {
            err.println(
                    RpgStrings.format(
                            "PACKS_NO_THING",
                            id,
                            References.suggestion(id, packs.definitions().blueprints().keySet())));
            return BAD;
        }
        final PackLanguage found = language(packs);
        if (found == null) {
            return BAD;
        }
        new Narration(packs, List.of(found)).card(id).plain().forEach(out::println);
        return GOOD;
    }

    /**
     * Show what someone reads who comes to a map, for the first time and later.
     *
     * @param set The packs.
     * @return The exit code.
     * @throws PackException If they are broken.
     */
    private int look(@NonNull PackSet set) throws PackException {
        final String id = options.getWords().get(1);
        final LoadedPacks packs = LoadedPacks.load(set);
        if (!packs.maps().containsKey(id)) {
            noMap(packs, id);
            return BAD;
        }
        final PackLanguage found = language(packs);
        if (found == null) {
            return BAD;
        }
        final KnownWorld world = KnownWorld.ofMap(packs, id, Point.ZERO);
        final Known known =
                Known.of(
                        world.known().stream().map(world::view).toList(),
                        world.self() == null ? List.of() : List.of(world.self()));
        final Narration narration = new Narration(packs, List.of(found));
        out.println(RpgStrings.format("LOOK_FIRST", narration.arrive(id, known, List.of())));
        out.println(RpgStrings.format("LOOK_AGAIN", narration.arrive(id, known, List.of())));
        return GOOD;
    }

    /**
     * Show a conversation as one text.
     *
     * @param set The packs.
     * @return The exit code.
     */
    private int talk(@NonNull PackSet set) {
        final String id = options.getWords().get(1);
        final Problems problems = new Problems();
        final LoadedPacks packs = LoadedPacks.read(set, problems);
        final Talks talks = packs.talks();
        // One with mistakes in it is still worth reading
        final TalkWords words = TalkWords.read(packs, options.getLanguage(), problems);
        final TalkWords source = TalkWords.read(packs, PackLanguage.SOURCE, problems);
        report(problems.all());
        if (!talks.dialogs().containsKey(id)) {
            err.println(
                    RpgStrings.format(
                            "PACKS_NO_TALK",
                            id,
                            References.suggestion(id, talks.dialogs().keySet())));
            return BAD;
        }
        new DialogText<>(
                        talks.dialogs().get(id),
                        name -> {
                            final Words own = words.find(talks, id, name);
                            return own == null ? source.find(talks, id, name) : own;
                        },
                        Consequence::toString)
                .write()
                .forEach(out::println);
        return problems.errors().isEmpty() ? GOOD : BAD;
    }

    private void explain(@NonNull Explanation<ThingId> explanation) {
        out.println(RpgStrings.format("EXPLAIN_TEXT", explanation.text()));
        for (Explanation.Word word : explanation.words()) {
            out.println(RpgStrings.format("EXPLAIN_WORD", word.word(), word.at(), word.use()));
        }
        out.println(RpgStrings.format("EXPLAIN_READINGS"));
        if (explanation.readings().isEmpty()) {
            out.println(RpgStrings.format("EXPLAIN_NONE"));
        }
        for (Explanation.Reading<ThingId> reading : explanation.readings()) {
            out.println(
                    RpgStrings.format("EXPLAIN_READING", reading.cost(), text(reading.answer())));
        }
        if (explanation.isTied()) {
            out.println(RpgStrings.format("EXPLAIN_TIE"));
        }
        out.println(text(explanation.answer()));
    }

    private static String text(@NonNull Answer<ThingId> answer) {
        return switch (answer) {
            case Answer.Understood<ThingId> clear ->
                    RpgStrings.format(
                            "EXPLAIN_ORDERS",
                            clear.orders().stream()
                                    .map(Order::toString)
                                    .collect(Collectors.joining(", ")));
            case Answer.Unclear<ThingId> unclear ->
                    RpgStrings.format(
                            "EXPLAIN_UNCLEAR",
                            unclear.reason(),
                            unclear.role(),
                            unclear.action(),
                            unclear.words(),
                            unclear.options());
            case Answer.Unknown<ThingId> unknown ->
                    RpgStrings.format("EXPLAIN_UNKNOWN", unknown.words());
            case Answer.Senseless<ThingId> senseless -> RpgStrings.format("EXPLAIN_SENSELESS");
        };
    }

    private int draw(@NonNull PackSet set) {
        final String id = options.getWords().get(1);
        try {
            // A map with mistakes in it is still worth seeing
            final Problems problems = new Problems();
            final LoadedPacks packs = LoadedPacks.read(set, problems);
            report(problems.all());
            final GameMap map = packs.maps().get(id);
            if (map == null) {
                noMap(packs, id);
                return BAD;
            }
            final Path file =
                    output == null
                            ? Path.of(
                                    id.substring(Math.max(id.indexOf(':'), id.lastIndexOf('/')) + 1)
                                            + ".png")
                            : output;
            if (file.toAbsolutePath().getParent() != null) {
                Files.createDirectories(file.toAbsolutePath().getParent());
            }
            ImageIO.write(new MapDrawing(packs, map, scale).draw(), "png", file.toFile());
            out.println(RpgStrings.format("PACKS_DREW", id, file));
            return problems.errors().isEmpty() ? GOOD : BAD;
        } catch (IllegalArgumentException | IOException e) {
            err.println(e.getMessage());
        }
        return BAD;
    }
}
