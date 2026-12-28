package com.ikalagaming.rpg.tool;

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
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Order;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;

/**
 * Lists and checks packs and draws their maps, from the game's {@code bin/packs}. It runs without
 * the game or its plugins:
 *
 * <pre>
 * packs list                       shows the packs there are
 * packs check                      checks them all
 * packs check tavern               checks one, and what it needs
 * packs card fantasy:dagger        shows what there is to tell about a thing
 * packs look tavern:taproom        shows what someone who comes to a map reads
 * packs draw tavern:taproom        draws a map to taproom.png
 * packs explain tavern:taproom "take the mug"    tells how that is understood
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

    /** Where to report. */
    private final PrintStream out;

    /** Where to report what is wrong. */
    private final PrintStream err;

    /** What was asked, options left out. */
    private final List<String> words = new ArrayList<>();

    /** The folders with packs. */
    private final List<Path> folders = new ArrayList<>();

    /** Expansions to load too. */
    private final List<String> with = new ArrayList<>();

    /** Where to draw to, or null for a name from the map. */
    private Path output;

    /** Pixels in a meter. */
    private int scale = USUAL_SCALE;

    /** The language to explain a text in. */
    private String language = PackLanguage.SOURCE;

    /** Whether warnings count as failing. */
    private boolean strict;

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
        return switch (tool.words.getFirst()) {
            case "list" -> tool.list();
            case "check" -> tool.check();
            case "explain" -> tool.explain();
            case "card" -> tool.card();
            case "look" -> tool.look();
            default -> tool.draw();
        };
    }

    /**
     * Read the arguments.
     *
     * @param args The arguments.
     * @return False if they make no sense.
     */
    private boolean read(@NonNull List<String> args) {
        for (int i = 0; i < args.size(); ++i) {
            final String arg = args.get(i);
            if ("--strict".equals(arg)) {
                strict = true;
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
        if (words.isEmpty()) {
            return false;
        }
        return switch (words.getFirst()) {
            case "list" -> words.size() == 1;
            case "check" -> true;
            case "explain" -> words.size() == 3 && words.get(1).indexOf(':') > 0;
            case "card", "look", "draw" -> words.size() == 2 && words.get(1).indexOf(':') > 0;
            default -> false;
        };
    }

    /**
     * Read an option with a value.
     *
     * @param option The option.
     * @param value The value.
     * @return False if they make no sense.
     */
    private boolean readOption(@NonNull String option, @NonNull String value) {
        try {
            switch (option) {
                case "--packs" -> folders.add(Path.of(value));
                case "--with" -> with.add(value);
                case "--language" -> language = value;
                case "-o" -> output = Path.of(value);
                case "--scale" -> scale = Integer.parseInt(value);
                default -> {
                    return false;
                }
            }
        } catch (InvalidPathException | NumberFormatException e) {
            return false;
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
        final PackLibrary library = PackLibrary.find(folders);
        if (library.packs().isEmpty() && library.problems().all().isEmpty()) {
            err.println(
                    RpgStrings.format(
                            "PACKS_NONE",
                            folders.stream()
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
        return errors > 0 || strict && warnings > 0 ? BAD : GOOD;
    }

    private void noMap(@NonNull LoadedPacks packs, @NonNull String id) {
        err.println(
                RpgStrings.format(
                        "PACKS_NO_MAP", id, References.suggestion(id, packs.maps().keySet())));
    }

    /**
     * Tell how a text is understood by someone who knows everything on a map.
     *
     * @return The exit code.
     */
    private int explain() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final String id = words.get(1);
        final List<String> ids = new ArrayList<>(with);
        ids.add(id.substring(0, id.indexOf(':')));
        try {
            final LoadedPacks packs = LoadedPacks.load(PackSet.resolve(library, ids));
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
                            words.get(2),
                            KnownWorld.ofMap(packs, id, Point.ZERO).with(Places.all(packs, id)),
                            List.of()));
            return GOOD;
        } catch (PackException e) {
            report(e.getProblems());
            return BAD;
        }
    }

    /**
     * Read the language that was asked for.
     *
     * @param packs The packs.
     * @return It, or null if it isn't any good, which is reported.
     */
    private PackLanguage language(@NonNull LoadedPacks packs) {
        final Problems problems = new Problems();
        final PackLanguage found = PackLanguage.read(packs, language, problems).orElse(null);
        report(problems.all());
        if (found == null) {
            err.println(
                    RpgStrings.format("PACKS_NO_LANGUAGE", PackLanguage.LANGUAGE_FILE, language));
        }
        return problems.errors().isEmpty() ? found : null;
    }

    /**
     * Show everything there is to tell about a kind of thing.
     *
     * @return The exit code.
     */
    private int card() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final String id = words.get(1);
        final List<String> ids = new ArrayList<>(with);
        ids.add(id.substring(0, id.indexOf(':')));
        try {
            final LoadedPacks packs = LoadedPacks.load(PackSet.resolve(library, ids));
            final Blueprint kind = packs.definitions().blueprints().get(id);
            if (kind == null || !kind.canBeMade()) {
                err.println(
                        RpgStrings.format(
                                "PACKS_NO_THING",
                                id,
                                References.suggestion(
                                        id, packs.definitions().blueprints().keySet())));
                return BAD;
            }
            final PackLanguage found = language(packs);
            if (found == null) {
                return BAD;
            }
            new Narration(packs, List.of(found)).card(id).plain().forEach(out::println);
            return GOOD;
        } catch (PackException e) {
            report(e.getProblems());
            return BAD;
        }
    }

    /**
     * Show what someone reads who comes to a map, for the first time and later.
     *
     * @return The exit code.
     */
    private int look() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final String id = words.get(1);
        final List<String> ids = new ArrayList<>(with);
        ids.add(id.substring(0, id.indexOf(':')));
        try {
            final LoadedPacks packs = LoadedPacks.load(PackSet.resolve(library, ids));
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
        } catch (PackException e) {
            report(e.getProblems());
            return BAD;
        }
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

    private int draw() {
        final PackLibrary library = find();
        if (library == null) {
            return BAD;
        }
        final String id = words.get(1);
        final List<String> ids = new ArrayList<>(with);
        ids.add(id.substring(0, id.indexOf(':')));
        try {
            // A map with mistakes in it is still worth seeing
            final Problems problems = new Problems();
            final LoadedPacks packs = LoadedPacks.read(PackSet.resolve(library, ids), problems);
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
        } catch (PackException e) {
            report(e.getProblems());
        } catch (IllegalArgumentException | IOException e) {
            err.println(e.getMessage());
        }
        return BAD;
    }
}
