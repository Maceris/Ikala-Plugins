package com.ikalagaming.dialog;

import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.oneOrMore;
import static com.ikalagaming.util.schema.Nested.oneOrMoreTexts;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * How one language words a line or a reply of a dialog.
 *
 * @param pick What a menu calls a reply, or null.
 * @param also What else one can type to pick it.
 * @param note What whoever translates it should know, or null.
 * @param ways The ways to say it, any of which will do. A reply without any isn't said aloud.
 * @param todo What is still to be done about it, or null.
 */
public record Words(
        String pick,
        @NonNull List<String> also,
        String note,
        @NonNull List<Way> ways,
        String todo) {

    /** In a file, what a menu calls it. */
    public static final String KEY_PICK = "pick";

    /** In a file, the ways to say it. */
    public static final String KEY_LINES = "lines";

    /** In a file, what has to be true for a way to say it. */
    public static final String KEY_WHEN = "when";

    /** In a file, what several people say one after the other. */
    public static final String KEY_SCRIPT = "script";

    /** In a file, what else can be typed to pick it. */
    public static final String KEY_ALSO = "also";

    /** In a file, what translators should know. */
    public static final String KEY_NOTE = "note";

    /** In a file, what is said. */
    public static final String KEY_TEXT = "text";

    /** In a file, what is still to be done. */
    public static final String KEY_TODO = "todo";

    private static final String KEY_ADD = "add";

    /** Makes the lists unchangeable. */
    public Words {
        also = List.copyOf(also);
        ways = List.copyOf(ways);
    }

    /**
     * One way to say something.
     *
     * @param field Where in the file it is.
     * @param when The facts that have to be true for it.
     * @param said What is said, one after the other.
     */
    public record Way(@NonNull String field, @NonNull List<String> when, @NonNull List<Said> said) {
        /** Makes the lists unchangeable. */
        public Way {
            when = List.copyOf(when);
            said = List.copyOf(said);
        }
    }

    /**
     * What one person says.
     *
     * @param who Their role, or null for whoever the line or reply is by.
     * @param text What they say. It can have holes for names.
     */
    public record Said(String who, @NonNull String text) {}

    /**
     * Several ways to say something.
     *
     * @param inner The kinds of them there can be besides a text.
     * @return The field.
     */
    private static Field ways(@NonNull Field... inner) {
        final Field[] all = new Field[inner.length + 1];
        all[0] = Field.text("text", null, "What is said");
        System.arraycopy(inner, 0, all, 1, inner.length);
        return Field.list(
                KEY_LINES, Field.union("way", "One way", all), "Ways to say it, any of which do");
    }

    private static Field way(@NonNull Field... more) {
        final Field[] all = new Field[more.length + 3];
        all[0] =
                Field.union(
                        KEY_WHEN,
                        "What has to be true for it",
                        Field.text("one", null, "One"),
                        Field.textList("several", null, "Several"));
        all[1] = Field.text(KEY_TEXT, null, "What is said");
        all[2] =
                Field.list(
                        KEY_SCRIPT,
                        Field.map("line", Field.text("text", null, "It"), "Who says what"),
                        "What several people say in turn");
        System.arraycopy(more, 0, all, 3, more.length);
        return Field.object("way", Schema.of("a way to say it", all), "One way");
    }

    private static final Field[] FIELDS = {
        Field.text(KEY_PICK, null, "What a menu calls it"),
        Field.textList(KEY_ALSO, null, "What else can be typed"),
        Field.text(KEY_NOTE, null, "What translators should know"),
        // A group's ways can't have groups again
        ways(way(ways(way()))),
        Field.text(KEY_TODO, null, "What is still to be done")
    };

    /** The words of a line or a reply. */
    private static final Schema SCHEMA = Schema.of("words", FIELDS);

    /** The words of a pool. */
    private static final Schema POOL =
            Schema.of(
                    "a pool",
                    Stream.concat(
                                    Arrays.stream(FIELDS),
                                    Stream.of(
                                            Field.flag(
                                                    KEY_ADD,
                                                    false,
                                                    "Joins the lines there are already")))
                            .toArray(Field[]::new));

    /**
     * What a file with the words of a dialog can hold.
     *
     * @param names The names in it.
     * @return The schema.
     */
    public static Schema schema(@NonNull Collection<String> names) {
        return schema(names, SCHEMA);
    }

    /**
     * What a file with {@link Pools pools} can hold.
     *
     * @param names The names in it.
     * @return The schema.
     */
    public static Schema poolSchema(@NonNull Collection<String> names) {
        return schema(names, POOL);
    }

    private static Schema schema(@NonNull Collection<String> names, @NonNull Schema words) {
        return Schema.of(
                "words",
                names.stream()
                        .map(
                                name ->
                                        Field.union(
                                                name,
                                                "The words of a line or reply",
                                                Field.text("text", null, "The only way to say it"),
                                                Field.object("words", words, "Its words")))
                        .toArray(Field[]::new));
    }

    /**
     * Read the words of a line or a reply.
     *
     * @param dialog The ID of its dialog.
     * @param name What it is called.
     * @param given What the file says, once {@link #schema} has gone over it.
     * @param told Told about whatever is wrong.
     * @return The words that are good.
     */
    public static Words read(
            @NonNull String dialog, @NonNull String name, Object given, @NonNull Told told) {
        if (given instanceof String text) {
            return new Words(
                    null,
                    List.of(),
                    null,
                    List.of(new Way(name, List.of(), List.of(new Said(null, text)))),
                    null);
        }
        final Map<String, Object> all = fields(given);
        final List<Way> ways = new ArrayList<>();
        read(dialog, name, all, List.of(), told, ways);
        return new Words(
                (String) all.get(KEY_PICK),
                oneOrMoreTexts(all.get(KEY_ALSO)),
                (String) all.get(KEY_NOTE),
                ways,
                (String) all.get(KEY_TODO));
    }

    /**
     * Whether what a file says about a pool only adds to the lines there are already.
     *
     * @param given What the file says, once {@link #poolSchema} has gone over it.
     * @return True if so, rather than taking their place.
     */
    public static boolean isAdded(Object given) {
        return Boolean.TRUE.equals(fields(given).get(KEY_ADD));
    }

    /**
     * These with the ways of others too.
     *
     * @param others The others. Whatever these lack besides ways is also theirs.
     * @return All of them.
     */
    public Words with(@NonNull Words others) {
        final List<String> allAlso = new ArrayList<>(also);
        allAlso.addAll(others.also);
        final List<Way> allWays = new ArrayList<>(ways);
        allWays.addAll(others.ways);
        return new Words(
                pick == null ? others.pick : pick,
                allAlso,
                note == null ? others.note : note,
                allWays,
                todo == null ? others.todo : todo);
    }

    /**
     * Read several ways.
     *
     * @param dialog The ID of the dialog.
     * @param field What they are in.
     * @param given What has them.
     * @param needs What all of them need.
     * @param told Told about whatever is wrong.
     * @param out Gets the ways.
     */
    private static void read(
            @NonNull String dialog,
            @NonNull String field,
            @NonNull Map<String, Object> given,
            @NonNull List<String> needs,
            @NonNull Told told,
            @NonNull List<Way> out) {
        final List<?> all = oneOrMore(given.get(KEY_LINES));
        for (int i = 0; i < all.size(); ++i) {
            final String at = field + "." + KEY_LINES + "[" + i + "]";
            if (all.get(i) instanceof String text) {
                out.add(new Way(at, needs, List.of(new Said(null, text))));
                continue;
            }
            final Map<String, Object> way = fields(all.get(i));
            final List<String> when = new ArrayList<>(needs);
            when.addAll(oneOrMoreTexts(way.get(KEY_WHEN)));
            int kinds = 0;
            for (String key : List.of(KEY_TEXT, KEY_SCRIPT, KEY_LINES)) {
                kinds += way.containsKey(key) ? 1 : 0;
            }
            if (kinds != 1) {
                told.error(dialog, at, "WAY_ONE_OF");
            } else if (way.get(KEY_TEXT) instanceof String text) {
                out.add(new Way(at, when, List.of(new Said(null, text))));
            } else if (way.containsKey(KEY_LINES)) {
                read(dialog, at, way, when, told, out);
            } else {
                out.add(new Way(at, when, script(dialog, at, way.get(KEY_SCRIPT), told)));
            }
        }
    }

    private static List<Said> script(
            @NonNull String dialog, @NonNull String field, Object given, @NonNull Told told) {
        final List<Said> out = new ArrayList<>();
        for (Object one : oneOrMore(given)) {
            final Map<String, Object> line = fields(one);
            if (line.size() != 1) {
                told.error(dialog, field + "." + KEY_SCRIPT, "SCRIPT_ONE");
            }
            line.forEach((who, text) -> out.add(new Said(who, String.valueOf(text))));
        }
        return out;
    }
}
