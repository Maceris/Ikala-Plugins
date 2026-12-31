package com.ikalagaming.rpg.pack;

import com.ikalagaming.content.ContentFolders;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A pack's {@value #FILE_NAME}: what it is and what it needs.
 *
 * @param id The pack's ID, which is also the namespace of what is in it.
 * @param kind What it is for.
 * @param version Its version.
 * @param needs The packs it needs, and which versions of each will do.
 * @param start Where a campaign starts, or null.
 * @param savesFrom The versions of this pack whose saves it can load, or null for the usual ones,
 *     see {@link #loadsSavesOf}.
 * @param credits The file in the pack that says who made it, or null.
 * @param needsPlugins Plugins that must be there for it to work.
 * @param folder The pack's folder.
 */
public record PackManifest(
        @NonNull String id,
        @NonNull PackKind kind,
        @NonNull Version version,
        @NonNull SortedMap<String, VersionRange> needs,
        Start start,
        VersionRange savesFrom,
        String credits,
        @NonNull List<String> needsPlugins,
        @NonNull Path folder) {

    /** The manifest's name. */
    public static final String FILE_NAME = "pack.yml";

    private static final String KEY_ID = "id";
    private static final String KEY_KIND = "kind";
    private static final String KEY_VERSION = "version";
    private static final String KEY_NEEDS = "needs";
    private static final String KEY_START = "start";
    private static final String KEY_MAP = "map";
    private static final String KEY_AREA = "area";
    private static final String KEY_PARTY = "party";
    private static final String KEY_SAVES_FROM = "saves-from";
    private static final String KEY_CREDITS = "credits";
    private static final String KEY_NEEDS_PLUGINS = "needs-plugins";

    /** What a manifest holds. */
    public static final Schema SCHEMA =
            Schema.of(
                    "a pack",
                    Field.text(KEY_ID, null, "Its ID, the name of its folder").asRequired(),
                    Field.choice(KEY_KIND, PackKind.RULESET.key(), "What it is", PackKind.keys())
                            .asRequired(),
                    Field.text(KEY_VERSION, null, "Its version, like 0.1.0").asRequired(),
                    Field.map(
                            KEY_NEEDS,
                            Field.text("range", null, "Which versions will do, like >=0.1 <0.2"),
                            "The packs it needs"),
                    Field.object(
                            KEY_START,
                            Schema.of(
                                    "a start",
                                    Field.text(KEY_MAP, null, "The map").asRequired(),
                                    Field.text(KEY_AREA, null, "An area on it").asRequired(),
                                    Field.textList(
                                            KEY_PARTY,
                                            null,
                                            "Who one plays, until characters can be made")),
                            "Where a campaign starts"),
                    Field.text(
                            KEY_SAVES_FROM,
                            null,
                            "The versions of this pack whose saves it can load"),
                    Field.text(KEY_CREDITS, null, "The file that says who made it"),
                    Field.textList(KEY_NEEDS_PLUGINS, null, "Plugins it needs"));

    /**
     * Where a campaign starts.
     *
     * @param map The map's ID.
     * @param area An area on it.
     * @param party The IDs of the blueprints of whom one plays.
     */
    public record Start(@NonNull String map, @NonNull String area, @NonNull List<String> party) {
        /** Makes the list unchangeable. */
        public Start {
            party = List.copyOf(party);
        }
    }

    /** Makes the lists unchangeable. */
    public PackManifest {
        needs = Collections.unmodifiableSortedMap(new TreeMap<>(needs));
        needsPlugins = List.copyOf(needsPlugins);
    }

    /**
     * Read a pack's manifest.
     *
     * @param folder The pack's folder.
     * @param problems Told about what is wrong.
     * @return The manifest, or empty if it can't be used.
     */
    public static Optional<PackManifest> read(@NonNull Path folder, @NonNull Problems problems) {
        final String name = folder.getFileName().toString();
        final PackFile file = PackFile.of(name, folder, folder.resolve(FILE_NAME));
        final int before = problems.errors().size();
        final Schema.Values values = PackYaml.read(file, SCHEMA, problems).orElse(null);
        if (values == null || problems.errors().size() > before) {
            return Optional.empty();
        }
        final String id = values.text(KEY_ID);
        if (!id.equals(name)) {
            problems.add(file, KEY_ID, ProblemKind.PACK_NOT_FOLDER, id, name);
        } else if (!ContentFolders.isValidId(id + ":x")) {
            problems.add(file, KEY_ID, ProblemKind.PACK_BAD_ID, id);
        }
        Version version = null;
        try {
            version = Version.parse(values.text(KEY_VERSION));
        } catch (IllegalArgumentException e) {
            problems.add(file, KEY_VERSION, ProblemKind.PACK_BAD_VERSION, values.text(KEY_VERSION));
        }
        final SortedMap<String, VersionRange> needs = new TreeMap<>();
        if (values.get(KEY_NEEDS) instanceof Map<?, ?> given) {
            given.forEach(
                    (other, range) ->
                            range(file, KEY_NEEDS + "." + other, String.valueOf(range), problems)
                                    .ifPresent(found -> needs.put(String.valueOf(other), found)));
        }
        final PackKind kind = PackKind.of(values.text(KEY_KIND));
        final Start start = startOf(values);
        if (kind == PackKind.CAMPAIGN && start == null) {
            problems.add(file, KEY_START, ProblemKind.PACK_NO_START);
        }
        final String saves = values.text(KEY_SAVES_FROM);
        final VersionRange savesFrom =
                saves == null ? null : range(file, KEY_SAVES_FROM, saves, problems).orElse(null);
        if (version == null || problems.errors().size() > before) {
            return Optional.empty();
        }
        return Optional.of(
                new PackManifest(
                        id,
                        kind,
                        version,
                        needs,
                        start,
                        savesFrom,
                        values.text(KEY_CREDITS),
                        values.texts(KEY_NEEDS_PLUGINS),
                        folder));
    }

    /**
     * Read a range of versions.
     *
     * @param file The manifest.
     * @param field The field it is in.
     * @param text The range.
     * @param problems Told if it isn't one.
     * @return The range, or empty if it isn't one.
     */
    private static Optional<VersionRange> range(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String text,
            @NonNull Problems problems) {
        try {
            return Optional.of(VersionRange.parse(text));
        } catch (IllegalArgumentException e) {
            problems.add(file, field, ProblemKind.PACK_BAD_RANGE, text);
            return Optional.empty();
        }
    }

    /**
     * Where the values say to start.
     *
     * @param values The manifest's values, already checked.
     * @return The start, or null.
     */
    private static Start startOf(@NonNull Schema.Values values) {
        return values.get(KEY_START) instanceof Map<?, ?> start
                ? new Start(
                        (String) start.get(KEY_MAP),
                        (String) start.get(KEY_AREA),
                        start.get(KEY_PARTY) instanceof List<?> party
                                ? party.stream().map(String::valueOf).toList()
                                : List.of())
                : null;
    }

    /**
     * Where in a pack a file's own kind of folder is. What replaces another pack's files is laid
     * out like a pack, two folders down.
     *
     * @param path The path of the file in its pack.
     * @return How many folders come before it.
     */
    public static int rootOf(@NonNull Path path) {
        return ContentFolders.OVERRIDES_FOLDER.equals(path.getName(0).toString()) ? 2 : 0;
    }

    /**
     * The manifest's file.
     *
     * @return The file.
     */
    public PackFile file() {
        return file(folder.resolve(FILE_NAME));
    }

    /**
     * A file in this pack.
     *
     * @param path Where it is.
     * @return The file.
     */
    public PackFile file(@NonNull Path path) {
        return PackFile.of(id, folder, path);
    }

    /**
     * A file in this pack, if it has it.
     *
     * @param path Where it is in the pack, such as {@code turns.yml}.
     * @return The file, or empty if there is none.
     */
    public Optional<PackFile> find(@NonNull String path) {
        final Path file = folder.resolve(path);
        return Files.isRegularFile(file) ? Optional.of(file(file)) : Optional.empty();
    }

    /**
     * Whether saves made with another version of this pack can be loaded with this one. Unless the
     * manifest says otherwise, those are the same version and earlier ones that differ only in the
     * last number.
     *
     * @param saved The version a save was made with.
     * @return True if they can.
     */
    public boolean loadsSavesOf(@NonNull Version saved) {
        if (saved.equals(version)) {
            return true;
        }
        if (savesFrom != null) {
            return savesFrom.allows(saved);
        }
        return saved.major() == version.major()
                && saved.minor() == version.minor()
                && saved.patch() < version.patch();
    }
}
