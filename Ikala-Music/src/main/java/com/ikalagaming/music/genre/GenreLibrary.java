package com.ikalagaming.music.genre;

import com.ikalagaming.music.synth.Patch;
import com.ikalagaming.music.theory.Scale;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The genres, instruments and harmony tables, read from the plugin and then from a folder whose
 * files replace or add to the plugin's.
 *
 * @param genres Genres by ID, in the order menus show them.
 * @param patches Instruments by name.
 * @param problems What couldn't be read, for showing to people.
 */
@Slf4j
public record GenreLibrary(
        @NonNull Map<String, Genre> genres,
        @NonNull Map<String, Patch> patches,
        @NonNull List<String> problems) {
    /** The end of a genre file's name. */
    public static final String GENRE_SUFFIX = ".genre.yml";

    /** The instruments' file name. */
    public static final String INSTRUMENTS = "instruments.yml";

    /** The harmony tables' file name. */
    public static final String HARMONY = "harmony.yml";

    /** Where the plugin's files are, in its jar. */
    private static final String RESOURCES = "music/";

    /** The file listing the plugin's genres, since a jar's folders can't be listed. */
    private static final String INDEX = RESOURCES + "genres.yml";

    /** The most energy or tension there is. */
    private static final double MOST = 10;

    /**
     * Read everything.
     *
     * @param folder A folder of files to read after the plugin's, or null for none.
     * @return The library. Files with mistakes are left out and listed in its problems.
     */
    public static GenreLibrary load(Path folder) {
        final Map<String, Object> harmony = new LinkedHashMap<>(resource(RESOURCES + HARMONY));
        final Map<String, Object> instruments =
                new LinkedHashMap<>(resource(RESOURCES + INSTRUMENTS));
        final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        for (Object id : (List<?>) resource(INDEX).get("genres")) {
            files.put(id.toString(), resource(RESOURCES + "genres/" + id + GENRE_SUFFIX));
        }
        final List<String> problems = new ArrayList<>();
        if (folder != null && Files.isDirectory(folder)) {
            readFolder(folder, harmony, instruments, files, problems);
        }
        final Map<String, Patch> patches = new LinkedHashMap<>();
        instruments.forEach(
                (name, values) -> {
                    try {
                        patches.put(name, Patch.of(name, Fields.map(values)));
                    } catch (RuntimeException e) {
                        problems.add(name + ": " + e.getMessage());
                    }
                });
        final Map<String, Genre> genres = new LinkedHashMap<>();
        files.forEach(
                (id, values) -> {
                    try {
                        genres.put(id, genre(id, new Fields(values), harmony, patches));
                    } catch (RuntimeException e) {
                        problems.add(id + ": " + e.getMessage());
                    }
                });
        problems.forEach(problem -> log.warn("Music file problem: {}", problem));
        return new GenreLibrary(genres, patches, List.copyOf(problems));
    }

    private static void readFolder(
            Path folder,
            Map<String, Object> harmony,
            Map<String, Object> instruments,
            Map<String, Map<String, Object>> files,
            List<String> problems) {
        final List<Path> found;
        try (Stream<Path> listed = Files.list(folder)) {
            found = listed.filter(file -> file.toString().endsWith(".yml")).sorted().toList();
        } catch (IOException e) {
            problems.add(folder + ": " + e.getMessage());
            return;
        }
        for (Path file : found) {
            final String name = file.getFileName().toString();
            try {
                final Map<String, Object> values = parse(Files.readString(file));
                if (HARMONY.equals(name)) {
                    harmony.putAll(values);
                } else if (INSTRUMENTS.equals(name)) {
                    instruments.putAll(values);
                } else if (name.endsWith(GENRE_SUFFIX)) {
                    files.put(name.substring(0, name.length() - GENRE_SUFFIX.length()), values);
                }
            } catch (IOException | RuntimeException e) {
                problems.add(name + ": " + e.getMessage());
            }
        }
    }

    private static Map<String, Object> parse(String text) {
        return Fields.map(new Yaml(new SafeConstructor(new LoaderOptions())).load(text));
    }

    private static Map<String, Object> resource(String path) {
        return parse(resourceText(path));
    }

    private static String resourceText(String path) {
        try (InputStream stream = GenreLibrary.class.getClassLoader().getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException("Missing from the plugin: " + path);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't read " + path, e);
        }
    }

    /**
     * Copy the plugin's files into a folder to edit. Files already there are left alone.
     *
     * @param folder The folder, made if missing.
     * @return How many files were written.
     * @throws IOException If one can't be written.
     */
    public static int copyTo(@NonNull Path folder) throws IOException {
        final Map<String, String> sources = new LinkedHashMap<>();
        sources.put(HARMONY, RESOURCES + HARMONY);
        sources.put(INSTRUMENTS, RESOURCES + INSTRUMENTS);
        for (Object id : (List<?>) resource(INDEX).get("genres")) {
            sources.put(id + GENRE_SUFFIX, RESOURCES + "genres/" + id + GENRE_SUFFIX);
        }
        Files.createDirectories(folder);
        int written = 0;
        for (Map.Entry<String, String> source : sources.entrySet()) {
            final Path target = folder.resolve(source.getKey());
            if (Files.notExists(target)) {
                Files.writeString(target, resourceText(source.getValue()));
                ++written;
            }
        }
        return written;
    }

    private static Genre genre(
            String id, Fields file, Map<String, Object> harmony, Map<String, Patch> patches) {
        final int beats = file.whole("beats", 4);
        final int stepsPerBeat = file.whole("stepsPerBeat", 4);
        final Map<Role, Part> parts = new EnumMap<>(Role.class);
        file.fields("parts")
                .values()
                .forEach(
                        (name, values) -> {
                            final Role role = Role.valueOf(name.toUpperCase(Locale.ROOT));
                            final Part part =
                                    part(
                                            role,
                                            new Fields(Fields.map(values)),
                                            beats * stepsPerBeat);
                            require(patches, part.patch());
                            if (!part.alt().isEmpty()) {
                                require(patches, part.alt());
                            }
                            parts.put(role, part);
                        });
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("no parts");
        }
        final List<Double> tempo = file.numbers("tempo");
        final List<Scale> scales = file.strings("scales").stream().map(Scale::named).toList();
        if (tempo.size() != 2 || scales.isEmpty()) {
            throw new IllegalArgumentException("needs a tempo range and at least one scale");
        }
        if (tempo.get(0) <= 0 || tempo.get(0) > tempo.get(1)) {
            throw new IllegalArgumentException("tempo goes from low to high, above 0: " + tempo);
        }
        final Fields habits = file.fields("habits");
        return new Genre(
                id,
                file.text("name", id),
                Family.valueOf(file.text("family", "loop").toUpperCase(Locale.ROOT)),
                tempo.get(0),
                tempo.get(1),
                file.yes("pulse", true),
                beats,
                stepsPerBeat,
                file.number("swing", 1),
                Math.pow(10, file.number("volume", 0) / 20),
                scales,
                file.whole("chordSize", 3),
                file.whole("barsPerChord", 1),
                file.whole("loopLength", 4),
                file.yes("cadence", false),
                file.strings("forms").stream().map(GenreLibrary::form).toList(),
                Borrowing.valueOf(file.text("borrowing", "none").toUpperCase(Locale.ROOT)),
                file.yes("modulates", false),
                file.number("expression", 0),
                odds(harmony, file.text("harmony", "minor")),
                file.whole("phraseBars", 8),
                file.whole("melodyBars", 1),
                file.yes("restful", false),
                habits.number("stay", 1),
                habits.number("contrast", 1),
                habits.number("return", 1),
                Map.copyOf(parts));
    }

    /** Reads a form like "1 4 1 1", which counts degrees from 1. */
    private static List<Integer> form(String text) {
        final List<Integer> form =
                Stream.of(text.trim().split(" +"))
                        .map(chord -> Integer.parseInt(chord) - 1)
                        .toList();
        if (form.size() % 4 != 0
                || form.stream().anyMatch(chord -> chord < 0 || chord >= Scale.SEVEN)) {
            throw new IllegalArgumentException(
                    "a form needs groups of four chords 1 to 7: " + text);
        }
        return form;
    }

    private static void require(Map<String, Patch> patches, String name) {
        if (!patches.containsKey(name)) {
            throw new IllegalArgumentException("no instrument named " + name);
        }
    }

    private static Map<Integer, Map<Integer, Double>> odds(
            Map<String, Object> harmony, String name) {
        if (!harmony.containsKey(name)) {
            throw new IllegalArgumentException("no harmony named " + name);
        }
        final Map<Integer, Map<Integer, Double>> odds = new LinkedHashMap<>();
        Fields.map(harmony.get(name))
                .forEach(
                        (from, row) -> {
                            final Map<Integer, Double> next = new LinkedHashMap<>();
                            Fields.map(row)
                                    .forEach(
                                            (to, weight) ->
                                                    next.put(
                                                            degree(to),
                                                            ((Number) weight).doubleValue()));
                            odds.put(degree(from), next);
                        });
        return odds;
    }

    /** Reads a chord of a harmony table, which counts degrees from 1. */
    private static Integer degree(String chord) {
        final Integer degree = Integer.valueOf(chord);
        if (degree < 1 || degree > Scale.SEVEN) {
            throw new IllegalArgumentException("harmony has chords 1 to 7, not " + chord);
        }
        return degree;
    }

    private static Part part(Role role, Fields file, int stepsPerBar) {
        final List<Double> energy = file.numbers("energy");
        final List<Double> range = file.numbers("range");
        if (range.size() > 1 && range.get(0) > range.get(1)) {
            throw new IllegalArgumentException(role + " range goes from low to high: " + range);
        }
        final Style style = Style.named(role, file.text("style", ""));
        final List<Part.Pattern> patterns = new ArrayList<>();
        for (Object value : file.list("patterns")) {
            final Fields pattern = new Fields(Fields.map(value));
            final String grid = pattern.text("grid", "").replace(" ", "");
            if (grid.isEmpty() || grid.length() % stepsPerBar != 0) {
                throw new IllegalArgumentException(
                        role + " pattern isn't a whole number of bars: " + grid);
            }
            patterns.add(new Part.Pattern(pattern.number("energy", MOST / 2), grid));
        }
        if (role.isDrum() && patterns.isEmpty() && style != Style.FIELD) {
            throw new IllegalArgumentException(role + " needs patterns");
        }
        return new Part(
                role,
                file.text("patch", ""),
                style,
                energy.isEmpty() ? 0 : energy.get(0),
                energy.size() < 2 ? MOST : energy.get(1),
                range.size() < 2 ? 0 : range.get(0).intValue(),
                range.size() < 2 ? 0 : range.get(1).intValue(),
                (float) file.number("level", 1),
                (float) file.number("pan", 0),
                (float) file.number("reverb", 0.15),
                (float) file.number("delay", 0),
                (float) file.number("duck", 0),
                (float) file.number("amp", 0),
                (float) file.number("ring", 0),
                file.text("alt", ""),
                List.copyOf(patterns));
    }

    /**
     * Reads values from a parsed file, with defaults.
     *
     * @param values The values by key.
     */
    private record Fields(Map<String, Object> values) {
        static Map<String, Object> map(Object value) {
            if (value == null) {
                return Map.of();
            }
            if (!(value instanceof Map<?, ?> read)) {
                throw new IllegalArgumentException("expected keys and values, not " + value);
            }
            final Map<String, Object> map = new LinkedHashMap<>();
            read.forEach((key, item) -> map.put(String.valueOf(key), item));
            return map;
        }

        Fields fields(String key) {
            return new Fields(map(values.get(key)));
        }

        List<?> list(String key) {
            return read(key, List.class, List.of(), "a list");
        }

        List<Double> numbers(String key) {
            return list(key).stream().map(value -> ((Number) value).doubleValue()).toList();
        }

        List<String> strings(String key) {
            return list(key).stream().map(String::valueOf).toList();
        }

        String text(String key, String otherwise) {
            return values.containsKey(key) ? String.valueOf(values.get(key)) : otherwise;
        }

        double number(String key, double otherwise) {
            return read(key, Number.class, otherwise, "a number").doubleValue();
        }

        /** A count, which is at least 1. */
        int whole(String key, int otherwise) {
            final double value = number(key, otherwise);
            if (value < 1 || value != Math.rint(value)) {
                throw new IllegalArgumentException(
                        key + " needs to be a whole number from 1, not " + value);
            }
            return (int) value;
        }

        boolean yes(String key, boolean otherwise) {
            return read(key, Boolean.class, otherwise, "true or false");
        }

        private <T> T read(String key, Class<T> type, T otherwise, String wanted) {
            final Object value = values.get(key);
            if (value == null) {
                return otherwise;
            }
            if (!type.isInstance(value)) {
                throw new IllegalArgumentException(key + " needs to be " + wanted + ": " + value);
            }
            return type.cast(value);
        }
    }
}
