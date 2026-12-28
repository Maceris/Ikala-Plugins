package com.ikalagaming.textcommand;

import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.oneOrMore;
import static com.ikalagaming.util.schema.Nested.oneOrMoreTexts;
import static com.ikalagaming.util.schema.Nested.textFields;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

/**
 * Puts a {@link Language} together: first its grammar, and then the words for whatever is in a
 * game. Values have to have gone through the schemas in here. Whatever is wrong is told, with the
 * field it is in, and left out.
 */
public final class LanguageReader {

    /** What a thing is called, in what {@link #noun} takes. */
    public static final String KEY_NAME = "name";

    /** Other words for it. */
    public static final String KEY_ALSO = "also";

    /** One of those, if there is more to say about it. */
    private static final String KEY_WORD = "word";

    private static final String KEY_SPACES = "spaces";
    private static final String KEY_SAME = "same";
    private static final String KEY_SKIP = "skip";
    private static final String KEY_THEN = "then";
    private static final String KEY_ENDS = "ends";
    private static final String KEY_BETWEEN = "between";
    private static final String KEY_ADDRESSING = "addressing";
    private static final String KEY_SENTENCES = "sentences";
    private static final String KEY_PARTS = "parts";
    private static final String KEY_NAMES = "names";
    private static final String KEY_PLACES = "places";
    private static final String KEY_ARTICLE = "article";
    private static final String KEY_ALL = "all";
    private static final String KEY_NUMBER = "number";
    private static final String KEY_IT = "it";
    private static final String KEY_ME = "me";
    private static final String KEY_ANYTHING = "anything";
    private static final String KEY_EVERYTHING = "everything";
    private static final String KEY_MAY_OMIT = "may_omit";
    private static final String KEY_NAME_FIELDS = "name_fields";
    private static final String KEY_NAME_FORMS = "name_forms";
    private static final String KEY_SEVERAL = "several";
    private static final String KEY_VERB_FORMS = "verb_forms";
    private static final String KEY_JOINS = "joins";
    private static final String KEY_MARK = "mark";
    private static final String KEY_FORM = "form";
    private static final String KEY_WORSE = "worse";
    private static final String KEY_ONLY_IN = "only_in";
    private static final String KEY_FIELD = "field";
    private static final String KEY_ENDINGS = "endings";
    private static final String KEY_ADD = "add";
    private static final String KEY_ONLY = "only";
    private static final String KEY_SAY = "say";
    private static final String KEY_SAID = "said";
    private static final String KEY_FORMS = "forms";
    private static final String KEY_VERBS = "verbs";
    private static final String KEY_ONE_OF = "one_of";
    private static final String KEY_WORDING = "wording";

    /** The kind of name field that holds text. */
    private static final String TEXT = "text";

    /** The kind of name field that is true or false. */
    private static final String FLAG = "flag";

    /** In sentences, the verb. */
    static final String VERB = "verb";

    /** In sentences, the second piece of a verb that comes apart. */
    static final String END = "end";

    /** In sentences, any other parts, but not the object. */
    static final String OTHERS = "others";

    /** In sentences, any other parts. */
    static final String ANY = "all";

    /** In names with a place, what is there. In addressing, who. */
    static final String NAME = "name";

    /** In names with a place, the place. */
    static final String PLACE = "place";

    /** In names, an article. */
    static final String ARTICLE = "article";

    /** In names, how many. Also in those with a place, if it goes before all of it. */
    static final String NUMBER = "number";

    /** In names, an adjective. */
    static final String ADJECTIVE = "adjective";

    /** In names, a noun. */
    static final String NOUN = "noun";

    /** What there can be in a name. */
    private static final Set<String> NAME_SLOTS = Set.of(ARTICLE, NUMBER, ADJECTIVE, NOUN);

    /** A mark with more to say about it. */
    private static final Field MARK =
            Field.object(
                    KEY_MARK,
                    Schema.of(
                            "a mark",
                            Field.text(KEY_MARK, null, "What goes around the name").asRequired(),
                            Field.text(KEY_FORM, null, "The form the name has to have"),
                            Field.integer(KEY_WORSE, 0, 0, 100, "How much less likely it is"),
                            Field.text(KEY_ONLY_IN, null, "The slot it can only be in")),
                    "One mark");

    /** How parts are marked. */
    private static final Field MARKS =
            Field.map(
                    KEY_PARTS,
                    Field.union(
                            "marks",
                            "How it is marked",
                            Field.text("one", null, "One way"),
                            MARK,
                            Field.list(
                                    "several",
                                    Field.union(
                                            "one", "One way", Field.text("one", null, "It"), MARK),
                                    "Several ways")),
                    "How each part is marked");

    /** What a word can end in, and what goes there instead. */
    private static final Field ENDINGS =
            Field.map(KEY_ENDINGS, Field.text("ending", null, "It"), "Other endings by the usual");

    /** A language's grammar. */
    public static final Schema GRAMMAR =
            Schema.of(
                    "a language",
                    Field.choice(
                                    KEY_SPACES,
                                    Writing.Spaces.REQUIRED.key(),
                                    "Whether words end at spaces",
                                    Arrays.stream(Writing.Spaces.values())
                                            .map(Writing.Spaces::key)
                                            .toArray(String[]::new))
                            .asRequired(),
                    Field.map(KEY_SAME, Field.text("other", null, "It"), "What is the same"),
                    Field.textList(KEY_SKIP, null, "Words that change nothing"),
                    Field.textList(KEY_THEN, null, "What is between two things to do"),
                    Field.textList(KEY_ENDS, null, "What can be at the end"),
                    Field.textList(KEY_BETWEEN, null, "What is between two names"),
                    Field.textList(KEY_ADDRESSING, null, "How to say who is to do it"),
                    Field.textList(KEY_SENTENCES, null, "The usual sentences").asRequired(),
                    MARKS.asRequired(),
                    Field.textList(KEY_NAMES, null, "How names are built").asRequired(),
                    Field.map(
                            KEY_PLACES,
                            Field.textList("ways", null, "How it is said"),
                            "Names with a place, by how things are there"),
                    formed(KEY_ARTICLE, "Words that go before names"),
                    Field.textList(KEY_ALL, null, "Words for every one"),
                    Field.map(
                            KEY_NUMBER,
                            Field.integer("number", 1, 1, 1000, "It"),
                            "Words for numbers"),
                    formed(KEY_IT, "Words for what was mentioned last"),
                    formed(KEY_ME, "Words for whoever acts"),
                    formed(KEY_ANYTHING, "Words that go for any thing"),
                    formed(KEY_EVERYTHING, "Words for every thing"),
                    Field.textList(KEY_MAY_OMIT, null, "Parts that can be left out"),
                    Field.map(
                            KEY_NAME_FIELDS,
                            Field.union(
                                    "kind",
                                    "What it holds",
                                    Field.choice("kind", TEXT, "What it holds", TEXT, FLAG),
                                    Field.object(
                                            "flag",
                                            Schema.of(
                                                    "a flag",
                                                    Field.text(KEY_ONLY, null, "A form"),
                                                    Field.textList(KEY_ONE_OF, null, "The words")),
                                            "A flag that says it only has this form, or a choice"
                                                    + " of a few words")),
                            "What files with names can say about one"),
                    Field.map(
                            KEY_NAME_FORMS,
                            Field.object(
                                    "form",
                                    Schema.of(
                                            "a form",
                                            Field.text(KEY_FIELD, null, "The field that has it"),
                                            ENDINGS,
                                            Field.map(
                                                    KEY_ADD,
                                                    Field.text("ending", null, "It"),
                                                    "Endings that go on top")),
                                    "How it is made"),
                            "The forms names have"),
                    Field.textList(KEY_SEVERAL, null, "Forms that mean several"),
                    Field.map(
                            KEY_VERB_FORMS,
                            Field.object("form", Schema.of("a form", ENDINGS), "How it is made"),
                            "The forms verbs have"),
                    Field.textList(KEY_JOINS, null, "Forms of verbs that more can follow"),
                    Field.object(KEY_WORDING, Wording.SCHEMA, "How things are said"));

    /** Another word for something. */
    private static final Field TEXTS =
            Field.union(
                    KEY_SAY,
                    "How it is said",
                    Field.text("one", null, "One way"),
                    Field.textList("several", null, "Several"));

    /** The ways to say one action, as a field. */
    private static final Field VERBS =
            Field.list(
                    KEY_VERBS,
                    Field.union(
                            VERB,
                            "One way",
                            Field.text("text", null, "The verb"),
                            Field.object(
                                    VERB,
                                    Schema.of(
                                            "a verb",
                                            TEXTS.asRequired(),
                                            Field.map(
                                                    KEY_SAID,
                                                    Field.text("part", null, "The part"),
                                                    "What its roles are with this verb"),
                                            MARKS,
                                            Field.map(KEY_FORMS, TEXTS, "Irregular forms")),
                                    "The verb, with more about it")),
                    "Ways to say it");

    /**
     * The ways to say one action.
     *
     * @param key What the field is called.
     * @return The field, which {@link #verbs} takes.
     */
    public static Field verbsField(@NonNull String key) {
        return Field.list(key, VERBS.shape().element(), VERBS.description());
    }

    /** Words with their forms, or without any. */
    public static final Field ADJECTIVES = formed("words", "Ways to say it");

    /** Told about what is wrong, with the field it is in. */
    private BiConsumer<String, String> problems;

    final Writing writing;
    final List<String> skip = new ArrayList<>();
    final List<String> then = new ArrayList<>();
    final List<String> ends = new ArrayList<>();
    final List<String> between = new ArrayList<>();
    final List<List<Token>> addressing = new ArrayList<>();
    final List<List<Token>> sentences = new ArrayList<>();
    final List<List<Token>> names = new ArrayList<>();
    final Map<String, List<List<Token>>> places = new LinkedHashMap<>();
    final Map<String, List<Mark>> parts = new LinkedHashMap<>();
    final List<String> mayOmit = new ArrayList<>();
    final List<Form> several = new ArrayList<>();
    final List<String> joining = new ArrayList<>();
    final Set<String> askedFor = new HashSet<>();
    final WordList<Set<Form>> articles = new WordList<>();
    final WordList<Integer> numbers = new WordList<>();
    final WordList<Language.Adjective> adjectives = new WordList<>();
    final WordList<Language.Noun> nouns = new WordList<>();
    final WordList<Language.Stand> stands = new WordList<>();
    final List<Verb> verbs = new ArrayList<>();
    final WordList<String> all = new WordList<>();

    /** The forms names have. */
    private final NameForms nameForms = new NameForms();

    /** What names can say by choosing from a few words, with those words. */
    private final Map<String, List<String>> nameChoices = new LinkedHashMap<>();

    /** What names can say about themselves. */
    private final List<Field> nameFields = new ArrayList<>();

    /** How things are said. */
    private final Wording wording;

    /** The endings of each form of a verb. */
    private final Map<String, Map<String, String>> verbForms = new LinkedHashMap<>();

    /**
     * Start with a grammar.
     *
     * @param grammar What {@link #GRAMMAR} read.
     * @param problems Told about each problem: the field it is in, and what is wrong.
     */
    public LanguageReader(
            @NonNull Schema.Values grammar, @NonNull BiConsumer<String, String> problems) {
        this.problems = problems;
        final String given = grammar.text(KEY_SPACES);
        writing =
                new Writing(
                        given == null
                                ? Writing.Spaces.REQUIRED
                                : Writing.Spaces.valueOf(given.toUpperCase(Locale.ROOT)));
        fields(grammar.get(KEY_SAME)).forEach(this::readSame);
        words(grammar, KEY_SKIP, skip);
        words(grammar, KEY_THEN, then);
        words(grammar, KEY_ENDS, ends);
        words(grammar, KEY_BETWEEN, between);
        mayOmit.addAll(grammar.texts(KEY_MAY_OMIT));
        grammar.texts(KEY_SEVERAL).forEach(form -> several.add(Form.of(form)));
        joining.addAll(grammar.texts(KEY_JOINS));
        readVerbForms(grammar);
        readNameForms(grammar);
        fields(grammar.get(KEY_PARTS)).keySet().forEach(part -> parts.put(part, List.of()));
        parts.putAll(marks(KEY_PARTS, grammar.get(KEY_PARTS)));
        for (String part : mayOmit) {
            if (!parts.containsKey(part)) {
                tell(KEY_MAY_OMIT, "PART_UNKNOWN", part, sorted(parts.keySet()));
            }
        }
        patterns(grammar, KEY_ADDRESSING, Set.of(NAME), addressing);
        readSentences(grammar);
        patterns(grammar, KEY_NAMES, NAME_SLOTS, names);
        fields(grammar.get(KEY_PLACES))
                .forEach(
                        (relation, ways) -> {
                            final List<List<Token>> read = new ArrayList<>();
                            for (Object way : (List<?>) ways) {
                                pattern(
                                                KEY_PLACES + "." + relation,
                                                String.valueOf(way),
                                                Set.of(NAME, PLACE, NUMBER))
                                        .ifPresent(read::add);
                            }
                            places.put(relation, List.copyOf(read));
                        });
        forEachFormed(
                KEY_ARTICLE,
                grammar.get(KEY_ARTICLE),
                (word, forms) -> {
                    articles.add(word, forms == null ? Set.of() : forms);
                    all.add(word, KEY_ARTICLE);
                });
        for (String word : grammar.texts(KEY_ALL)) {
            readNumber(word, Phrase.ALL);
        }
        fields(grammar.get(KEY_NUMBER))
                .forEach((word, number) -> readNumber(word, ((Number) number).intValue()));
        stands(grammar, KEY_IT, Phrase.Kind.LAST, 0);
        stands(grammar, KEY_ME, Phrase.Kind.SELF, 0);
        stands(grammar, KEY_ANYTHING, Phrase.Kind.ANY, 0);
        stands(grammar, KEY_EVERYTHING, Phrase.Kind.ANY, Phrase.ALL);
        wording = readWording(grammar);
    }

    private Wording readWording(@NonNull Schema.Values grammar) {
        final Set<String> fields = new HashSet<>();
        for (Field field : nameFields) {
            fields.add(field.name());
        }
        return new Wording(
                Wording.SCHEMA.read(fields(grammar.get(KEY_WORDING))),
                new Wording.Names(nameForms, several, nameChoices, fields),
                (field, message) -> problems.accept(KEY_WORDING + "." + field, message));
    }

    /**
     * How this language says things.
     *
     * @return The wording.
     */
    public Wording wording() {
        return wording;
    }

    /**
     * Words that can have forms, as a field.
     *
     * @param key What it is called.
     * @param description What they are.
     * @return The field.
     */
    private static Field formed(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.textList("words", null, "The words"),
                Field.map("forms", Field.textList("forms", null, "Its forms"), "Words with forms"));
    }

    private void tell(@NonNull String field, @NonNull String message, Object... args) {
        problems.accept(field, TextStrings.format(message, args));
    }

    private void readSame(@NonNull String from, Object to) {
        if (!Writing.isOneOrRange(from)) {
            tell(KEY_SAME, "SAME_LONG", from);
            return;
        }
        if (!writing.addSame(from, String.valueOf(to))) {
            tell(KEY_SAME, "SAME_BAD", from, to);
        }
    }

    private void readNumber(@NonNull String word, int number) {
        numbers.add(writing.word(word), number);
        all.add(writing.word(word), KEY_NUMBER);
    }

    private void words(
            @NonNull Schema.Values grammar, @NonNull String key, @NonNull List<String> to) {
        for (String word : grammar.texts(key)) {
            final String evened = writing.word(word);
            if (!evened.isEmpty()) {
                to.add(evened);
                all.add(evened, key);
            }
        }
    }

    private void forEachFormed(
            @NonNull String field, Object given, @NonNull BiConsumer<String, Set<Form>> action) {
        if (given instanceof Map<?, ?> forms) {
            forms.forEach(
                    (word, labels) -> {
                        final List<String> texts = oneOrMoreTexts(labels);
                        texts.forEach(text -> checkForm(field + "." + word, text));
                        action.accept(writing.word(String.valueOf(word)), Form.of(texts));
                    });
        } else {
            oneOrMore(given)
                    .forEach(word -> action.accept(writing.word(String.valueOf(word)), null));
        }
    }

    /**
     * Tell about a form that no name in this language ever has, so what needs it never fits. That
     * can't be told if names have no forms, or one is called after a field that can hold anything.
     *
     * @param field The field it is in.
     * @param text The form.
     */
    private void checkForm(@NonNull String field, @NonNull String text) {
        if (nameForms.isEmpty()) {
            return;
        }
        final Set<String> known = new TreeSet<>(nameForms.features());
        for (Set<String> used : nameForms.holes().values()) {
            for (String hole : used) {
                if (!nameChoices.containsKey(hole)) {
                    return;
                }
                known.addAll(nameChoices.get(hole));
            }
        }
        for (String feature : Form.of(text).features()) {
            if (!known.contains(feature)) {
                tell(field, "NAME_FORM_UNKNOWN", feature, sorted(known));
            }
        }
    }

    private void stands(
            @NonNull Schema.Values grammar,
            @NonNull String key,
            @NonNull Phrase.Kind kind,
            int count) {
        forEachFormed(
                key,
                grammar.get(key),
                (word, forms) -> {
                    stands.add(word, new Language.Stand(kind, forms, count));
                    all.add(word, key);
                });
    }

    /**
     * Read how parts are marked.
     *
     * @param field The field it is in.
     * @param given The marks by part.
     * @return The good ones.
     */
    private Map<String, List<Mark>> marks(@NonNull String field, Object given) {
        final Map<String, List<Mark>> out = new LinkedHashMap<>();
        fields(given)
                .forEach(
                        (part, ways) -> {
                            final List<Mark> read = new ArrayList<>();
                            for (Object way : oneOrMore(ways)) {
                                mark(field + "." + part, way).ifPresent(read::add);
                            }
                            out.put(part, List.copyOf(read));
                        });
        return out;
    }

    private Optional<Mark> mark(@NonNull String field, @NonNull Object given) {
        final Map<String, Object> more = fields(given);
        final String text = String.valueOf(more.isEmpty() ? given : more.get(KEY_MARK));
        final String[] around = Mark.split(text).orElse(null);
        if (around == null) {
            tell(field, "MARK_BAD", text);
            return Optional.empty();
        }
        if (more.get(KEY_FORM) instanceof String form) {
            checkForm(field, form);
        }
        if (more.get(KEY_ONLY_IN) instanceof String slot && !sentenceSlots().contains(slot)) {
            tell(field, "PATTERN_SLOT", slot, sorted(sentenceSlots()));
        }
        final Mark out =
                new Mark(
                        writing.word(around[0]),
                        writing.word(around[1]),
                        more.get(KEY_FORM) instanceof String form ? Form.of(form) : null,
                        more.get(KEY_WORSE) instanceof Number worse ? worse.intValue() : 0,
                        (String) more.get(KEY_ONLY_IN));
        all.add(out.before(), field);
        all.add(out.after(), field);
        return Optional.of(out);
    }

    private void patterns(
            @NonNull Schema.Values grammar,
            @NonNull String key,
            @NonNull Set<String> slots,
            @NonNull List<List<Token>> to) {
        final List<String> given = grammar.texts(key);
        for (int i = 0; i < given.size(); ++i) {
            pattern(key + "[" + i + "]", given.get(i), slots).ifPresent(to::add);
        }
    }

    /**
     * Read a pattern.
     *
     * @param field The field it is in.
     * @param text The pattern.
     * @param slots The slots it can have.
     * @return Its pieces, or empty if it isn't good, which is told.
     */
    private Optional<List<Token>> pattern(
            @NonNull String field, @NonNull String text, @NonNull Set<String> slots) {
        final List<Token> out;
        try {
            out = Token.read(text, writing);
        } catch (IllegalArgumentException e) {
            tell(field, "PATTERN_BAD", text, e.getMessage());
            return Optional.empty();
        }
        for (Token token : out) {
            if (token instanceof Token.Slot slot && !slots.contains(slot.name())) {
                tell(field, "PATTERN_SLOT", slot.name(), sorted(slots));
                return Optional.empty();
            }
        }
        for (Token token : out) {
            if (token instanceof Token.Slot slot
                    && slot.form() != null
                    && !VERB.equals(slot.name())) {
                checkForm(field, slot.form());
            }
            if (token instanceof Token.Word word) {
                all.add(word.word(), field);
            }
        }
        return Optional.of(out);
    }

    private static String sorted(@NonNull Collection<String> names) {
        return String.join(", ", new TreeSet<>(names));
    }

    private Set<String> sentenceSlots() {
        final Set<String> out = new TreeSet<>(parts.keySet());
        out.addAll(List.of(VERB, END, OTHERS, ANY));
        return out;
    }

    private void readSentences(@NonNull Schema.Values grammar) {
        patterns(grammar, KEY_SENTENCES, sentenceSlots(), sentences);
        for (int i = 0; i < sentences.size(); ++i) {
            final Token.Slot verb = verbSlot(sentences.get(i));
            if (verb == null) {
                tell(KEY_SENTENCES + "[" + i + "]", "PATTERN_WORDLESS");
            } else if (verb.form() != null) {
                if (!verbForms.containsKey(verb.form())) {
                    tell(
                            KEY_SENTENCES + "[" + i + "]",
                            "FORM_UNKNOWN",
                            verb.form(),
                            sorted(verbForms.keySet()));
                }
                askedFor.add(verb.form());
            }
        }
        sentences.removeIf(sentence -> verbSlot(sentence) == null);
    }

    /**
     * Where a sentence has its verb.
     *
     * @param sentence The sentence.
     * @return The slot, or null if it has none.
     */
    static Token.Slot verbSlot(@NonNull List<Token> sentence) {
        for (Token token : sentence) {
            if (token instanceof Token.Slot slot && VERB.equals(slot.name())) {
                return slot;
            }
        }
        return null;
    }

    private void readVerbForms(@NonNull Schema.Values grammar) {
        fields(grammar.get(KEY_VERB_FORMS))
                .forEach(
                        (form, how) ->
                                verbForms.put(form, textFields(fields(how).get(KEY_ENDINGS))));
        for (String form : joining) {
            if (!verbForms.containsKey(form)) {
                tell(KEY_JOINS, "FORM_UNKNOWN", form, sorted(verbForms.keySet()));
            }
        }
    }

    private void readNameForms(@NonNull Schema.Values grammar) {
        fields(grammar.get(KEY_NAME_FIELDS))
                .forEach(
                        (name, kind) -> {
                            if (TEXT.equals(kind)) {
                                nameFields.add(Field.text(name, null, "Said by the language"));
                                return;
                            }
                            if (fields(kind).get(KEY_ONE_OF) instanceof List<?> words) {
                                final String[] choices =
                                        words.stream().map(String::valueOf).toArray(String[]::new);
                                nameFields.add(
                                        Field.choice(name, "", "Said by the language", choices)
                                                .withDefault(null));
                                nameChoices.put(name, List.of(choices));
                                return;
                            }
                            nameFields.add(Field.flag(name, false, "Said by the language"));
                            if (fields(kind).get(KEY_ONLY) instanceof String only) {
                                nameForms.addOnly(name, Form.of(only));
                            }
                        });
        fields(grammar.get(KEY_NAME_FORMS))
                .forEach(
                        (form, how) ->
                                nameForms.add(
                                        form,
                                        (String) fields(how).get(KEY_FIELD),
                                        textFields(fields(how).get(KEY_ENDINGS)),
                                        textFields(fields(how).get(KEY_ADD))));
        final Set<String> known = nameFields.stream().map(Field::name).collect(Collectors.toSet());
        nameForms
                .fieldsUsed()
                .forEach(
                        (form, used) -> {
                            for (String field : used) {
                                if (!known.contains(field)) {
                                    tell(
                                            KEY_NAME_FORMS + "." + form,
                                            "NAME_FIELD_UNKNOWN",
                                            field,
                                            sorted(known));
                                }
                            }
                        });
        fields(grammar.get(KEY_NAME_FIELDS))
                .forEach(
                        (name, kind) -> {
                            if (fields(kind).get(KEY_ONLY) instanceof String only) {
                                checkForm(KEY_NAME_FIELDS + "." + name, only);
                            }
                        });
        grammar.texts(KEY_SEVERAL).forEach(form -> checkForm(KEY_SEVERAL, form));
    }

    /**
     * What this language's names can say about themselves, besides {@link #KEY_NAME} and {@link
     * #KEY_ALSO}. It is up to its grammar.
     *
     * @return The fields.
     */
    public List<Field> nameFields() {
        return List.copyOf(nameFields);
    }

    /**
     * What a name can hold in this language.
     *
     * @return The schema of what {@link #noun} takes.
     */
    public Schema nameSchema() {
        return nameSchema(nameFields);
    }

    /**
     * What a name can hold.
     *
     * @param more What it can say about itself.
     * @return The schema.
     */
    public static Schema nameSchema(@NonNull List<Field> more) {
        final List<Field> out = new ArrayList<>(more);
        out.addFirst(nounsField(KEY_ALSO, more));
        out.addFirst(Field.text(KEY_NAME, null, "What it is called").asRequired());
        return new Schema("a name", out);
    }

    /**
     * Words for something.
     *
     * @param key What the field is called.
     * @param more What each can say about itself.
     * @return The field, which {@link #nouns} takes.
     */
    public static Field nounsField(@NonNull String key, @NonNull List<Field> more) {
        final List<Field> other = new ArrayList<>(more);
        other.addFirst(Field.text(KEY_WORD, null, "The word").asRequired());
        return Field.list(
                key,
                Field.union(
                        KEY_WORD,
                        "One word",
                        Field.text(KEY_WORD, null, "The word"),
                        Field.object(
                                KEY_WORD,
                                new Schema("a word", other),
                                "The word, with more about it")),
                "Words for it");
    }

    /**
     * Change who is told about problems, since words can come from many files.
     *
     * @param now Told about each problem: the field it is in, and what is wrong.
     */
    public void tellAbout(@NonNull BiConsumer<String, String> now) {
        problems = now;
    }

    /**
     * Add what something is called.
     *
     * @param key What {@link World#isCalled} will be asked about.
     * @param field The field it is in, for problems.
     * @param given What {@link #nameSchema()} read.
     */
    public void noun(@NonNull String key, @NonNull String field, @NonNull Map<String, ?> given) {
        final Map<String, Object> usual = new HashMap<>(given);
        usual.remove(KEY_ALSO);
        if (given.get(KEY_NAME) instanceof String name) {
            noun(key, field, name, usual);
        }
        // Another word has its own forms, but is the same in everything else
        nameForms.fields().forEach(usual::remove);
        nouns(key, field, given.get(KEY_ALSO), usual);
    }

    /**
     * Add words for something that has no name of its own, such as whatever burns.
     *
     * @param key What {@link World#isCalled} will be asked about.
     * @param field The field they are in, for problems.
     * @param given What {@link #nounsField} read.
     */
    public void nouns(@NonNull String key, @NonNull String field, Object given) {
        nouns(key, field, given, Map.of());
    }

    private void nouns(
            @NonNull String key,
            @NonNull String field,
            Object given,
            @NonNull Map<String, Object> usual) {
        for (Object also : oneOrMore(given)) {
            final Map<String, Object> own = fields(also);
            if (own.isEmpty()) {
                noun(key, field, String.valueOf(also), usual);
            } else {
                noun(key, field, String.valueOf(own.get(KEY_WORD)), own);
            }
        }
    }

    private void noun(
            @NonNull String key,
            @NonNull String field,
            @NonNull String word,
            @NonNull Map<String, Object> about) {
        if (nameForms.isEmpty()) {
            nounForm(key, word, null, true);
            return;
        }
        final Map<String, Set<Form>> found = new LinkedHashMap<>();
        for (NameForms.Written one :
                nameForms.of(
                        word, about, missing -> tell(field, "WORD_NEEDS_FIELD", word, missing))) {
            found.computeIfAbsent(one.text(), written -> new HashSet<>()).add(one.form());
        }
        final boolean canCount = nameForms.only(about) == null;
        found.forEach((written, forms) -> nounForm(key, written, Set.copyOf(forms), canCount));
    }

    private void nounForm(
            @NonNull String key, @NonNull String word, Set<Form> forms, boolean canCount) {
        final String evened = writing.word(word);
        nouns.add(evened, new Language.Noun(forms, key, canCount));
        all.add(evened, NOUN + " " + key);
    }

    /**
     * Add words for how things can be.
     *
     * @param key What {@link World#is} will be asked about.
     * @param field The field they are in, for problems.
     * @param words What {@link #ADJECTIVES} read.
     */
    public void adjective(@NonNull String key, @NonNull String field, Object words) {
        forEachFormed(
                field,
                words,
                (word, forms) -> {
                    adjectives.add(word, new Language.Adjective(forms, key));
                    all.add(word, ADJECTIVE + " " + key);
                });
    }

    /**
     * Add ways to say an action.
     *
     * @param action The action.
     * @param field The field they are in, for problems.
     * @param given What {@link #verbsField} read.
     */
    public void verbs(@NonNull Action action, @NonNull String field, Object given) {
        final List<?> ways = oneOrMore(given);
        for (int i = 0; i < ways.size(); ++i) {
            final Object way = ways.get(i);
            final Map<String, Object> more = fields(way);
            final String at = field + "[" + i + "]";
            final Map<String, String> said = said(action, at, textFields(more.get(KEY_SAID)));
            if (said == null) {
                continue;
            }
            final Map<String, List<Mark>> marks = marks(at + "." + KEY_PARTS, more.get(KEY_PARTS));
            final Map<String, Object> irregular = fields(more.get(KEY_FORMS));
            for (String form : irregular.keySet()) {
                if (!verbForms.containsKey(form)) {
                    tell(at + "." + KEY_FORMS, "FORM_UNKNOWN", form, sorted(verbForms.keySet()));
                }
            }
            for (Object text : oneOrMore(more.isEmpty() ? way : more.get(KEY_SAY))) {
                verb(action, at, said, marks, String.valueOf(text), null);
                for (Map.Entry<String, Map<String, String>> form : verbForms.entrySet()) {
                    if (!irregular.containsKey(form.getKey()) && !form.getValue().isEmpty()) {
                        final String[] pieces = Mark.GAP.split(String.valueOf(text), 2);
                        NameForms.ended(pieces[0].strip(), form.getValue())
                                .ifPresent(
                                        word ->
                                                verb(
                                                        action,
                                                        at,
                                                        said,
                                                        marks,
                                                        pieces.length == 1
                                                                ? word
                                                                : word + " ... " + pieces[1],
                                                        form.getKey()));
                    }
                }
            }
            irregular.forEach(
                    (form, texts) ->
                            oneOrMore(texts)
                                    .forEach(
                                            text ->
                                                    verb(
                                                            action,
                                                            at,
                                                            said,
                                                            marks,
                                                            String.valueOf(text),
                                                            form)));
        }
    }

    /**
     * Which part of a sentence each role of an action is with some verb.
     *
     * @param action The action.
     * @param field The field the verb is in.
     * @param own What the verb says about it.
     * @return The parts, the object first, or null if they aren't good, which is told.
     */
    private Map<String, String> said(
            @NonNull Action action, @NonNull String field, @NonNull Map<String, String> own) {
        final Set<String> roles =
                action.roles().stream().map(Action.Role::name).collect(Collectors.toSet());
        for (Map.Entry<String, String> given : own.entrySet()) {
            if (!roles.contains(given.getKey())) {
                tell(
                        field + "." + KEY_SAID,
                        "SLOT_UNKNOWN",
                        action.id(),
                        given.getKey(),
                        sorted(roles));
                return null;
            }
        }
        final Map<String, String> out = new LinkedHashMap<>();
        for (Action.Role role : action.roles()) {
            final String part = own.getOrDefault(role.name(), role.part());
            if (!parts.containsKey(part)) {
                tell(field, "PART_UNKNOWN", part, sorted(parts.keySet()));
                return null;
            }
            out.put(role.name(), part);
        }
        final Map<String, String> sorted = new LinkedHashMap<>();
        out.forEach(
                (role, part) -> {
                    if (Language.OBJECT.equals(part)) {
                        sorted.put(role, part);
                    }
                });
        out.forEach(sorted::putIfAbsent);
        return sorted;
    }

    private void verb(
            @NonNull Action action,
            @NonNull String field,
            @NonNull Map<String, String> said,
            @NonNull Map<String, List<Mark>> marks,
            @NonNull String text,
            String form) {
        if (text.indexOf('{') >= 0) {
            if (form != null) {
                return;
            }
            pattern(field, text, sentenceSlots())
                    .ifPresent(
                            sentence -> {
                                if (sentence.stream().noneMatch(Token.Word.class::isInstance)) {
                                    tell(field, "PATTERN_WORDLESS");
                                    return;
                                }
                                verbs.add(
                                        new Verb(
                                                action,
                                                said,
                                                marks,
                                                List.of(sentence),
                                                "",
                                                null,
                                                null));
                            });
            return;
        }
        final String[] pieces = Mark.GAP.split(text, 2);
        final String word = writing.word(pieces[0]);
        final String end = pieces.length == 1 ? null : writing.word(pieces[1]);
        if (word.isEmpty()) {
            tell(field, "WORD_EMPTY");
            return;
        }
        verbs.add(new Verb(action, said, marks, null, word, end, form));
        all.add(word, VERB + " " + action.id());
        if (end != null) {
            all.add(end, VERB + " " + action.id());
        }
    }

    /**
     * Put the language together. Nothing can be added after that.
     *
     * @return The language.
     */
    public Language build() {
        return new Language(this);
    }
}
