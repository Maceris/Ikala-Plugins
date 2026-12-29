package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.textcommand.Line;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads pools of lines. One can be a single text, a list of lines, or a note for translators with
 * the lines.
 */
public final class Lines {

    /** In a pool, what is going on and what the line is meant to do, such as a joke. */
    public static final String KEY_NOTE = "note";

    /** In a pool, the lines. */
    public static final String KEY_LINES = "lines";

    /** In a line, what has to be true, and is told by it. */
    public static final String KEY_WHEN = "when";

    private static final String KEY_TEXT = "text";

    /** A line that needs something to be true. */
    private static final Schema LINE =
            Schema.of(
                    "a line",
                    Field.textList(KEY_WHEN, null, "What has to be true, and is told by it"),
                    Field.text(KEY_TEXT, null, "The line").asRequired());

    /**
     * A line and where it is.
     *
     * @param field The field it is in.
     * @param line The line.
     */
    public record Found(@NonNull String field, @NonNull Line line) {}

    /**
     * Read a pool.
     *
     * @param file The file it is in.
     * @param pool What it is called.
     * @param raw What the file says.
     * @param isWhole Whether one of the lines has to fit whatever is true.
     * @param problems Told about whatever is wrong.
     * @return The good lines.
     */
    public static List<Found> read(
            @NonNull PackFile file,
            @NonNull String pool,
            Object raw,
            boolean isWhole,
            @NonNull Problems problems) {
        final List<Found> out = new ArrayList<>();
        final Object lines;
        String prefix = pool;
        if (raw instanceof Map<?, ?> fields) {
            for (Object key : fields.keySet()) {
                if (!Set.of(KEY_NOTE, KEY_LINES).contains(key)) {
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
            lines = fields.get(KEY_LINES);
            prefix = pool + "." + KEY_LINES;
        } else {
            lines = raw;
        }
        if (lines instanceof List<?> several) {
            for (int i = 0; i < several.size(); ++i) {
                line(file, prefix + "[" + i + "]", several.get(i), problems, out);
            }
        } else if (lines != null) {
            line(file, prefix, lines, problems, out);
        }
        if (isWhole && out.stream().noneMatch(found -> found.line().when().isEmpty())) {
            problems.add(file, pool, ProblemKind.POOL_NO_DEFAULT);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void line(
            @NonNull PackFile file,
            @NonNull String field,
            Object raw,
            @NonNull Problems problems,
            @NonNull List<Found> out) {
        if (raw instanceof String text) {
            out.add(new Found(field, new Line(List.of(), text)));
        } else if (raw instanceof Map<?, ?> given) {
            final Schema.Values line =
                    PackYaml.values(file, field + ".", (Map<String, Object>) given, LINE, problems);
            if (line.errors().isEmpty()) {
                out.add(new Found(field, new Line(line.texts(KEY_WHEN), line.text(KEY_TEXT))));
            }
        } else {
            problems.add(file, field, ProblemKind.LINE_BAD);
        }
    }

    private Lines() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
