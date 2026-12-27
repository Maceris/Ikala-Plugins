package com.ikalagaming.rpg.pack;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the YAML files packs are written in. Plain words stay words: only {@code true} and {@code
 * false} are read as yes or no, and only ordinary decimal numbers as numbers. Standard YAML also
 * takes {@code on}, {@code no}, {@code 1:30} and dates, which would break {@code on: table}.
 */
public final class PackYaml {

    /** The ending of pack files. */
    public static final String EXTENSION = ".yml";

    /** How deep lists and objects may nest. A list can hold itself, so this also stops those. */
    private static final int MAX_DEPTH = 32;

    /** The few plain words that aren't text. */
    private static final class PlainResolver extends Resolver {
        @Override
        protected void addImplicitResolvers() {
            addImplicitResolver(Tag.BOOL, Pattern.compile("true|false"), "tf");
            addImplicitResolver(Tag.INT, Pattern.compile("[-+]?(?:0|[1-9]\\d*)"), "-+0123456789");
            addImplicitResolver(
                    Tag.FLOAT, Pattern.compile("[-+]?(?:0|[1-9]\\d*)\\.\\d+"), "-+0123456789");
            addImplicitResolver(Tag.NULL, Pattern.compile("~|null|"), "~n\0");
            addImplicitResolver(Tag.NULL, Pattern.compile("^$"), null);
        }
    }

    /**
     * Read a file.
     *
     * @param file The file.
     * @param problems Told if it can't be read.
     * @return What it holds, which is nothing for an empty file, or empty if it can't be read.
     */
    public static Optional<Map<String, Object>> read(
            @NonNull PackFile file, @NonNull Problems problems) {
        final LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        final DumperOptions dumper = new DumperOptions();
        final Yaml yaml =
                new Yaml(
                        new SafeConstructor(options),
                        new Representer(dumper),
                        dumper,
                        options,
                        new PlainResolver());
        try (Reader reader = Files.newBufferedReader(file.path(), StandardCharsets.UTF_8)) {
            final Object root = yaml.load(reader);
            if (root == null) {
                return Optional.of(Map.of());
            }
            if (root instanceof Map<?, ?> map) {
                return Optional.of(plainMap(map, 0));
            }
            problems.add(file, "", ProblemKind.FILE_NOT_FIELDS);
        } catch (MarkedYAMLException e) {
            problems.add(
                    file,
                    "",
                    ProblemKind.FILE_BAD_YAML,
                    e.getProblemMark() == null ? "?" : e.getProblemMark().getLine() + 1,
                    e.getProblem());
        } catch (YAMLException e) {
            problems.add(file, "", ProblemKind.FILE_BAD_YAML, "?", e.getMessage());
        } catch (IOException e) {
            problems.add(file, "", ProblemKind.FILE_UNREADABLE, e.getMessage());
        }
        return Optional.empty();
    }

    /**
     * Read a file through a schema. Bad and unknown fields are noted and left out.
     *
     * @param file The file.
     * @param schema What it may hold.
     * @param problems Told about what is wrong.
     * @return The values, or empty if the file can't be read or lacks something it needs.
     */
    public static Optional<Schema.Values> read(
            @NonNull PackFile file, @NonNull Schema schema, @NonNull Problems problems) {
        return read(file, problems).map(raw -> values(file, "", raw, schema, problems));
    }

    /**
     * Read part of a file through a schema. Bad and unknown fields are noted and left out.
     *
     * @param file The file.
     * @param prefix What goes before the names of fields in messages, such as {@code things.mug.}.
     * @param raw The part.
     * @param schema What it may hold.
     * @param problems Told about what is wrong.
     * @return The values.
     */
    public static Schema.Values values(
            @NonNull PackFile file,
            @NonNull String prefix,
            @NonNull Map<String, Object> raw,
            @NonNull Schema schema,
            @NonNull Problems problems) {
        final Schema.Values values = schema.read(raw);
        for (Schema.Problem problem : values.problems()) {
            final String field = prefix + problem.field();
            if (problem.error()) {
                problems.add(file, field, ProblemKind.FIELD_BAD, problem.message());
            } else {
                problems.add(
                        file,
                        field,
                        ProblemKind.FIELD_UNKNOWN,
                        String.join(
                                ", ",
                                holding(schema, problem.field()).fields().stream()
                                        .map(Field::name)
                                        .toList()));
            }
        }
        return values;
    }

    /**
     * The schema of the object that holds a field.
     *
     * @param schema The schema the path starts in.
     * @param path Where the field is, such as {@code things.mug.trun}.
     * @return The schema, such as that of a thing.
     */
    private static Schema holding(@NonNull Schema schema, @NonNull String path) {
        for (Field field : schema.fields()) {
            if (!path.startsWith(field.name())) {
                continue;
            }
            String rest = path.substring(field.name().length());
            Field inner = field;
            while (inner.shape() != null && inner.shape().element() != null) {
                // Past the item's number or key. A key may be a period itself
                final int end = rest.startsWith("[") ? rest.indexOf(']') + 1 : rest.indexOf('.', 2);
                if (end <= 0) {
                    return schema;
                }
                rest = rest.substring(end);
                inner = inner.shape().element();
            }
            final Schema within = inner.shape() == null ? null : inner.shape().objectSchema();
            if (within != null && rest.startsWith(".")) {
                return holding(within, rest.substring(1));
            }
        }
        return schema;
    }

    /**
     * An object with text for its keys, all the way down.
     *
     * @param map The object as parsed.
     * @param depth How deep it is.
     * @return The object.
     */
    private static Map<String, Object> plainMap(@NonNull Map<?, ?> map, int depth) {
        final Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            out.put(String.valueOf(entry.getKey()), plain(entry.getValue(), depth + 1));
        }
        return out;
    }

    /**
     * A value with text for the keys of the objects in it.
     *
     * @param value The value as parsed.
     * @param depth How deep it is.
     * @return The value.
     */
    private static Object plain(Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new YAMLException("nested more than " + MAX_DEPTH + " deep");
        }
        if (value instanceof Map<?, ?> map) {
            return plainMap(map, depth);
        }
        if (value instanceof List<?> list) {
            final List<Object> out = new ArrayList<>();
            for (Object item : list) {
                out.add(plain(item, depth + 1));
            }
            return out;
        }
        return value;
    }

    private PackYaml() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
