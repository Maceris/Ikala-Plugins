package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.content.KvtRenames;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.texgraph.TextureInstance;
import com.ikalagaming.graphics.asset.MaterialText;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.annotation.Nullable;

/**
 * Renaming or moving a file within its root, with every reference to it in the indexed folders
 * rewritten. A plan says what will change before anything does; applying it writes the rewritten
 * files and moves the files, putting everything back if a step fails. There are no redirects: what
 * isn't indexed, like code and plugins that aren't loaded, isn't rewritten.
 */
public final class Renames {
    /** Labels of references written as paths relative to the naming file's folder. */
    private static final List<String> RELATIVE =
            List.of(
                    EditorTypes.SHARED_PARAMETERS,
                    EditorTypes.SUBGRAPH_LABEL,
                    EditorTypes.IMAGE,
                    EditorTypes.PARENT_LABEL);

    /** Keys naming an image: an image node's, a texture parameter's, and a material's. */
    private static final List<String> IMAGE_KEYS =
            List.of(
                    "file",
                    "value",
                    MaterialText.TEXTURE_BASE_COLOR,
                    MaterialText.TEXTURE_NORMAL,
                    MaterialText.TEXTURE_PACKED,
                    MaterialText.TEXTURE_EMISSIVE);

    /** Graph and instance keys holding folders relative to the file's folder. */
    private static final List<String> FOLDER_KEYS = List.of("data", "maps");

    /** The prefix of a subgraph node's type. */
    private static final String SUBGRAPH = "subgraph:";

    /** A shipped file's extension. */
    private static final String IKA = ".ika";

    /** A content file's extension. */
    private static final String KVT = ".kvt";

    /** Not made. */
    private Renames() {}

    /**
     * A file moved.
     *
     * @param from Where it is.
     * @param to Where it goes.
     */
    public record Move(@NonNull Path from, @NonNull Path to) {}

    /**
     * A file's text rewritten.
     *
     * @param file The file, where it is now.
     * @param before Its text now.
     * @param after Its new text.
     * @param what What changes in it, for the dialog.
     */
    public record Change(
            @NonNull Path file,
            @NonNull String before,
            @NonNull String after,
            @NonNull List<String> what) {}

    /**
     * What a rename will do.
     *
     * @param file The file renamed.
     * @param target Its new path.
     * @param moves The files moved, it first.
     * @param changes The files rewritten.
     * @param warnings What may break, for the dialog.
     * @param refusals Why it can't be done; empty if it can.
     */
    public record Plan(
            @NonNull Path file,
            @NonNull Path target,
            @NonNull List<Move> moves,
            @NonNull List<Change> changes,
            @NonNull List<String> warnings,
            @NonNull List<String> refusals) {
        /**
         * Whether it can be applied.
         *
         * @return True if nothing refuses it.
         */
        public boolean canApply() {
            return refusals.isEmpty();
        }

        /**
         * Where a file is after the rename.
         *
         * @param path A file's path before.
         * @return Its path after.
         */
        public Path after(@NonNull Path path) {
            final Path normal = path.toAbsolutePath().normalize();
            for (Move move : moves) {
                if (move.from().equals(normal)) {
                    return move.to();
                }
            }
            return normal;
        }
    }

    /** Builds a plan. */
    private static final class Planner {
        /** The index. */
        private final AssetIndex.Snapshot snapshot;

        /** Whether a file has changes not saved. */
        private final Predicate<Path> unsaved;

        /** The files moved, by where they are. */
        private final Map<Path, Path> moves = new LinkedHashMap<>();

        /** Each rewritten file's text so far, by where it is. */
        private final Map<Path, String> texts = new LinkedHashMap<>();

        /** What changes in each rewritten file. */
        private final Map<Path, List<String>> what = new LinkedHashMap<>();

        /** What may break. */
        private final List<String> warnings = new ArrayList<>();

        /** Why it can't be done. */
        private final List<String> refusals = new ArrayList<>();

        Planner(AssetIndex.Snapshot snapshot, Predicate<Path> unsaved) {
            this.snapshot = snapshot;
            this.unsaved = unsaved;
        }

        /**
         * A file's text, as rewritten so far.
         *
         * @param file The file.
         * @return Its text, or null if it can't be read.
         */
        private @Nullable String text(Path file) {
            final String known = texts.get(file);
            if (known != null) {
                return known;
            }
            try {
                return Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                refusals.add(name(file) + " can't be read: " + e.getMessage());
                return null;
            }
        }

        /**
         * Note a file's new text.
         *
         * @param file The file.
         * @param text Its text.
         * @param change What changed.
         */
        private void rewrite(Path file, String text, String change) {
            texts.put(file, text);
            what.computeIfAbsent(file, f -> new ArrayList<>()).add(change);
        }

        /**
         * Add a file to move, refusing if its new place is taken.
         *
         * @param from Where it is.
         * @param to Where it goes.
         */
        private void move(Path from, Path to) {
            if (Files.exists(to) && !sameFile(from, to)) {
                refusals.add(name(to) + " already exists");
            }
            moves.put(from, to);
        }

        /**
         * Plan a rename.
         *
         * @param file The file.
         * @param target Its new path.
         * @return The plan.
         */
        Plan plan(Path file, Path target) {
            final AssetIndex.Entry entry = snapshot.entry(file);
            if (entry == null) {
                refusals.add(name(file) + " isn't indexed");
                return done(file, target);
            }
            // Compared as written: Windows paths ignore case, and Stone.png to stone.png renames
            if (file.toString().equals(target.toString())) {
                refusals.add("The new name is the same as the old one");
                return done(file, target);
            }
            final AssetIndex.Entry becomes = snapshot.classify(target);
            if (becomes == null || becomes.root() != entry.root()) {
                refusals.add(
                        "It can only move within its root, "
                                + snapshot.roots().get(entry.root()).folder().getFileName());
                return done(file, target);
            }
            if (!becomes.type().equals(entry.type())) {
                refusals.add(
                        "At "
                                + name(target)
                                + " it would be a "
                                + becomes.type()
                                + ", not a "
                                + entry.type()
                                + "; keep its folder and extension");
                return done(file, target);
            }
            move(file, target);
            companions(entry, becomes);
            if (entry.id() != null && becomes.id() != null) {
                warnings.add(
                        "Its ID changes from "
                                + entry.id()
                                + " to "
                                + becomes.id()
                                + ". Code and plugins that aren't indexed may name it, and"
                                + " would break.");
            }
            for (Map.Entry<Path, Path> move : List.copyOf(moves.entrySet())) {
                referencesTo(move.getKey(), move.getValue());
            }
            ownPaths(entry, target);
            for (Path path : moves.keySet()) {
                if (unsaved.test(path)) {
                    refusals.add(name(path) + " has changes not saved; save or discard them first");
                }
            }
            for (Path path : texts.keySet()) {
                if (unsaved.test(path) && !moves.containsKey(path)) {
                    refusals.add(name(path) + " has changes not saved; save or discard them first");
                }
            }
            return done(file, target);
        }

        /**
         * The files that go with one: a block's look, a texture image's maps.
         *
         * @param entry The file's entry.
         * @param becomes What it becomes.
         */
        private void companions(AssetIndex.Entry entry, AssetIndex.Entry becomes) {
            final Path file = entry.file();
            if (GameTypes.BLOCK.equals(entry.type()) && becomes.id() != null) {
                for (AssetIndex.Link link : snapshot.uses(file)) {
                    final AssetIndex.Entry look =
                            link.file() == null ? null : snapshot.entry(link.file());
                    if (GameTypes.LOOK.equals(link.label()) && look != null) {
                        // looks/block/<the block's path>.kvt, maybe under overrides/<namespace>
                        final Path folder = snapshot.roots().get(look.root()).folder();
                        final String relative =
                                folder.relativize(look.file()).toString().replace('\\', '/');
                        final String old = pathOf(entry.id()) + KVT;
                        if (relative.endsWith("looks/block/" + old)) {
                            move(
                                    look.file(),
                                    folder.resolve(
                                                    relative.substring(
                                                                    0,
                                                                    relative.length()
                                                                            - old.length())
                                                            + pathOf(becomes.id())
                                                            + KVT)
                                            .normalize());
                        }
                    }
                }
            }
            if (GameTypes.LOOK.equals(entry.type())) {
                for (AssetIndex.Link link : snapshot.usedBy(file)) {
                    if (GameTypes.LOOK.equals(link.label())) {
                        warnings.add(
                                name(link.file())
                                        + " finds its look by its own ID, and will have none");
                    }
                }
            }
            final String fileName = file.getFileName().toString();
            if (fileName.endsWith(".png") && EditorTypes.TEXTURE.equals(entry.type())) {
                final String base = fileName.substring(0, fileName.length() - ".png".length());
                final String newName = becomes.file().getFileName().toString();
                final String newBase = newName.substring(0, newName.length() - ".png".length());
                try (Stream<Path> siblings = Files.list(file.getParent())) {
                    for (Path sibling : siblings.toList()) {
                        final String name = sibling.getFileName().toString();
                        // Only its own maps, base.<map>.png: stone.moss.normal.png is
                        // stone.moss's
                        if (name.startsWith(base + ".")
                                && name.indexOf('.', base.length() + 1) == name.lastIndexOf('.')
                                && EditorTypes.isMap(name)) {
                            move(
                                    sibling.toAbsolutePath().normalize(),
                                    becomes.file()
                                            .resolveSibling(
                                                    newBase + name.substring(base.length())));
                        }
                    }
                } catch (IOException e) {
                    refusals.add("Its folder can't be listed: " + e.getMessage());
                }
            }
        }

        /**
         * Rewrite what names a moved file.
         *
         * @param from Where it is.
         * @param to Where it goes.
         */
        private void referencesTo(Path from, Path to) {
            final AssetIndex.Entry moved = snapshot.entry(from);
            final AssetIndex.Entry becomes = snapshot.classify(to);
            // Each file once, however many times it names it
            final Set<Path> users = new HashSet<>();
            for (AssetIndex.Link link : snapshot.usedBy(from)) {
                final Path user = link.file();
                if (user == null
                        || !users.add(user)
                        || moves.containsKey(user) && user.equals(from)) {
                    continue;
                }
                final AssetIndex.Entry entry = snapshot.entry(user);
                if (entry == null) {
                    continue;
                }
                final List<AssetIndex.Ref> refs = entry.refs();
                final List<AssetIndex.Link> uses = snapshot.uses(user);
                for (int i = 0; i < refs.size() && i < uses.size(); ++i) {
                    if (!from.equals(uses.get(i).file())) {
                        continue;
                    }
                    final AssetIndex.Ref ref = refs.get(i);
                    if (ref.path() == null) {
                        byId(entry, ref, moved, becomes);
                    } else {
                        byPath(entry, ref, to);
                    }
                }
            }
        }

        /**
         * Rewrite a reference by ID.
         *
         * @param user The file naming it.
         * @param ref The reference.
         * @param moved The moved file's entry.
         * @param becomes What it becomes.
         */
        private void byId(
                AssetIndex.Entry user,
                AssetIndex.Ref ref,
                @Nullable AssetIndex.Entry moved,
                @Nullable AssetIndex.Entry becomes) {
            if (moved == null || moved.id() == null || becomes == null || becomes.id() == null) {
                refusals.add(name(user.file()) + " names it by an ID it won't have");
                return;
            }
            // A block's look moves with it, so keeps its ID
            if (GameTypes.LOOK.equals(ref.label()) && GameTypes.BLOCK.equals(user.type())) {
                return;
            }
            // IDs are only indexed while the game's types are, which needs Factory-Core
            final String text = text(user.file());
            if (text == null) {
                return;
            }
            final AssetIndex.Root root = snapshot.roots().get(user.root());
            final String path;
            try {
                path = KvtRenames.textPath(root, user, ref.label()).orElse(null);
            } catch (LinkageError e) {
                // Rewriting IDs reads KVT with Factory-Core, which isn't there
                refusals.add(
                        name(user.file())
                                + " names it by ID, which can't be changed without "
                                + com.ikalagaming.converter.content.GameContent.CORE_PLUGIN);
                return;
            }
            final String namespace =
                    user.id() != null
                            ? user.id().substring(0, user.id().indexOf(':'))
                            : root.namespace();
            final String oldId = moved.id();
            final String newId = becomes.id();
            final UnaryOperator<String> rename =
                    written -> {
                        final int hash = written.indexOf('#');
                        final String base = hash < 0 ? written : written.substring(0, hash);
                        final String suffix = hash < 0 ? "" : written.substring(hash);
                        if (!base.contains(":") && newId.startsWith(namespace + ":")) {
                            return pathOf(newId) + suffix;
                        }
                        return newId + suffix;
                    };
            final String rewritten =
                    path == null ? null : KvtRenames.rewrite(text, path, rename).orElse(null);
            if (rewritten == null) {
                warnings.add(
                        name(user.file())
                                + " uses it as its "
                                + ref.label()
                                + " without naming it, and will lose it");
                return;
            }
            rewrite(user.file(), rewritten, ref.label() + ": " + oldId + " to " + newId);
        }

        /**
         * Rewrite a reference by path.
         *
         * @param user The file naming it.
         * @param ref The reference.
         * @param to Where the file goes.
         */
        private void byPath(AssetIndex.Entry user, AssetIndex.Ref ref, Path to) {
            final String written = ref.name();
            final Path target = ref.path();
            if (user.file().toString().endsWith(IKA)) {
                warnings.add(
                        name(user.file())
                                + " names it and isn't text, so it will lose it until the texture"
                                + " is picked again there");
                return;
            }
            final String text = text(user.file());
            if (text == null || target == null) {
                return;
            }
            final String now;
            final List<String> keys;
            String prefix = "";
            if (RELATIVE.contains(ref.label())) {
                final Path folder = moves.getOrDefault(user.file(), user.file()).getParent();
                now =
                        TextureInstance.rebase(folder, to.getParent(), to.getFileName().toString())
                                + EditorTypes.mapOf(written);
                keys = keysOf(ref.label(), text);
                if (EditorTypes.SUBGRAPH_LABEL.equals(ref.label())) {
                    prefix = SUBGRAPH;
                }
            } else if ("model".equals(ref.label()) || "makes".equals(ref.label())) {
                // Named under the content folder's models or textures, without an extension
                final String tail = written.replace('\\', '/') + IKA;
                final String full = target.toString().replace('\\', '/');
                if (!full.endsWith(tail)) {
                    refusals.add("Can't tell how " + name(user.file()) + " names it");
                    return;
                }
                final Path base = Path.of(full.substring(0, full.length() - tail.length()));
                final Path toNormal = to.toAbsolutePath().normalize();
                if (!toNormal.startsWith(base) || !toNormal.toString().endsWith(IKA)) {
                    refusals.add(
                            name(user.file())
                                    + " names it under "
                                    + base.getFileName()
                                    + ", so it must stay there");
                    return;
                }
                final String relative = base.relativize(toNormal).toString().replace('\\', '/');
                now = relative.substring(0, relative.length() - IKA.length());
                keys = List.of("makes".equals(ref.label()) ? "texture" : "model");
            } else {
                refusals.add("Can't rewrite " + name(user.file()) + "'s " + ref.label());
                return;
            }
            String rewritten = null;
            for (String key : keys) {
                rewritten = replaceYaml(text, key, prefix + written, prefix + now);
                if (rewritten != null) {
                    break;
                }
            }
            if (rewritten == null) {
                refusals.add("Can't find where " + name(user.file()) + " names it");
                return;
            }
            rewrite(user.file(), rewritten, ref.label() + ": " + written + " to " + now);
        }

        /**
         * Rewrite a moved graph's or instance's own relative paths, so they name the same files
         * from its new folder.
         *
         * @param entry The file's entry.
         * @param target Where it goes.
         */
        private void ownPaths(AssetIndex.Entry entry, Path target) {
            final Path file = entry.file();
            if (file.getParent().equals(target.getParent())) {
                return;
            }
            final String name = file.getFileName().toString();
            if (!name.endsWith(".yml")) {
                return;
            }
            String text = text(file);
            if (text == null) {
                return;
            }
            final Path from = file.getParent();
            final Path to = target.getParent();
            for (AssetIndex.Ref ref : entry.refs()) {
                if (ref.path() == null || !RELATIVE.contains(ref.label())) {
                    continue;
                }
                final Path named = moves.getOrDefault(ref.path(), ref.path());
                final String now =
                        TextureInstance.rebase(
                                        to, named.getParent(), named.getFileName().toString())
                                + EditorTypes.mapOf(ref.name());
                final String prefix =
                        EditorTypes.SUBGRAPH_LABEL.equals(ref.label()) ? SUBGRAPH : "";
                String rewritten = null;
                for (String key : keysOf(ref.label(), text)) {
                    rewritten = replaceYaml(text, key, prefix + ref.name(), prefix + now);
                    if (rewritten != null) {
                        break;
                    }
                }
                if (rewritten == null) {
                    refusals.add("Can't find where it names " + ref.name());
                    return;
                }
                text = rewritten;
                rewrite(file, text, ref.label() + ": " + ref.name() + " to " + now);
            }
            final Object yaml;
            try {
                yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
            } catch (RuntimeException e) {
                refusals.add("It isn't YAML: " + e.getMessage());
                return;
            }
            if (!(yaml instanceof Map<?, ?> map)) {
                return;
            }
            for (String key : FOLDER_KEYS) {
                if (map.get(key) instanceof String folder) {
                    final String now = TextureInstance.rebase(to, from, folder);
                    final String rewritten = replaceYaml(text, key, folder, now);
                    if (rewritten == null) {
                        refusals.add("Can't find its " + key + " folder");
                        return;
                    }
                    text = rewritten;
                    rewrite(file, text, key + ": " + folder + " to " + now);
                }
            }
        }

        /**
         * The plan made.
         *
         * @param file The file renamed.
         * @param target Its new path.
         * @return The plan.
         */
        private Plan done(Path file, Path target) {
            final List<Move> moved = new ArrayList<>();
            moves.forEach((from, to) -> moved.add(new Move(from, to)));
            final List<Change> changes = new ArrayList<>();
            for (Map.Entry<Path, String> text : texts.entrySet()) {
                try {
                    final String before = Files.readString(text.getKey(), StandardCharsets.UTF_8);
                    if (!before.equals(text.getValue())) {
                        changes.add(
                                new Change(
                                        text.getKey(),
                                        before,
                                        text.getValue(),
                                        List.copyOf(what.get(text.getKey()))));
                    }
                } catch (IOException e) {
                    refusals.add(name(text.getKey()) + " can't be read: " + e.getMessage());
                }
            }
            return new Plan(
                    file,
                    target,
                    List.copyOf(moved),
                    List.copyOf(changes),
                    List.copyOf(warnings),
                    List.copyOf(refusals));
        }
    }

    /**
     * The keys a reference written as a relative path can be the value of.
     *
     * @param label The reference's label.
     * @param text The text of the file naming it.
     * @return The keys, to try in order; empty for a list entry.
     */
    private static List<String> keysOf(String label, String text) {
        return switch (label) {
            case EditorTypes.SUBGRAPH_LABEL -> List.of("type");
            case EditorTypes.IMAGE -> {
                final List<String> keys = new ArrayList<>(IMAGE_KEYS);
                // An instance's values are under its parameters' names
                if (new Yaml(new SafeConstructor(new LoaderOptions())).load(text)
                                instanceof Map<?, ?> map
                        && map.get(EditorTypes.PARAMETERS_KEY) instanceof Map<?, ?> parameters) {
                    for (Map.Entry<?, ?> parameter : parameters.entrySet()) {
                        if (parameter.getValue() instanceof String) {
                            final String name = String.valueOf(parameter.getKey());
                            keys.add(name);
                            keys.add("'" + name + "'");
                        }
                    }
                }
                yield keys;
            }
            case EditorTypes.PARENT_LABEL -> List.of("parent");
            default -> List.of("");
        };
    }

    /**
     * Plan renaming or moving a file.
     *
     * @param snapshot The index.
     * @param file The file.
     * @param target Its new path, in the same root.
     * @param unsaved Whether a file has changes not saved, which refuses the rename.
     * @return What it would do.
     */
    public static Plan plan(
            AssetIndex.@NonNull Snapshot snapshot,
            @NonNull Path file,
            @NonNull Path target,
            @NonNull Predicate<Path> unsaved) {
        return new Planner(snapshot, unsaved)
                .plan(file.toAbsolutePath().normalize(), target.toAbsolutePath().normalize());
    }

    /**
     * Whether two paths are one file, as a name differing only in case is on Windows.
     *
     * @param a One path.
     * @param b The other.
     * @return True if both exist and are the same file.
     */
    static boolean sameFile(Path a, Path b) {
        try {
            return Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Move a file, by way of another name when only its name's case changes, which a file system
     * that ignores case would take as moving it onto itself.
     *
     * @param from Where it is.
     * @param to Where it goes.
     * @throws IOException If it can't be moved.
     */
    private static void moveFile(Path from, Path to) throws IOException {
        if (sameFile(from, to)) {
            final Path between = from.resolveSibling(from.getFileName() + ".renaming");
            Files.move(from, between);
            Files.move(between, to);
            return;
        }
        Files.move(from, to);
    }

    /**
     * Apply a plan: write the rewritten files, then move the files. If a step fails, what was done
     * is put back before the error is thrown.
     *
     * @param plan The plan.
     * @throws IOException If a file can't be written or moved.
     * @throws IllegalArgumentException If the plan is refused.
     */
    public static void apply(@NonNull Plan plan) throws IOException {
        if (!plan.canApply()) {
            throw new IllegalArgumentException(String.join("; ", plan.refusals()));
        }
        final List<Change> written = new ArrayList<>();
        final List<Move> moved = new ArrayList<>();
        try {
            for (Change change : plan.changes()) {
                if (!Files.readString(change.file(), StandardCharsets.UTF_8)
                        .equals(change.before())) {
                    throw new IOException(name(change.file()) + " changed since the plan");
                }
                // Kept before writing, so a failure part way puts it back too
                written.add(change);
                SafeFiles.write(change.file(), change.after());
            }
            for (Move move : plan.moves()) {
                Files.createDirectories(move.to().getParent());
                moveFile(move.from(), move.to());
                moved.add(move);
            }
        } catch (IOException | RuntimeException e) {
            for (Move move : moved.reversed()) {
                try {
                    moveFile(move.to(), move.from());
                } catch (IOException back) {
                    e.addSuppressed(back);
                }
            }
            for (Change change : written) {
                try {
                    SafeFiles.write(change.file(), change.before());
                } catch (IOException back) {
                    e.addSuppressed(back);
                }
            }
            throw e;
        }
    }

    /**
     * Replace one scalar in YAML text where it is a key's value or a list entry, keeping its quotes
     * and the rest of the text.
     *
     * @param text The text.
     * @param key The key, or empty for a list entry.
     * @param old The scalar's value now.
     * @param now Its new value.
     * @return The new text, or null if no such scalar is there.
     */
    static @Nullable String replaceYaml(String text, String key, String old, String now) {
        final StringBuilder out = new StringBuilder(text.length() + now.length());
        boolean found = false;
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            end = end < 0 ? text.length() : end + 1;
            final String line = text.substring(start, end);
            final String replaced = found ? null : replaceInLine(line, key, old, now);
            if (replaced != null) {
                out.append(replaced);
                found = true;
            } else {
                out.append(line);
            }
            start = end;
        }
        return found ? out.toString() : null;
    }

    /**
     * Replace a scalar in one line of YAML.
     *
     * @param line The line, with its line ending.
     * @param key The key, or empty for a list entry.
     * @param old The value now.
     * @param now The new value.
     * @return The new line, or null if the line isn't that key with that value.
     */
    private static @Nullable String replaceInLine(String line, String key, String old, String now) {
        int content = line.length();
        while (content > 0
                && (line.charAt(content - 1) == '\n' || line.charAt(content - 1) == '\r')) {
            --content;
        }
        final String body = line.substring(0, content);
        final String ending = line.substring(content);
        int at = 0;
        while (at < body.length() && body.charAt(at) == ' ') {
            ++at;
        }
        String head = body.substring(0, at);
        String rest = body.substring(at);
        if (key.isEmpty()) {
            if (!rest.startsWith("- ")) {
                return null;
            }
            head += "- ";
            rest = rest.substring(2);
        } else {
            if (rest.startsWith("- ")) {
                head += "- ";
                rest = rest.substring(2);
            }
            if (!rest.startsWith(key + ":")) {
                return replaceInFlow(line, key, old, now);
            }
            int value = key.length() + 1;
            while (value < rest.length() && rest.charAt(value) == ' ') {
                ++value;
            }
            head += rest.substring(0, value);
            rest = rest.substring(value);
        }
        final String trimmed = rest.stripTrailing();
        final String trailing = rest.substring(trimmed.length());
        for (String quote : List.of("'", "\"", "")) {
            if (trimmed.equals(quote + old + quote)) {
                return head + quote + now + quote + trailing + ending;
            }
        }
        return null;
    }

    /**
     * Replace a scalar that is a key's value inside a map written in one line, like {@code {type:
     * texture, value: 'stone.png'}}.
     *
     * @param line The line, with its line ending.
     * @param key The key.
     * @param old The value now.
     * @param now The new value.
     * @return The new line, or null if no such value is in one.
     */
    private static @Nullable String replaceInFlow(String line, String key, String old, String now) {
        final Matcher found =
                Pattern.compile(
                                "([{,]\\s*"
                                        + Pattern.quote(key)
                                        + ":\\s*)(['\"]?)"
                                        + Pattern.quote(old)
                                        + "\\2(?=\\s*[,}])")
                        .matcher(line);
        return found.find()
                ? line.substring(0, found.end(2))
                        + now
                        + line.substring(found.end(2) + old.length())
                : null;
    }

    /**
     * An ID's path, after its namespace.
     *
     * @param id The ID.
     * @return Its path.
     */
    private static String pathOf(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    /**
     * A file's name, for messages.
     *
     * @param file The file.
     * @return Its name.
     */
    private static String name(@Nullable Path file) {
        return file == null || file.getFileName() == null ? "?" : file.getFileName().toString();
    }
}
