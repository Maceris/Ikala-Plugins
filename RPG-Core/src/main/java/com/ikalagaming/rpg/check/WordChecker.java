package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Rule;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Checks the names, descriptions and remarks in packs' {@code lang} folders. English has to be
 * complete, since other languages fall back to it.
 */
@RequiredArgsConstructor
final class WordChecker {

    /** The file with what looking at something says. */
    private static final String DESCRIPTIONS_FILE = "descriptions.yml";

    /** The file with what to say about a state no description told. */
    private static final String REMARKS_FILE = "remarks.yml";

    /** The file with what rules say. */
    private static final String MESSAGES_FILE = "messages.yml";

    private static final String KEY_NOTE = "note";
    private static final String KEY_LINES = "lines";
    private static final String KEY_WHEN = "when";
    private static final String KEY_TEXT = "text";
    private static final String KEY_RANK = "rank";

    /** What goes before a blueprint or a thing's ID in descriptions. */
    private static final String THING_PREFIX = "thing.";

    /** What goes before a map's ID in descriptions. */
    private static final String MAP_PREFIX = "map.";

    /** The fact that something is true now and wasn't when last looked at. */
    private static final String NEW = "new:";

    /** The fact that something was true when last looked at and isn't now. */
    private static final String GONE = "gone:";

    /** Facts that are neither states nor about what is worn or held. */
    private static final Set<String> OTHER_FACTS = Set.of("again", "light!dark");

    /** Facts about what a creature has on it, alone or with a tag after a colon. */
    private static final Set<String> HAVING_FACTS = Set.of("wears", "holds");

    /** What to say about a state. */
    private static final Schema REMARK =
            Schema.of(
                    "a remark",
                    Field.integer(KEY_RANK, 0, 0, 1000, "How striking it is. Higher goes first"),
                    Field.textList(KEY_LINES, null, "Ways to say it").asRequired());

    /** A line that needs something to be true. */
    private static final Schema LINE =
            Schema.of(
                    "a line",
                    Field.textList(KEY_WHEN, null, "What has to be true, and is told by it"),
                    Field.text("if", null, "A formula that has to be true"),
                    Field.text(KEY_TEXT, null, "The line").asRequired());

    /** The packs. */
    private final LoadedPacks packs;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Every language packs have words in, or null for one without a grammar. */
    private final Map<String, PackLanguage> read = new TreeMap<>();

    /** Check every pack. */
    void check() {
        readLanguage(PackLanguage.SOURCE);
        final Set<String> remarked = new TreeSet<>();
        final Set<String> written = new TreeSet<>();
        for (PackManifest pack : packs.packs().packs()) {
            boolean hasSource = false;
            for (Path language : languages(pack)) {
                final String code = language.getFileName().toString();
                readLanguage(code);
                final boolean isSource = PackLanguage.SOURCE.equals(code);
                hasSource |= isSource;
                checkNames(pack, language, isSource);
                checkDescriptions(pack, language);
                final Set<String> messages = checkMessages(pack, language);
                final Set<String> found = checkRemarks(pack, language);
                if (isSource) {
                    remarked.addAll(found);
                    written.addAll(messages);
                }
            }
            if (!hasSource) {
                checkNames(pack, sourceLanguage(pack), true);
            }
        }
        checkStatesRemarked(remarked);
        for (ActionKind action : packs.rules().actions().values()) {
            action.messages().forEach(said -> checkSaid(action.file(), said, written));
        }
        for (Rule rule : packs.rules().rules()) {
            if (rule.outcome().say() != null) {
                checkSaid(rule.file(), rule.outcome().say(), written);
            }
        }
    }

    /**
     * Read a language the first time it comes up, and check that English can say every action.
     *
     * @param code The language.
     */
    private void readLanguage(@NonNull String code) {
        if (read.containsKey(code)) {
            return;
        }
        final int before = problems.errors().size();
        final PackLanguage language = PackLanguage.read(packs, code, problems).orElse(null);
        read.put(code, language);
        if (problems.errors().size() > before) {
            // What is missing may well be in what couldn't be read
            return;
        }
        final PackManifest first = packs.packs().packs().iterator().next();
        if (language == null) {
            problems.add(
                    first.file(
                            PackLanguage.folder(first, code).resolve(PackLanguage.LANGUAGE_FILE)),
                    "",
                    ProblemKind.LANGUAGE_MISSING,
                    PackLanguage.LANGUAGE_FILE);
        } else if (PackLanguage.SOURCE.equals(code)) {
            for (ActionKind action : packs.rules().actions().values()) {
                if (!language.canSay(action.id())) {
                    problems.add(
                            action.file(),
                            "",
                            ProblemKind.VERB_MISSING,
                            action.id(),
                            PackLanguage.VERBS_FILE);
                }
            }
        }
    }

    /**
     * Check that a message is written somewhere.
     *
     * @param file The file that says it.
     * @param message Its ID.
     * @param written The IDs of all messages.
     */
    private void checkSaid(
            @NonNull PackFile file, @NonNull String message, @NonNull Set<String> written) {
        if (!written.contains(message)) {
            problems.add(file, "say", ProblemKind.MESSAGE_MISSING, message);
        }
    }

    /**
     * Check what rules say in a language.
     *
     * @param pack The pack.
     * @param language The language's folder.
     * @return The IDs of the messages.
     */
    private Set<String> checkMessages(@NonNull PackManifest pack, @NonNull Path language) {
        final Path path = language.resolve(MESSAGES_FILE);
        if (!Files.isRegularFile(path)) {
            return Set.of();
        }
        final Set<String> said = new TreeSet<>();
        for (ActionKind action : packs.rules().actions().values()) {
            said.addAll(action.messages());
        }
        packs.rules().rules().forEach(rule -> said.add(String.valueOf(rule.outcome().say())));
        final Set<String> out = new TreeSet<>();
        final PackFile file = pack.file(path);
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (message, raw) -> {
                            final String id = pack.id() + ":" + message;
                            out.add(id);
                            if (!said.contains(id)) {
                                problems.add(
                                        file,
                                        message,
                                        ProblemKind.MESSAGE_UNUSED,
                                        References.suggestion(message, own(pack, said)));
                            }
                            if (fields(file, message, raw) instanceof Map<String, Object> fields) {
                                checkPool(file, message, fields, List.of());
                            }
                        });
        return out;
    }

    /**
     * The folder with a pack's English.
     *
     * @param pack The pack.
     * @return The folder, which may not exist.
     */
    private static Path sourceLanguage(@NonNull PackManifest pack) {
        return PackLanguage.folder(pack, PackLanguage.SOURCE);
    }

    /**
     * The languages a pack has.
     *
     * @param pack The pack.
     * @return Their folders, sorted by name.
     */
    private List<Path> languages(@NonNull PackManifest pack) {
        final Path folder = pack.folder().resolve(PackLanguage.FOLDER);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            problems.add(pack.file(folder), "", ProblemKind.FILE_UNREADABLE, e.getMessage());
            return List.of();
        }
    }

    /**
     * What is in a pack, without the pack in front.
     *
     * @param pack The pack.
     * @param ids IDs from every pack.
     * @return The pack's own.
     */
    private static Set<String> own(@NonNull PackManifest pack, @NonNull Collection<String> ids) {
        final Set<String> out = new TreeSet<>();
        final String prefix = pack.id() + ":";
        for (String id : ids) {
            if (id.startsWith(prefix)) {
                out.add(id.substring(prefix.length()));
            }
        }
        return out;
    }

    /**
     * Check a pack's names in a language.
     *
     * @param pack The pack.
     * @param language The language's folder.
     * @param complete Whether everything has to have a name.
     */
    private void checkNames(@NonNull PackManifest pack, @NonNull Path language, boolean complete) {
        final Path path = language.resolve(PackLanguage.NAMES_FILE);
        final PackFile file = pack.file(path);
        final PackLanguage words = read.get(language.getFileName().toString());
        if (words == null) {
            // Nobody knows what a name can say
            return;
        }
        final Map<String, Object> given =
                Files.isRegularFile(path)
                        ? PackYaml.read(file, PackLanguage.names(words.getNameFields()), problems)
                                .map(Schema.Values::given)
                                .orElse(null)
                        : Map.of();
        if (given == null) {
            return;
        }
        if (complete && !given.containsKey(PackLanguage.KEY_PACK)) {
            missing(pack, file, PackLanguage.KEY_PACK, "", pack.id());
        }
        compare(
                pack,
                file,
                PackLanguage.KEY_MAPS,
                given,
                own(pack, packs.maps().keySet()),
                complete);
        final Map<String, Blueprint> blueprints = packs.definitions().blueprints();
        compare(
                pack,
                file,
                PackLanguage.KEY_THINGS,
                given,
                own(
                        pack,
                        blueprints.values().stream()
                                .filter(blueprint -> !blueprint.isAbstract())
                                .map(Blueprint::id)
                                .toList()),
                complete);
        final Map<?, ?> areas = part(given, PackLanguage.KEY_AREAS);
        for (String map : own(pack, packs.maps().keySet())) {
            compare(
                    pack,
                    file,
                    map,
                    PackLanguage.KEY_AREAS + ".",
                    areas,
                    packs.maps().get(pack.id() + ":" + map).areas().keySet(),
                    complete);
        }
        unused(file, PackLanguage.KEY_AREAS, areas, own(pack, packs.maps().keySet()));
        final Map<?, ?> onMaps = part(given, PackLanguage.KEY_ON_MAPS);
        unused(file, PackLanguage.KEY_ON_MAPS, onMaps, own(pack, packs.maps().keySet()));
        onMaps.forEach(
                (map, names) -> {
                    final GameMap found = packs.maps().get(pack.id() + ":" + map);
                    if (found != null && names instanceof Map<?, ?> things) {
                        unused(
                                file,
                                PackLanguage.KEY_ON_MAPS + "." + map,
                                things,
                                found.things().keySet());
                    }
                });
    }

    /**
     * An object in another that may be missing.
     *
     * @param given The other object.
     * @param key What it is called.
     * @return The object, empty if it is missing.
     */
    private static Map<?, ?> part(@NonNull Map<?, ?> given, @NonNull String key) {
        return given.get(key) instanceof Map<?, ?> part ? part : Map.of();
    }

    private void compare(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull Map<?, ?> given,
            @NonNull Collection<String> there,
            boolean complete) {
        compare(pack, file, key, "", given, there, complete);
    }

    /**
     * Compare names with what there is to name.
     *
     * @param pack The pack.
     * @param file The names' file.
     * @param key The field the names are in.
     * @param prefix What the field itself is in, for messages.
     * @param given The object the field is in.
     * @param there What there is.
     * @param complete Whether all of it has to have a name.
     */
    private void compare(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull String prefix,
            @NonNull Map<?, ?> given,
            @NonNull Collection<String> there,
            boolean complete) {
        final Map<?, ?> names = part(given, key);
        unused(file, prefix + key, names, there);
        if (complete) {
            for (String id : there) {
                if (!names.containsKey(id)) {
                    missing(pack, file, prefix + key, "." + id, id);
                }
            }
        }
    }

    private void missing(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull String rest,
            @NonNull String id) {
        problems.add(
                file,
                key + rest,
                ProblemKind.NAME_MISSING,
                id,
                key,
                pack.folder().relativize(file.path()).toString().replace('\\', '/'));
    }

    /**
     * Note names of things that aren't there.
     *
     * @param file The names' file.
     * @param field The field they are in.
     * @param names The names.
     * @param there What there is.
     */
    private void unused(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<?, ?> names,
            @NonNull Collection<String> there) {
        for (Object name : names.keySet()) {
            final String id = String.valueOf(name);
            if (!there.contains(id)) {
                problems.add(
                        file,
                        field + "." + id,
                        ProblemKind.NAME_UNUSED,
                        id,
                        References.suggestion(id, there));
            }
        }
    }

    /**
     * Check a pack's remarks in a language.
     *
     * @param pack The pack.
     * @param language The language's folder.
     * @return The facts it has remarks for.
     */
    private Set<String> checkRemarks(@NonNull PackManifest pack, @NonNull Path language) {
        final Path path = language.resolve(REMARKS_FILE);
        if (!Files.isRegularFile(path)) {
            return Set.of();
        }
        final PackFile file = pack.file(path);
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        root.forEach(
                (fact, raw) -> {
                    checkFact(file, fact, fact);
                    if (fields(file, fact, raw) instanceof Map<String, Object> remark
                            && PackYaml.values(file, fact + ".", remark, REMARK, problems)
                                    .texts(KEY_LINES)
                                    .isEmpty()
                            && remark.containsKey(KEY_LINES)) {
                        problems.add(file, fact, ProblemKind.POOL_NO_DEFAULT);
                    }
                });
        return root.keySet();
    }

    /**
     * What an entry of a file holds.
     *
     * @param file The file.
     * @param field The entry.
     * @param raw What it is.
     * @return Its fields, or null if it has none, which is noted.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> fields(@NonNull PackFile file, @NonNull String field, Object raw) {
        if (raw instanceof Map<?, ?>) {
            return (Map<String, Object>) raw;
        }
        problems.add(file, field, ProblemKind.FILE_NOT_FIELDS);
        return null;
    }

    /**
     * Check that there is something to say about every state, other than the usual ones.
     *
     * @param remarked The facts there are remarks for.
     */
    private void checkStatesRemarked(@NonNull Set<String> remarked) {
        final PackManifest first = packs.packs().packs().iterator().next();
        final PackFile file = first.file(sourceLanguage(first).resolve(REMARKS_FILE));
        for (StateGroup group : packs.definitions().states().values()) {
            for (String value : group.states()) {
                final String state = new State(group.name(), value).toString();
                if (!state.equals(group.first().toString()) && !remarked.contains(state)) {
                    problems.add(file, state, ProblemKind.REMARK_MISSING, state);
                }
            }
        }
    }

    /**
     * Check a pack's descriptions in a language.
     *
     * @param pack The pack.
     * @param language The language's folder.
     */
    private void checkDescriptions(@NonNull PackManifest pack, @NonNull Path language) {
        final Path path = language.resolve(DESCRIPTIONS_FILE);
        if (!Files.isRegularFile(path)) {
            return;
        }
        final PackFile file = pack.file(path);
        final SortedMap<String, List<Blueprint>> known = described(pack);
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (pool, raw) -> {
                            if (!known.containsKey(pool)) {
                                problems.add(
                                        file,
                                        pool,
                                        ProblemKind.POOL_UNUSED,
                                        References.suggestion(pool, known.keySet()));
                            }
                            if (fields(file, pool, raw) instanceof Map<String, Object> fields) {
                                checkPool(file, pool, fields, known.getOrDefault(pool, List.of()));
                            }
                        });
    }

    /**
     * Everything a pack can describe.
     *
     * @param pack The pack.
     * @return By what its pool is called, the kinds of things that could be, which is none for a
     *     map.
     */
    private SortedMap<String, List<Blueprint>> described(@NonNull PackManifest pack) {
        final SortedMap<String, List<Blueprint>> out = new TreeMap<>();
        for (Blueprint blueprint : packs.definitions().blueprints().values()) {
            final String id = blueprint.id();
            if (packs.packs().mayUse(pack.id(), id.substring(0, id.indexOf(':')))) {
                out.computeIfAbsent(
                                THING_PREFIX + id.substring(id.indexOf(':') + 1),
                                key -> new ArrayList<>())
                        .add(blueprint);
            }
        }
        for (String id : own(pack, packs.maps().keySet())) {
            out.computeIfAbsent(MAP_PREFIX + id, key -> new ArrayList<>());
            for (MapThing thing : packs.maps().get(pack.id() + ":" + id).things().values()) {
                out.computeIfAbsent(THING_PREFIX + thing.id(), key -> new ArrayList<>())
                        .add(packs.blueprint(thing.blueprint()));
            }
        }
        return out;
    }

    /**
     * Check a pool of lines.
     *
     * @param file The file it is in.
     * @param pool What it is called.
     * @param fields What it holds.
     * @param things The kinds of things it could be about, or none if it is about a map.
     */
    private void checkPool(
            @NonNull PackFile file,
            @NonNull String pool,
            @NonNull Map<String, Object> fields,
            @NonNull List<Blueprint> things) {
        for (String key : fields.keySet()) {
            if (!KEY_NOTE.equals(key) && !KEY_LINES.equals(key)) {
                problems.add(
                        file,
                        pool + "." + key,
                        ProblemKind.FIELD_UNKNOWN,
                        KEY_NOTE + ", " + KEY_LINES);
            }
        }
        if (!(fields.get(KEY_NOTE) instanceof String)) {
            problems.add(file, pool, ProblemKind.POOL_NO_NOTE);
        }
        boolean always = false;
        if (fields.get(KEY_LINES) instanceof List<?> lines) {
            for (int i = 0; i < lines.size(); ++i) {
                always |= checkLine(file, pool + ".lines[" + i + "]", lines.get(i), things);
            }
        }
        if (!always) {
            problems.add(file, pool, ProblemKind.POOL_NO_DEFAULT);
        }
    }

    /**
     * Check a line.
     *
     * @param file The file it is in.
     * @param field Which line it is.
     * @param raw What it says.
     * @param things The kinds of things it could be about.
     * @return True if it always fits.
     */
    @SuppressWarnings("unchecked")
    private boolean checkLine(
            @NonNull PackFile file,
            @NonNull String field,
            Object raw,
            @NonNull List<Blueprint> things) {
        if (raw instanceof String) {
            return true;
        }
        if (!(raw instanceof Map<?, ?>)) {
            problems.add(file, field, ProblemKind.LINE_BAD);
            return false;
        }
        final Schema.Values line =
                PackYaml.values(file, field + ".", (Map<String, Object>) raw, LINE, problems);
        final List<String> facts = line.texts(KEY_WHEN);
        boolean good = true;
        for (String fact : facts) {
            good &= checkFact(file, field + "." + KEY_WHEN, fact);
        }
        if (good) {
            checkPossible(file, field, facts, things);
        }
        return facts.isEmpty() && line.text("if") == null;
    }

    /**
     * Check that a fact is one things can have.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param fact The fact.
     * @return True if it is.
     */
    private boolean checkFact(@NonNull PackFile file, @NonNull String field, @NonNull String fact) {
        final String plain = plain(fact);
        final int colon = plain.indexOf(':');
        final boolean known =
                OTHER_FACTS.contains(plain)
                        || HAVING_FACTS.contains(colon < 0 ? plain : plain.substring(0, colon))
                                && (colon < 0
                                        || packs.definitions()
                                                .tags()
                                                .containsKey(plain.substring(colon + 1)))
                        || State.parse(plain).filter(packs.definitions()::has).isPresent();
        if (!known) {
            problems.add(file, field, ProblemKind.FACT_UNKNOWN, fact);
        }
        return known;
    }

    /**
     * A fact without whether it just became true.
     *
     * @param fact The fact.
     * @return What it is about.
     */
    private static String plain(@NonNull String fact) {
        if (fact.startsWith(NEW)) {
            return fact.substring(NEW.length());
        }
        return fact.startsWith(GONE) ? fact.substring(GONE.length()) : fact;
    }

    /**
     * Check that everything a line needs can be true at once.
     *
     * @param file The file it is in.
     * @param field Which line it is.
     * @param facts What it needs, all of them known.
     * @param things The kinds of things it could be about.
     */
    private void checkPossible(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull List<String> facts,
            @NonNull List<Blueprint> things) {
        for (int i = 0; i < facts.size(); ++i) {
            final String fact = facts.get(i);
            final State state =
                    OTHER_FACTS.contains(plain(fact))
                            ? null
                            : State.parse(plain(fact)).orElse(null);
            for (String other : facts.subList(0, i)) {
                final boolean opposite =
                        plain(fact).equals(plain(other))
                                && fact.startsWith(GONE) != other.startsWith(GONE);
                final State otherState = State.parse(plain(other)).orElse(null);
                final boolean both =
                        state != null
                                && otherState != null
                                && !fact.startsWith(GONE)
                                && !other.startsWith(GONE)
                                && state.group().equals(otherState.group())
                                && !state.equals(otherState);
                if (opposite || both) {
                    problems.add(file, field, ProblemKind.LINE_NEVER, other, fact);
                }
            }
            if (state != null
                    && !things.isEmpty()
                    && things.stream()
                            .noneMatch(packs.definitions().states().get(state.group())::isFor)) {
                problems.add(file, field, ProblemKind.LINE_NOT_FOR, things.getFirst().id(), state);
            }
        }
    }
}
