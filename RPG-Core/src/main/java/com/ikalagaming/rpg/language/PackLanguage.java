package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Action;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Language;
import com.ikalagaming.textcommand.LanguageReader;
import com.ikalagaming.textcommand.Parser;
import com.ikalagaming.textcommand.Reply;
import com.ikalagaming.textcommand.Wording;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;

/** One language, with the words of every pack that is loaded. It never changes. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class PackLanguage {

    /** The folder with a folder for each language. */
    public static final String FOLDER = "lang";

    /** The language that has to be complete. */
    public static final String SOURCE = "en";

    /** The file with a language's grammar. The last pack that has one decides. */
    public static final String LANGUAGE_FILE = "language.yml";

    /** The file with ways to say each action. */
    public static final String VERBS_FILE = "verbs.yml";

    /** The file with ways to say what isn't an action of the rules, see {@link GameCommand}. */
    public static final String COMMANDS_FILE = "commands.yml";

    /** The file with words for states, materials and tags. */
    public static final String WORDS_FILE = "words.yml";

    /** The file with what things are called. */
    public static final String NAMES_FILE = "names.yml";

    /** In the names, the pack itself. */
    public static final String KEY_PACK = "pack";

    /** In the names, the pack's maps. */
    public static final String KEY_MAPS = "maps";

    /** In the names, the areas of each map. */
    public static final String KEY_AREAS = "areas";

    /** In the names, the kinds of things a pack has. */
    public static final String KEY_THINGS = "things";

    /** In the names, single things by the map they are on. */
    public static final String KEY_ON_MAPS = "on_maps";

    /** In a name, what those who know someone call them. */
    static final String KEY_PROPER_NAME = "proper_name";

    private static final String KEY_STATES = "states";
    private static final String KEY_MATERIALS = "materials";
    private static final String KEY_TAGS = "tags";
    private static final String KEY_WORDS = "words";
    private static final String KEY_CALLED = "called";

    /** What goes before the ID of a kind of thing where words say what they are about. */
    static final String KIND = "kind ";

    /** What goes before the ID of a single thing. */
    static final String THING = "thing ";

    /** What goes before an area, written as {@link Places} does. */
    static final String AREA = "area ";

    /** What goes before the ID of a map. */
    static final String MAP = "map ";

    /** What goes before all that when it is what only those who know someone call them. */
    static final String PROPER = "proper ";

    /** What goes before a state. */
    static final String STATE = "state ";

    /** What goes before a material. */
    static final String MATERIAL = "material ";

    /** What goes before a tag. */
    static final String TAG = "tag ";

    /** What names can say about themselves in this language. */
    @Getter private final List<Field> nameFields;

    /** The words. */
    private final Language language;

    /** What the packs say. */
    @Getter(AccessLevel.PACKAGE)
    private final Sayings sayings;

    /** How the language puts together what it says, for checking lines. */
    @Getter private final Wording wording;

    /**
     * The names each pack gives, by its ID, as its file has them. A pack without such a file isn't
     * in it, nor is one whose file can't be read.
     */
    @Getter private final Map<String, Map<String, Object>> givenNames;

    /**
     * Where a pack has a file of a language.
     *
     * @param code The language, such as {@code en}.
     * @param name What the file is called.
     * @return Its path in the pack.
     */
    public static String path(@NonNull String code, @NonNull String name) {
        return FOLDER + "/" + code + "/" + name;
    }

    /**
     * What players call a pack, without loading it.
     *
     * @param pack The pack.
     * @param code The language to use if the pack has it.
     * @return The name, or the pack's ID if it has none.
     */
    public static String nameOf(@NonNull PackManifest pack, @NonNull String code) {
        return pack.find(path(code, NAMES_FILE))
                .or(() -> pack.find(path(SOURCE, NAMES_FILE)))
                .flatMap(file -> PackYaml.read(file, new Problems()))
                .map(names -> names.get(KEY_PACK))
                .filter(Map.class::isInstance)
                .map(names -> ((Map<?, ?>) names).get("name"))
                .map(String::valueOf)
                .orElse(pack.id());
    }

    /**
     * Read a language.
     *
     * @param packs The packs.
     * @param code The language, such as {@code en}.
     * @param problems Told about whatever is wrong.
     * @return What is good, or empty if no pack has the grammar.
     */
    public static Optional<PackLanguage> read(
            @NonNull LoadedPacks packs, @NonNull String code, @NonNull Problems problems) {
        final List<PackFile> grammars = packs.packs().files(path(code, LANGUAGE_FILE));
        if (grammars.isEmpty()) {
            return Optional.empty();
        }
        final PackFile file = grammars.getLast();
        return PackYaml.read(file, LanguageReader.GRAMMAR, problems)
                .filter(values -> values.errors().isEmpty())
                .map(values -> new Reading(packs, code, problems, file, values).read());
    }

    /** Reads the words of every pack. */
    private static final class Reading {
        private final LoadedPacks packs;
        private final String code;
        private final Problems problems;
        private final References references;
        private final LanguageReader reader;

        /**
         * What things are called, by {@link #KIND} or {@link #THING} and their ID. A later pack's
         * name takes the place of an earlier one, so that only the new one is understood.
         */
        private final Map<String, Named> names = new LinkedHashMap<>();

        /** What each pack's file with names holds, by the pack's ID. */
        private final Map<String, Map<String, Object>> given = new HashMap<>();

        /**
         * A name.
         *
         * @param file The file it is in.
         * @param field Where in the file.
         * @param name What it says about itself.
         */
        private record Named(
                @NonNull PackFile file, @NonNull String field, @NonNull Map<String, Object> name) {}

        private Reading(
                LoadedPacks packs,
                String code,
                Problems problems,
                PackFile grammar,
                Schema.Values values) {
            this.packs = packs;
            this.code = code;
            this.problems = problems;
            references = new References(packs.packs(), problems);
            reader =
                    new LanguageReader(
                            values,
                            (field, message) ->
                                    problems.add(
                                            grammar, field, ProblemKind.LANGUAGE_BAD, message));
        }

        private PackLanguage read() {
            for (PackManifest pack : packs.packs().packs()) {
                pack.find(path(code, VERBS_FILE)).ifPresent(this::readVerbs);
                pack.find(path(code, COMMANDS_FILE)).ifPresent(this::readCommands);
                pack.find(path(code, WORDS_FILE)).ifPresent(this::readWords);
                pack.find(path(code, NAMES_FILE)).ifPresent(this::readNames);
            }
            names.forEach(this::noun);
            nameTheRest();
            final Map<String, Map<String, Object>> said = new HashMap<>();
            names.forEach((key, named) -> said.put(key, named.name()));
            return new PackLanguage(
                    reader.nameFields(),
                    reader.build(),
                    new Sayings(packs, code, reader.nameFields(), said, reader.wording()),
                    reader.wording(),
                    given);
        }

        private void noun(@NonNull String key, @NonNull Named named) {
            noun(key, named, teller(named.file()));
        }

        private void noun(
                @NonNull String key,
                @NonNull Named named,
                @NonNull BiConsumer<String, String> told) {
            reader.tellAbout(told);
            reader.noun(key, named.field(), named.name());
            if (named.name().get(KEY_PROPER_NAME) instanceof String proper) {
                final Map<String, Object> about = reader.wording().renamed(named.name(), proper);
                about.remove(LanguageReader.KEY_ALSO);
                reader.noun(PROPER + key, named.field() + "." + KEY_PROPER_NAME, about);
            }
        }

        /** Call kinds of things without a name of their own the same as what they build on. */
        private void nameTheRest() {
            final Map<String, Blueprint> kinds = packs.definitions().blueprints();
            for (Blueprint kind : kinds.values()) {
                Blueprint named = kind;
                while (named != null && !names.containsKey(KIND + named.id())) {
                    named = named.parent() == null ? null : kinds.get(named.parent());
                }
                if (named != null && named != kind) {
                    // What is wrong with the name was told where it is given
                    noun(KIND + kind.id(), names.get(KIND + named.id()), (field, message) -> {});
                }
            }
        }

        private void tellAbout(@NonNull PackFile file) {
            reader.tellAbout(teller(file));
        }

        private BiConsumer<String, String> teller(@NonNull PackFile file) {
            return (field, message) -> problems.add(file, field, ProblemKind.LANGUAGE_BAD, message);
        }

        private void readVerbs(@NonNull PackFile file) {
            tellAbout(file);
            PackYaml.read(file, problems)
                    .orElse(Map.of())
                    .forEach(
                            (key, ways) -> {
                                final Map<String, ActionKind> actions = packs.rules().actions();
                                final String id = PackIds.within(file.pack(), key);
                                if (!references.check(file, key, id, actions.keySet(), "actions")) {
                                    return;
                                }
                                readWays(file, action(actions.get(id)), key, ways);
                            });
        }

        private void readWays(
                @NonNull PackFile file, @NonNull Action action, @NonNull String key, Object ways) {
            final Schema.Values values =
                    PackYaml.values(
                            file,
                            "",
                            Map.of(key, ways),
                            Schema.of("verbs", LanguageReader.verbsField(key)),
                            problems);
            if (values.errors().isEmpty()) {
                reader.verbs(action, key, values.get(key));
            }
        }

        private void readCommands(@NonNull PackFile file) {
            tellAbout(file);
            PackYaml.read(file, problems)
                    .orElse(Map.of())
                    .forEach(
                            (key, ways) ->
                                    GameCommand.of(key)
                                            .ifPresentOrElse(
                                                    command ->
                                                            readWays(
                                                                    file,
                                                                    command.action(),
                                                                    key,
                                                                    ways),
                                                    () ->
                                                            problems.add(
                                                                    file,
                                                                    key,
                                                                    ProblemKind.FIELD_UNKNOWN,
                                                                    GameCommand.ids())));
        }

        private void readWords(@NonNull PackFile file) {
            tellAbout(file);
            final Schema words =
                    Schema.of(
                            "words",
                            LanguageReader.ADJECTIVES,
                            LanguageReader.nounsField(KEY_CALLED, reader.nameFields()));
            final Schema all =
                    Schema.of(
                            "the words",
                            section(KEY_STATES, words),
                            section(KEY_MATERIALS, words),
                            section(KEY_TAGS, words));
            final Schema.Values values = PackYaml.read(file, all, problems).orElse(null);
            if (values == null) {
                return;
            }
            final Definitions definitions = packs.definitions();
            final Set<String> states = new TreeSet<>();
            for (StateGroup group : definitions.states().values()) {
                for (String value : group.states()) {
                    states.add(new State(group.name(), value).toString());
                }
            }
            final Map<?, ?> given = values.given();
            section(file, given, KEY_STATES, STATE, states);
            section(file, given, KEY_MATERIALS, MATERIAL, definitions.materials().getNames());
            section(file, given, KEY_TAGS, TAG, definitions.tags().getNames());
        }

        private static Field section(@NonNull String key, @NonNull Schema words) {
            return Field.map(key, Field.object("entry", words, "Its words"), "Words for each");
        }

        /**
         * Read the words for one kind of quality.
         *
         * @param file The file.
         * @param all What is in it.
         * @param section The kind.
         * @param prefix What goes before it where words say what they are about.
         * @param known Every one there is.
         */
        private void section(
                @NonNull PackFile file,
                @NonNull Map<?, ?> all,
                @NonNull String section,
                @NonNull String prefix,
                @NonNull Collection<String> known) {
            each(
                    all.get(section),
                    (name, words) -> {
                        final String field = section + "." + name;
                        if (known.contains(name)) {
                            reader.adjective(
                                    prefix + name, field + "." + KEY_WORDS, words.get(KEY_WORDS));
                            reader.nouns(prefix + name, field, words.get(KEY_CALLED));
                            return;
                        }
                        switch (section) {
                            case KEY_STATES ->
                                    problems.add(
                                            file,
                                            field,
                                            ProblemKind.STATE_UNKNOWN,
                                            name,
                                            String.join(", ", known));
                            case KEY_MATERIALS ->
                                    problems.add(
                                            file,
                                            field,
                                            ProblemKind.MATERIAL_UNKNOWN,
                                            name,
                                            References.suggestion(name, known));
                            default ->
                                    problems.add(
                                            file,
                                            field,
                                            ProblemKind.TAG_UNKNOWN,
                                            name,
                                            References.suggestion(name, known));
                        }
                    });
        }

        /**
         * Read what things are called, the pack's own and those of packs it needs. That all of them
         * exist is up to the pack check.
         *
         * @param file The file.
         */
        private void readNames(@NonNull PackFile file) {
            final Map<String, Object> all =
                    PackYaml.read(file, names(reader.nameFields()), problems)
                            .map(Schema.Values::given)
                            .orElse(null);
            if (all == null) {
                return;
            }
            given.put(file.pack(), all);
            final String own = file.pack() + PackIds.SEPARATOR;
            each(
                    all.get(KEY_THINGS),
                    (id, name) ->
                            Sayings.described(packs, file.pack(), id)
                                    .forEach(
                                            kind ->
                                                    names.put(
                                                            KIND + kind.id(),
                                                            new Named(
                                                                    file,
                                                                    KEY_THINGS + "." + id,
                                                                    name))));
            each(
                    all.get(KEY_MAPS),
                    (id, name) ->
                            names.put(MAP + own + id, new Named(file, KEY_MAPS + "." + id, name)));
            each(
                    all.get(KEY_AREAS),
                    (map, areas) ->
                            each(
                                    areas,
                                    (id, name) ->
                                            names.put(
                                                    AREA + Places.area(own + map, id),
                                                    new Named(
                                                            file,
                                                            KEY_AREAS + "." + map + "." + id,
                                                            name))));
            each(
                    all.get(KEY_ON_MAPS),
                    (map, things) ->
                            each(
                                    things,
                                    (id, name) ->
                                            names.put(
                                                    THING + new ThingId(own + map, id),
                                                    new Named(
                                                            file,
                                                            KEY_ON_MAPS + "." + map + "." + id,
                                                            name))));
        }

        @SuppressWarnings("unchecked")
        private static void each(Object given, BiConsumer<String, Map<String, Object>> action) {
            if (given instanceof Map<?, ?> all) {
                all.forEach(
                        (key, value) -> action.accept((String) key, (Map<String, Object>) value));
            }
        }

        /**
         * An action the way it is said.
         *
         * @param action The action.
         * @return Its roles that can be said.
         */
        private static Action action(@NonNull ActionKind action) {
            final List<Action.Role> roles = new ArrayList<>();
            action.said()
                    .forEach(
                            (role, part) ->
                                    roles.add(
                                            new Action.Role(
                                                    role,
                                                    part,
                                                    Rules.PATIENT.equals(role)
                                                            || action.instrument() != null)));
            return new Action(action.id(), roles);
        }
    }

    /**
     * What a file with names can hold.
     *
     * @param more What the language has names say about themselves.
     * @return The schema.
     */
    private static Schema names(@NonNull List<Field> more) {
        final List<Field> all = new ArrayList<>(more);
        all.add(Field.text(KEY_PROPER_NAME, null, "What those who know them call them"));
        final Schema name = LanguageReader.nameSchema(all);
        final Field entry = Field.object("entry", name, "What it is called");
        return Schema.of(
                "the names",
                Field.object(KEY_PACK, name, "The pack"),
                Field.map(KEY_MAPS, entry, "The maps"),
                Field.map(KEY_AREAS, Field.map("map", entry, "Its areas"), "The areas of each map"),
                Field.map(KEY_THINGS, entry, "The kinds of things"),
                Field.map(
                        KEY_ON_MAPS,
                        Field.map("map", entry, "Its things"),
                        "Things on each map with other names"));
    }

    /**
     * Whether there is a way to say an action.
     *
     * @param action Its ID.
     * @return True if there is.
     */
    public boolean canSay(@NonNull String action) {
        return language.canSay(action);
    }

    /**
     * Understand what someone typed.
     *
     * @param text The text.
     * @param world What they know.
     * @param mentioned What "it" could mean, from the last answer that was understood.
     * @return What they want done, which {@link KnownWorld#steps} turns into steps.
     */
    public Answer<ThingId> understand(
            @NonNull String text,
            @NonNull KnownWorld world,
            @NonNull List<List<ThingId>> mentioned) {
        return understand(text, world, mentioned, List.of());
    }

    /**
     * Understand what someone typed again, after asking about what wasn't clear.
     *
     * @param text The text.
     * @param world What they know.
     * @param mentioned What "it" could mean, the same as before.
     * @param replies What they said to each question so far.
     * @return What they want done. There can be another question.
     */
    public Answer<ThingId> understand(
            @NonNull String text,
            @NonNull KnownWorld world,
            @NonNull List<List<ThingId>> mentioned,
            @NonNull List<Reply<ThingId>> replies) {
        final Set<ThingId> known = Set.copyOf(world.known());
        return new Parser(language)
                .understand(
                        text,
                        world,
                        // Some of it may be gone by now
                        mentioned.stream()
                                .map(things -> things.stream().filter(known::contains).toList())
                                .filter(things -> !things.isEmpty())
                                .toList(),
                        replies.stream()
                                .filter(reply -> known.containsAll(reply.things()))
                                .toList());
    }

    /**
     * Understand what someone typed as the reply to a question.
     *
     * @param text The text.
     * @param question What was asked.
     * @param world What they know.
     * @return What they mean, or empty if it doesn't fit the question.
     */
    public Optional<Reply<ThingId>> reply(
            @NonNull String text,
            @NonNull Answer.Unclear<ThingId> question,
            @NonNull KnownWorld world) {
        return new Parser(language).reply(text, question, world);
    }

    /**
     * What was likely meant by a word nobody knows.
     *
     * @param words What was typed, from {@link Answer.Unknown}.
     * @param world What they know. No other thing is named.
     * @return The word, or empty if none is close.
     */
    public Optional<String> suggest(@NonNull String words, @NonNull KnownWorld world) {
        return new Parser(language).suggest(words, world);
    }

    /**
     * Understand what someone typed, and tell how.
     *
     * @param text The text.
     * @param world What they know.
     * @param mentioned What "it" could mean, from the last answer that was understood.
     * @return How it was understood.
     */
    public Explanation<ThingId> explain(
            @NonNull String text,
            @NonNull KnownWorld world,
            @NonNull List<List<ThingId>> mentioned) {
        return new Parser(language).explain(text, world, mentioned);
    }
}
