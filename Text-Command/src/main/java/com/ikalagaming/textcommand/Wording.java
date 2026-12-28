package com.ikalagaming.textcommand;

import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.textFields;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.Getter;
import lombok.NonNull;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How a language puts together what it says, which is the other way round from understanding it. A
 * line has holes, and the game has values such as who does something. What the holes mean comes
 * from the language's tables:
 *
 * <ul>
 *   <li>{@code {thing}} is the value of that name, said the usual way.
 *   <li>{@code {the_thing}} is it said in another way the language has, such as with an article.
 *   <li>{@code {it}}, a way by itself, is the value the text is mainly about.
 *   <li>{@code {falls}}, any other word, takes the form that goes with a value: the one right
 *       before it, or else the one the last such word went with. {@code {falls:thing}} says which.
 * </ul>
 *
 * <p>A hole that starts with a capital letter has the text do so too. It never changes.
 */
public final class Wording {

    /** The trait of names of which there are several, and how many is known. */
    public static final String COUNTED = "counted";

    /** What separates a value from what has to be true of it, in what a line needs. */
    public static final char OF = ':';

    private static final String KEY_USUAL = "usual";
    private static final String KEY_WAYS = "ways";
    private static final String KEY_FOR = "for";
    private static final String KEY_STARTS = "starts";
    private static final String KEY_ENDS = "ends";
    private static final String KEY_SAY = "say";
    private static final String KEY_AS = "as";
    private static final String KEY_AGREE = "agree";
    private static final String KEY_WORDS = "words";
    private static final String KEY_ENDINGS = "endings";
    private static final String KEY_AMOUNTS = "amounts";
    private static final String KEY_LISTS = "lists";
    private static final String KEY_BETWEEN = "between";
    private static final String KEY_LAST = "last";
    private static final String KEY_TWO = "two";
    private static final String KEY_OTHERS = "others";
    private static final String KEY_DECIMAL = "decimal";
    private static final String KEY_SENTENCES = "sentences";
    private static final String KEY_UNKNOWN = "unknown";
    private static final String KEY_CAPITALS = "capitals";

    /** In a way to say a name, the name. */
    private static final String NAME = "name";

    /** In a way to say a name, how many there are. */
    private static final String COUNT = "count";

    /** A hole in a way to say a name. */
    private static final Pattern HOLE = Pattern.compile("\\{([a-z0-9_]+)(?::([\\w.]+))?}");

    /** One way to say a name. */
    private static final Field WAY =
            Field.object(
                    "way",
                    Schema.of(
                            "a way to say a name",
                            Field.textList(KEY_FOR, null, "What has to be true of the name"),
                            Field.textList(KEY_STARTS, null, "What the name starts with"),
                            Field.textList(KEY_ENDS, null, "What the name ends in"),
                            Field.text(KEY_SAY, null, "What is said").asRequired(),
                            Field.textList(KEY_AS, null, "What other words take it for")),
                    "One way");

    /** Everything a language says about this. */
    static final Schema SCHEMA =
            Schema.of(
                    "how things are said",
                    Field.text(KEY_USUAL, null, "The way names are said if nothing else is asked"),
                    Field.map(
                            KEY_WAYS,
                            Field.union(
                                    "ways",
                                    "How it is said",
                                    Field.text("one", null, "The same for every name"),
                                    Field.list("several", WAY, "The first that fits counts")),
                            "The ways to say a name"),
                    Field.map(
                            KEY_AGREE,
                            Field.object(
                                    "form",
                                    Schema.of(
                                            "a form",
                                            Field.map(
                                                    KEY_WORDS,
                                                    Field.text("word", null, "It"),
                                                    "Irregular words"),
                                            Field.map(
                                                    KEY_ENDINGS,
                                                    Field.text("ending", null, "It"),
                                                    "Other endings by those in lines")),
                                    "How words change"),
                            "The forms of words that go with names, by what is true of the name"),
                    Field.map(
                            KEY_AMOUNTS,
                            Field.textList("numbers", null, "Such as 1, *1 or !*11"),
                            "What is true of numbers"),
                    Field.object(
                            KEY_LISTS,
                            Schema.of(
                                    "lists",
                                    Field.text(KEY_BETWEEN, "", "What is between two"),
                                    Field.text(KEY_LAST, null, "What is before the last"),
                                    Field.text(KEY_TWO, null, "What is between only two"),
                                    Field.text(
                                            KEY_OTHERS,
                                            null,
                                            "The way to say all but the last, if it is another")),
                            "How several things are listed"),
                    Field.text(KEY_DECIMAL, ".", "What is before decimals"),
                    Field.text(KEY_SENTENCES, " ", "What is between sentences"),
                    Field.text(KEY_UNKNOWN, "?", "What something is called that has no name"),
                    Field.map(
                            KEY_CAPITALS,
                            Field.text("capital", null, "It"),
                            "Capitals of letters where they aren't the usual ones"));

    /**
     * One way to say a name.
     *
     * @param traits What has to be true of the name.
     * @param starts What it has to start with, or empty for anything.
     * @param ends What it has to end in, or empty for anything.
     * @param say What is said.
     * @param as What other words take it for, or empty for what it is.
     */
    private record Way(
            @NonNull List<String> traits,
            @NonNull List<String> starts,
            @NonNull List<String> ends,
            @NonNull String say,
            @NonNull List<String> as) {}

    /**
     * How words change to go with a name.
     *
     * @param words Irregular ones.
     * @param endings What others end in.
     */
    private record Change(
            @NonNull Map<String, String> words, @NonNull Map<String, String> endings) {
        private Optional<String> of(@NonNull String word) {
            final String irregular = words.get(word);
            return irregular != null
                    ? Optional.of(irregular)
                    : endings.isEmpty() ? Optional.empty() : NameForms.ended(word, endings);
        }
    }

    /**
     * A value that has been put into words.
     *
     * @param text The words.
     * @param traits What other words take it for.
     */
    private record Said(@NonNull String text, @NonNull Set<String> traits) {}

    /**
     * What a hole is for.
     *
     * @param way The way to say it.
     * @param value The value.
     */
    private record Use(String way, @NonNull String value) {}

    private final NameForms forms;
    private final List<Form> several;

    /** What names can say about themselves. */
    private final Set<String> fields;

    /** What names can say about themselves by choosing from a few words. */
    private final Set<String> choices;

    /** Every word such a choice can be. */
    private final Set<String> chosen;

    private final String usual;
    private final Map<String, List<Way>> ways = new LinkedHashMap<>();
    private final Map<String, Change> agree = new LinkedHashMap<>();
    private final Map<String, List<String>> amounts = new LinkedHashMap<>();
    private final String between;
    private final String last;
    private final String two;
    private final String others;
    private final String decimal;
    private final String sentences;

    /** What texts that start with some letters start with instead, if that is to be a capital. */
    private final Map<String, String> capitals;

    @Getter private final Value unknown;

    /**
     * What a language's names are like.
     *
     * @param forms Their forms.
     * @param several The forms that mean several.
     * @param choices What they can say about themselves by choosing from a few words, with those
     *     words.
     * @param fields Everything they can say.
     */
    record Names(
            @NonNull NameForms forms,
            @NonNull List<Form> several,
            @NonNull Map<String, List<String>> choices,
            @NonNull Set<String> fields) {}

    /**
     * Read how a language says things.
     *
     * @param given What {@link #SCHEMA} read.
     * @param names What its names are like.
     * @param problems Told about each problem: the field it is in, and what is wrong.
     */
    Wording(
            @NonNull Schema.Values given,
            @NonNull Names names,
            @NonNull BiConsumer<String, String> problems) {
        forms = names.forms();
        several = List.copyOf(names.several());
        fields = Set.copyOf(names.fields());
        choices = Set.copyOf(names.choices().keySet());
        chosen = new HashSet<>();
        names.choices().values().forEach(chosen::addAll);
        fields(given.get(KEY_WAYS)).forEach((way, how) -> ways.put(way, ways(how)));
        fields(given.get(KEY_AGREE))
                .forEach(
                        (trait, how) ->
                                agree.put(
                                        trait,
                                        new Change(
                                                textFields(fields(how).get(KEY_WORDS)),
                                                textFields(fields(how).get(KEY_ENDINGS)))));
        fields(given.get(KEY_AMOUNTS))
                .forEach((trait, numbers) -> amounts.put(trait, texts(numbers)));
        final Map<String, Object> lists = fields(given.get(KEY_LISTS));
        between = lists.get(KEY_BETWEEN) instanceof String text ? text : "";
        last = lists.get(KEY_LAST) instanceof String text ? text : between;
        two = lists.get(KEY_TWO) instanceof String text ? text : last;
        others = (String) lists.get(KEY_OTHERS);
        decimal = given.text(KEY_DECIMAL);
        sentences = given.text(KEY_SENTENCES);
        capitals = textFields(given.get(KEY_CAPITALS));
        unknown = Value.proper(given.text(KEY_UNKNOWN));
        usual = given.text(KEY_USUAL);
        if (usual != null && !ways.containsKey(usual)) {
            problems.accept(
                    KEY_USUAL, TextStrings.format("WAY_UNKNOWN", usual, sorted(ways.keySet())));
        }
        if (others != null && !ways.containsKey(others)) {
            problems.accept(
                    KEY_LISTS + "." + KEY_OTHERS,
                    TextStrings.format("WAY_UNKNOWN", others, sorted(ways.keySet())));
        }
        final Set<String> known = new HashSet<>(names.fields());
        known.addAll(List.of(NAME, COUNT));
        ways.forEach(
                (way, all) ->
                        all.forEach(one -> checkWay(KEY_WAYS + "." + way, one, known, problems)));
        final Set<String> takenFor = new HashSet<>();
        ways.values().forEach(all -> all.forEach(way -> takenFor.addAll(way.as())));
        for (String trait : agree.keySet()) {
            if (!knowsTrait(trait) && !takenFor.contains(trait)) {
                problems.accept(
                        KEY_AGREE + "." + trait, TextStrings.format("TRAIT_UNKNOWN", trait));
            }
        }
    }

    private void checkWay(
            @NonNull String field,
            @NonNull Way way,
            @NonNull Set<String> known,
            @NonNull BiConsumer<String, String> problems) {
        final Matcher holes = HOLE.matcher(way.say());
        while (holes.find()) {
            if (!known.contains(holes.group(1))) {
                problems.accept(
                        field, TextStrings.format("PATTERN_SLOT", holes.group(1), sorted(known)));
            }
            if (holes.group(2) != null) {
                for (String feature : Form.of(holes.group(2)).features()) {
                    if (!knowsTrait(feature)) {
                        problems.accept(field, TextStrings.format("TRAIT_UNKNOWN", feature));
                    }
                }
            }
        }
        if (hasBraces(holes.replaceAll(""))) {
            problems.accept(field, TextStrings.format("HOLE_BAD", way.say()));
        }
        for (String trait : way.traits()) {
            if (!knowsTrait(trait)) {
                problems.accept(field, TextStrings.format("TRAIT_UNKNOWN", trait));
            }
        }
    }

    private static List<String> texts(Object given) {
        return given instanceof List<?> all
                ? all.stream().map(String::valueOf).toList()
                : List.of();
    }

    private static List<Way> ways(Object given) {
        if (!(given instanceof List<?> all)) {
            return List.of(
                    new Way(List.of(), List.of(), List.of(), String.valueOf(given), List.of()));
        }
        final List<Way> out = new ArrayList<>();
        for (Object one : all) {
            final Map<String, Object> way = fields(one);
            out.add(
                    new Way(
                            texts(way.get(KEY_FOR)),
                            texts(way.get(KEY_STARTS)),
                            texts(way.get(KEY_ENDS)),
                            String.valueOf(way.get(KEY_SAY)),
                            texts(way.get(KEY_AS))));
        }
        return out;
    }

    private static String sorted(@NonNull Collection<String> names) {
        return String.join(", ", new TreeSet<>(names));
    }

    private static boolean hasBraces(@NonNull String text) {
        return text.indexOf('{') >= 0 || text.indexOf('}') >= 0;
    }

    /**
     * Whether something can be true of a value in this language, as far as can be told.
     *
     * @param trait The trait.
     * @return False if it never is.
     */
    public boolean knowsTrait(@NonNull String trait) {
        return forms.hasHoles()
                || COUNTED.equals(trait)
                || Value.TRAITS.contains(trait)
                || fields.contains(trait)
                || chosen.contains(trait)
                || amounts.containsKey(trait)
                || forms.features().contains(trait);
    }

    /**
     * Put a line into words.
     *
     * @param line The line.
     * @param values What can go into its holes, by name.
     * @param main The value it is mainly about, or null.
     * @return The text.
     */
    public String say(@NonNull Line line, @NonNull Map<String, Value> values, String main) {
        final List<Line.Piece> pieces = line.pieces();
        final Said[] said = new Said[pieces.size()];
        final String[] of = new String[pieces.size()];
        for (int i = 0; i < said.length; ++i) {
            if (pieces.get(i) instanceof Line.Hole hole) {
                final Use use = use(lower(hole.text()), values.keySet(), main);
                if (use != null) {
                    of[i] = use.value();
                    said[i] = say(values.getOrDefault(use.value(), unknown), use.way());
                }
            }
        }
        final StringBuilder out = new StringBuilder();
        Said subject = null;
        for (int i = 0; i < said.length; ++i) {
            if (pieces.get(i) instanceof Line.Fixed fixed) {
                out.append(fixed.text());
                continue;
            }
            final Line.Hole hole = (Line.Hole) pieces.get(i);
            String text;
            if (said[i] != null) {
                text = said[i].text();
            } else {
                if (hole.of() != null) {
                    subject = named(hole.of(), said, of, values);
                } else {
                    final Said before = before(pieces, said, i);
                    subject = before != null ? before : subject == null ? any(said, i) : subject;
                }
                text = agreeing(lower(hole.text()), subject);
            }
            out.append(isUpper(hole.text()) ? upper(text) : text);
        }
        return out.toString();
    }

    /**
     * The value a word names.
     *
     * @param name What the value is called.
     * @param said What each piece of the line became.
     * @param of The value each piece is.
     * @param values All values.
     * @return How it was said, or how it usually is.
     */
    private Said named(
            @NonNull String name,
            @NonNull Said[] said,
            @NonNull String[] of,
            @NonNull Map<String, Value> values) {
        for (int i = said.length - 1; i >= 0; --i) {
            if (name.equals(of[i])) {
                return said[i];
            }
        }
        return say(values.getOrDefault(name, unknown), usual);
    }

    /**
     * The value right before a piece.
     *
     * @param pieces The pieces.
     * @param said What each of them became.
     * @param at Which piece.
     * @return The value, or null if something else is.
     */
    private static Said before(@NonNull List<Line.Piece> pieces, @NonNull Said[] said, int at) {
        int before = at - 1;
        if (before >= 0
                && pieces.get(before) instanceof Line.Fixed fixed
                && fixed.text().isBlank()) {
            --before;
        }
        return before < 0 ? null : said[before];
    }

    /**
     * Any value in a line.
     *
     * @param said What its pieces became.
     * @param at Where to look from: back first, then ahead.
     * @return The value, or null if there is none.
     */
    private static Said any(@NonNull Said[] said, int at) {
        for (int i = at - 1; i >= 0; --i) {
            if (said[i] != null) {
                return said[i];
            }
        }
        for (int i = at + 1; i < said.length; ++i) {
            if (said[i] != null) {
                return said[i];
            }
        }
        return null;
    }

    private String agreeing(@NonNull String word, Said subject) {
        if (subject != null) {
            for (Map.Entry<String, Change> change : agree.entrySet()) {
                if (subject.traits().contains(change.getKey())) {
                    return change.getValue().of(word).orElse(word);
                }
            }
        }
        return word;
    }

    /**
     * What a hole is for.
     *
     * @param hole What is in it, in small letters.
     * @param values The names of all values.
     * @param main The value the text is mainly about, or null.
     * @return The value and how to say it, which may not exist, or null if it is another word.
     */
    private Use use(@NonNull String hole, @NonNull Set<String> values, String main) {
        if (values.contains(hole)) {
            return new Use(usual, hole);
        }
        if (main != null && ways.containsKey(hole)) {
            return new Use(hole, main);
        }
        Use out = null;
        for (String way : ways.keySet()) {
            if (hole.startsWith(way + "_")) {
                final Use use = new Use(way, hole.substring(way.length() + 1));
                if (values.contains(use.value())) {
                    return use;
                }
                out = use;
            }
        }
        return out;
    }

    /**
     * Say a value the usual way.
     *
     * @param value The value.
     * @return The text.
     */
    public String say(@NonNull Value value) {
        return say(value, usual).text();
    }

    private Said say(@NonNull Value value, String way) {
        return switch (value) {
            case Value.Named name -> say(name, way);
            case Value.Number number ->
                    new Said(written(number.amount()), Set.copyOf(traits(number.amount())));
            case Value.Text text -> new Said(text.text(), Set.of());
            case Value.Several all -> say(all, way);
        };
    }

    private Said say(@NonNull Value.Several all, String way) {
        final List<Said> each = new ArrayList<>();
        for (Value value : all.values()) {
            final boolean isLast = each.size() == all.values().size() - 1;
            each.add(say(value, isLast || others == null ? way : others));
        }
        if (each.size() == 1) {
            return each.getFirst();
        }
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < each.size(); ++i) {
            if (i > 0) {
                out.append(each.size() == 2 ? two : i == each.size() - 1 ? last : between);
            }
            out.append(each.get(i).text());
        }
        final Set<String> traits = new HashSet<>();
        several.forEach(form -> traits.addAll(form.features()));
        return new Said(out.toString(), traits);
    }

    private Said say(@NonNull Value.Named name, String way) {
        final List<NameForms.Written> written = written(name);
        final Set<String> traits = traits(name, written);
        final String text = name(name, written, null);
        for (Way one : ways.getOrDefault(way, List.of())) {
            if (traits.containsAll(one.traits())
                    && (one.starts().isEmpty() || fits(text, one.starts(), true))
                    && (one.ends().isEmpty() || fits(text, one.ends(), false))) {
                return new Said(
                        fill(one.say(), name, written),
                        one.as().isEmpty() ? traits : Set.copyOf(one.as()));
            }
        }
        return new Said(text, traits);
    }

    private String fill(
            @NonNull String say,
            @NonNull Value.Named name,
            @NonNull List<NameForms.Written> written) {
        final Matcher holes = HOLE.matcher(say);
        final StringBuilder out = new StringBuilder();
        while (holes.find()) {
            final Object about = name.about().get(holes.group(1));
            final String text =
                    switch (holes.group(1)) {
                        case NAME -> name(name, written, holes.group(2));
                        case COUNT -> written(BigDecimal.valueOf(name.count()));
                        default -> about == null ? "" : String.valueOf(about);
                    };
            holes.appendReplacement(out, Matcher.quoteReplacement(text));
        }
        return holes.appendTail(out).toString();
    }

    /**
     * The forms a name can have for as many as there are.
     *
     * @param name The name.
     * @return The forms.
     */
    private List<NameForms.Written> written(@NonNull Value.Named name) {
        final String word = String.valueOf(name.about().get(LanguageReader.KEY_NAME));
        final List<NameForms.Written> all = forms.of(word, name.about(), missing -> {});
        // Some languages have other forms for two than for five
        final Set<String> amount = traits(BigDecimal.valueOf(name.count()));
        final List<NameForms.Written> exact =
                all.stream()
                        .filter(one -> !Collections.disjoint(one.form().features(), amount))
                        .toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        final List<NameForms.Written> out =
                all.stream()
                        .filter(
                                one ->
                                        several.stream().anyMatch(one.form()::has)
                                                == (name.count() != 1))
                        .toList();
        return out.isEmpty() ? all : out;
    }

    private static String name(
            @NonNull Value.Named name, @NonNull List<NameForms.Written> written, String form) {
        if (form != null) {
            final Form wanted = Form.of(form);
            for (NameForms.Written one : written) {
                if (one.form().has(wanted)) {
                    return one.text();
                }
            }
        }
        return written.isEmpty()
                ? String.valueOf(name.about().get(LanguageReader.KEY_NAME))
                : written.getFirst().text();
    }

    private Set<String> traits(
            @NonNull Value.Named name, @NonNull List<NameForms.Written> written) {
        final Set<String> out = NameForms.shared(written);
        out.addAll(name.traits());
        name.about()
                .forEach(
                        (field, value) -> {
                            if (fields.contains(field) && value != Boolean.FALSE) {
                                out.add(field);
                            }
                            if (choices.contains(field)) {
                                out.add(String.valueOf(value));
                            }
                        });
        if (name.count() != 1) {
            out.add(COUNTED);
        }
        return out;
    }

    private Set<String> traits(@NonNull BigDecimal number) {
        final String text = plain(number);
        final Set<String> out = new HashSet<>();
        amounts.forEach(
                (trait, numbers) -> {
                    if (numbers.stream().anyMatch(one -> isLike(text, one))
                            && numbers.stream()
                                    .noneMatch(
                                            one ->
                                                    one.startsWith("!")
                                                            && isLike(text, one.substring(1)))) {
                        out.add(trait);
                    }
                });
        return out;
    }

    private static boolean isLike(@NonNull String number, @NonNull String pattern) {
        return pattern.startsWith("*")
                ? number.endsWith(pattern.substring(1))
                : number.equals(pattern);
    }

    private static String plain(@NonNull BigDecimal number) {
        return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
    }

    private String written(@NonNull BigDecimal number) {
        return plain(number).replace(".", decimal);
    }

    /**
     * Whether a text starts or ends like one of some others. Accents count as letters of their own
     * after what they are on, and so does what a Korean syllable ends in.
     *
     * @param text The text.
     * @param others The others, or ranges of letters such as {@code a-z}.
     * @param atStart Whether the start matters, or else the end.
     * @return True if it does.
     */
    private static boolean fits(
            @NonNull String text, @NonNull List<String> others, boolean atStart) {
        final String apart = apart(text);
        if (apart.isEmpty()) {
            return false;
        }
        final int letter = atStart ? apart.codePointAt(0) : apart.codePointBefore(apart.length());
        for (String other : others) {
            final String like = apart(other);
            final int[] range = like.codePoints().toArray();
            if (range.length == 3 && range[1] == '-') {
                if (letter >= range[0] && letter <= range[2]) {
                    return true;
                }
            } else if (atStart ? apart.startsWith(like) : apart.endsWith(like)) {
                return true;
            }
        }
        return false;
    }

    private static String apart(@NonNull String text) {
        return Normalizer.normalize(lower(text), Normalizer.Form.NFD);
    }

    private static String lower(@NonNull String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static boolean isUpper(@NonNull String text) {
        return Character.isUpperCase(text.codePointAt(0));
    }

    /**
     * Start a text with a capital: the one the language says, or else the usual one, if there is
     * one that only the start of a word is written with.
     *
     * @param text The text.
     * @return It, with a capital.
     */
    private String upper(@NonNull String text) {
        if (text.isEmpty()) {
            return text;
        }
        String start = null;
        for (String letters : capitals.keySet()) {
            if (text.startsWith(letters) && (start == null || letters.length() > start.length())) {
                start = letters;
            }
        }
        if (start != null) {
            return capitals.get(start) + text.substring(start.length());
        }
        final int first = text.codePointAt(0);
        return Character.toString(Character.toTitleCase(first))
                + text.substring(Character.charCount(first));
    }

    /**
     * What a name says about itself, for another name of the same thing: the same, but for the
     * forms only the first has.
     *
     * @param about What the usual name says about itself.
     * @param name The other name.
     * @return What the other says about itself, which can be changed.
     */
    public Map<String, Object> renamed(@NonNull Map<String, ?> about, @NonNull String name) {
        return forms.renamed(about, name);
    }

    /**
     * Put sentences after each other.
     *
     * @param texts The sentences.
     * @return The text.
     */
    public String join(@NonNull List<String> texts) {
        return String.join(sentences, texts);
    }

    /**
     * Whether what a line needs is true.
     *
     * @param need What it needs.
     * @param facts What is true.
     * @param values The values.
     * @return True if it is.
     */
    private boolean isTrue(
            @NonNull String need, @NonNull Set<String> facts, @NonNull Map<String, Value> values) {
        return facts.contains(need) || isAbout(need, values.keySet()) && has(need, values);
    }

    private boolean has(@NonNull String need, @NonNull Map<String, Value> values) {
        final int end = need.indexOf(OF);
        return say(values.get(need.substring(0, end)), null)
                .traits()
                .contains(need.substring(end + 1));
    }

    private static boolean isAbout(@NonNull String need, @NonNull Set<String> values) {
        final int end = need.indexOf(OF);
        return end > 0 && values.contains(need.substring(0, end));
    }

    /**
     * Choose what to say. Lines written for just such values go first, since the others may not be
     * right for them. Then come those not used yet, and of these the ones that need the most.
     *
     * @param lines The lines.
     * @param facts What is true.
     * @param values The values.
     * @param weight How much each fact counts that a line needs.
     * @param used The lines that were used before, the last of them last. This is changed.
     * @param roll Any number, which decides between lines that are as good.
     * @return A line, or empty if none fits.
     */
    public Optional<Line> choose(
            @NonNull List<Line> lines,
            @NonNull Set<String> facts,
            @NonNull Map<String, Value> values,
            @NonNull ToIntFunction<String> weight,
            @NonNull SequencedSet<Line> used,
            long roll) {
        final List<Line> fitting =
                best(
                        lines.stream()
                                .filter(
                                        line ->
                                                line.when().stream()
                                                        .allMatch(
                                                                need ->
                                                                        isTrue(
                                                                                need, facts,
                                                                                values)))
                                .toList(),
                        line ->
                                (int)
                                        line.when().stream()
                                                .filter(need -> !facts.contains(need))
                                                .count());
        if (fitting.isEmpty()) {
            return Optional.empty();
        }
        List<Line> fresh = fitting.stream().filter(line -> !used.contains(line)).toList();
        if (fresh.isEmpty()) {
            final Line latest = used.getLast();
            fitting.forEach(used::remove);
            fresh = fitting.stream().filter(line -> !line.equals(latest)).toList();
            if (fresh.isEmpty()) {
                fresh = fitting;
            }
        }
        final List<Line> closest = best(fresh, line -> line.when().stream().mapToInt(weight).sum());
        final Line out = closest.get((int) Math.floorMod(roll, (long) closest.size()));
        used.add(out);
        return Optional.of(out);
    }

    private static List<Line> best(@NonNull List<Line> lines, @NonNull ToIntFunction<Line> worth) {
        final int most = lines.stream().mapToInt(worth).max().orElse(0);
        return lines.stream().filter(line -> worth.applyAsInt(line) == most).toList();
    }

    /**
     * Find what is wrong with a line.
     *
     * @param line The line.
     * @param values The names of all values it can have.
     * @param main The value it is mainly about, or null.
     * @return What is wrong, as messages.
     */
    public List<String> check(@NonNull Line line, @NonNull Set<String> values, String main) {
        final List<String> out = new ArrayList<>();
        for (Line.Piece piece : line.pieces()) {
            if (piece instanceof Line.Fixed fixed) {
                if (hasBraces(fixed.text())) {
                    out.add(TextStrings.format("HOLE_BAD", fixed.text().strip()));
                }
                continue;
            }
            final Line.Hole hole = (Line.Hole) piece;
            final String text = lower(hole.text());
            final Use use = use(text, values, main);
            if (hole.of() != null && !values.contains(hole.of())
                    || use != null && !values.contains(use.value())
                    || use == null && (agree.isEmpty() || text.indexOf('_') >= 0)) {
                out.add(
                        TextStrings.format(
                                "HOLE_UNKNOWN",
                                hole.text(),
                                sorted(values),
                                sorted(ways.keySet())));
            } else if (use == null
                    && agree.values().stream().anyMatch(change -> change.of(text).isEmpty())) {
                out.add(TextStrings.format("HOLE_NO_FORM", hole.text(), sorted(values)));
            }
        }
        for (String need : line.when()) {
            if (isAbout(need, values) && !knowsTrait(need.substring(need.indexOf(OF) + 1))) {
                out.add(TextStrings.format("TRAIT_UNKNOWN", need.substring(need.indexOf(OF) + 1)));
            }
        }
        return out;
    }
}
