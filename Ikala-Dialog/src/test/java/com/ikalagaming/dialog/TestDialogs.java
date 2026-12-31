package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Nested;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import org.yaml.snakeyaml.Yaml;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/** Dialogs for a game where conditions and effects are just texts, and what is wrong with them. */
final class TestDialogs implements DialogGame<String, String> {

    /** A condition that is no good. */
    static final String NONSENSE = "nonsense";

    /** The pack that IDs without one belong to. */
    private static final String PACK = "town:";

    private static final Schema SCHEMA =
            DialogReader.schema(
                    Schema.of("an effect", Field.text("give", null, "What is given").asRequired()));

    /** What was wrong, as the dialog, the field and the message. */
    final List<String> errors = new ArrayList<>();

    /** What is probably wrong, written the same way. */
    final List<String> warnings = new ArrayList<>();

    private final Map<String, Dialog<String, String>> own = new TreeMap<>();

    /** Hears what is wrong. */
    final Told told =
            (dialog, field, isError, message) ->
                    (isError ? errors : warnings).add(dialog + " " + field + ": " + message);

    /**
     * Read a dialog.
     *
     * @param id Its ID.
     * @param text What its file says.
     * @return This.
     */
    TestDialogs with(@NonNull String id, @NonNull String text) {
        final Schema.Values values = SCHEMA.read(yaml(text));
        assertEquals(List.of(), values.errors());
        own.put(
                id,
                new DialogReader<>(
                                id, this, name -> name.indexOf(':') < 0 ? PACK + name : name, told)
                        .read(Nested.fields(values.given())));
        return this;
    }

    /**
     * Put them together.
     *
     * @return All of them.
     */
    SortedMap<String, Dialog<String, String>> join() {
        return DialogReader.join(own, told);
    }

    /**
     * Put them together and check how they go.
     *
     * @return All of them.
     */
    SortedMap<String, Dialog<String, String>> check() {
        final SortedMap<String, Dialog<String, String>> out = join();
        new DialogChecker<>(out, told).check();
        return out;
    }

    /**
     * Read words.
     *
     * @param id The ID of their dialog.
     * @param text What their file says.
     * @return The words by name.
     */
    Map<String, Words> words(@NonNull String id, @NonNull String text) {
        final Map<String, Object> raw = yaml(text);
        final Schema.Values values = Words.schema(raw.keySet()).read(raw);
        assertEquals(List.of(), values.errors());
        final Map<String, Words> out = new TreeMap<>();
        Nested.fields(values.given())
                .forEach((name, given) -> out.put(name, Words.read(id, name, given, told)));
        return out;
    }

    /**
     * Read the words of a pool.
     *
     * @param text What a file says about it.
     * @return The words.
     */
    Words pool(@NonNull String text) {
        final Schema.Values values = Words.poolSchema(Set.of("pool")).read(yaml("pool: " + text));
        assertEquals(List.of(), values.errors());
        return Words.read("town:it", "pool", Nested.fields(values.given()).get("pool"), told);
    }

    private static Map<String, Object> yaml(@NonNull String text) {
        return new Yaml().load(text);
    }

    @Override
    public String test(@NonNull String field, @NonNull String text, @NonNull Set<String> roles) {
        if (NONSENSE.equals(text)) {
            errors.add(field + " " + text);
            return null;
        }
        return text;
    }

    @Override
    public List<String> check(@NonNull String field, @NonNull String name) {
        if (NONSENSE.equals(name)) {
            errors.add(field + " " + name);
            return List.of();
        }
        return List.of("good", "bad");
    }

    @Override
    public boolean canFind(@NonNull String field, @NonNull String name) {
        if (NONSENSE.equals(name)) {
            errors.add(field + " " + name);
        }
        return !NONSENSE.equals(name);
    }

    @Override
    public String effect(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        return "give " + given.get("give");
    }

    /** Giving everything away takes a while, and a slap is the end of it. */
    @Override
    public After after(@NonNull String effect) {
        return switch (effect) {
            case "give everything" -> After.CONVERSATION;
            case "give slap" -> After.NOTHING;
            default -> After.ANYTHING;
        };
    }
}
