package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.content.BlockContent;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureInstance;

import lombok.NonNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * What the Assets panel's tile menu does beyond opening and renaming: a file's name to copy, a look
 * made from a texture, a variant or copy of a file, and showing a file in the system's file
 * manager. The made files are worked out here without writing anything, so they can be checked.
 */
public final class AssetActions {
    /** What a variant's name ends with. */
    static final String VARIANT = "_variant";

    /** What a copy's name ends with. */
    static final String COPY = "_copy";

    /** A content file's extension. */
    private static final String KVT = ".kvt";

    /** A material source's ending. */
    private static final String MATERIAL_SOURCE = ".material.yml";

    /** Not made. */
    private AssetActions() {}

    /**
     * A file to make.
     *
     * @param file Where.
     * @param text What it holds.
     * @param what What it is, for the menu and messages, like "variant".
     */
    public record Made(@NonNull Path file, @NonNull String text, @NonNull String what) {
        /**
         * Write it, refusing to replace a file.
         *
         * @throws IOException If it can't be written, or the file exists.
         */
        public void write() throws IOException {
            Files.createDirectories(file.getParent());
            Files.writeString(
                    file,
                    text,
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE_NEW);
        }
    }

    /**
     * A file's name to copy: its ID if it has one, else its path under its root.
     *
     * @param snapshot The index.
     * @param entry The file.
     * @return The name.
     */
    public static String nameOf(
            AssetIndex.@NonNull Snapshot snapshot, AssetIndex.@NonNull Entry entry) {
        if (entry.id() != null) {
            return entry.id();
        }
        final Path root = snapshot.roots().get(entry.root()).folder();
        return root.relativize(entry.file()).toString().replace('\\', '/');
    }

    /**
     * A block look naming a shipped texture, with the default cube model, at the look ID of the
     * texture's path, or the next free name.
     *
     * @param snapshot The index.
     * @param entry The texture.
     * @return The look, or null if the file isn't a texture with an ID.
     */
    public static @Nullable Made lookFor(
            AssetIndex.@NonNull Snapshot snapshot, AssetIndex.@NonNull Entry entry) {
        if (!EditorTypes.TEXTURE.equals(entry.type()) || entry.id() == null) {
            return null;
        }
        final String id = entry.id();
        final String namespace = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        if (path.startsWith("block/")) {
            path = path.substring("block/".length());
        }
        final AssetIndex.Root root = snapshot.roots().get(entry.root());
        // An override's look goes beside it, under the same overrides folder
        Path folder = root.folder();
        if (!namespace.equals(root.namespace())) {
            folder = folder.resolve("overrides").resolve(namespace);
        }
        final Path file = free(folder.resolve("looks/block").resolve(path + KVT), "");
        final String text =
                "{model:\""
                        + BlockContent.DEFAULT_MODEL
                        + "\", texture:\""
                        + (namespace.equals(root.namespace()) ? path(id) : id)
                        + "\"}";
        return new Made(file, text, "look");
    }

    /**
     * Whether a file has a variant or copy to make.
     *
     * @param entry The file.
     * @return "variant", "copy", or null for neither.
     */
    public static @Nullable String duplicateKind(AssetIndex.@NonNull Entry entry) {
        final String type = entry.type();
        if (EditorTypes.TEXTURE_GRAPH.equals(type)
                || EditorTypes.TEXTURE_INSTANCE.equals(type)
                || GameTypes.GAME_MATERIAL.equals(type)) {
            return "variant";
        }
        final String name = entry.file().getFileName().toString();
        return name.endsWith(KVT) || name.endsWith(MATERIAL_SOURCE) ? "copy" : null;
    }

    /**
     * A variant or copy of a file beside it: a child instance of a graph or instance, with a
     * texture name of its own so baking it doesn't overwrite the parent's; a game material naming
     * this one as its parent; or a plain copy of another file with values.
     *
     * @param entry The file.
     * @return The file to make, or null if it has none.
     * @throws IOException If the file can't be read.
     */
    public static @Nullable Made duplicateOf(AssetIndex.@NonNull Entry entry) throws IOException {
        final String kind = duplicateKind(entry);
        if (kind == null) {
            return null;
        }
        final Path file = entry.file();
        final String type = entry.type();
        if (EditorTypes.TEXTURE_GRAPH.equals(type) || EditorTypes.TEXTURE_INSTANCE.equals(type)) {
            final String suffix =
                    EditorTypes.TEXTURE_GRAPH.equals(type)
                            ? TextureGraph.SUFFIX
                            : TextureInstance.SUFFIX;
            final Path target =
                    free(file.resolveSibling(stem(file, suffix) + TextureInstance.SUFFIX), VARIANT);
            final TextureInstance instance = new TextureInstance();
            instance.setParent(file.getFileName().toString());
            final String texture = textureOf(file);
            if (texture != null) {
                final int slash = texture.lastIndexOf('/');
                instance.setTexture(
                        texture.substring(0, slash + 1) + stem(target, TextureInstance.SUFFIX));
            }
            return new Made(target, instance.write(), kind);
        }
        if (GameTypes.GAME_MATERIAL.equals(type) && entry.id() != null) {
            final Path target = free(file.resolveSibling(stem(file, KVT) + KVT), VARIANT);
            return new Made(target, "{parent:\"" + path(entry.id()) + "\"}", kind);
        }
        final String name = file.getFileName().toString();
        final String suffix = name.endsWith(MATERIAL_SOURCE) ? MATERIAL_SOURCE : KVT;
        final Path target = free(file.resolveSibling(stem(file, suffix) + suffix), COPY);
        return new Made(target, Files.readString(file, StandardCharsets.UTF_8), kind);
    }

    /**
     * The texture a graph or instance bakes to: its own, or the nearest one up its chain.
     *
     * @param file The graph or instance.
     * @return The texture's name, or null if none is set.
     */
    private static @Nullable String textureOf(Path file) {
        if (file.toString().endsWith(TextureInstance.SUFFIX)) {
            final TextureInstance.Chain chain = TextureInstance.chain(file);
            for (int i = chain.instances().size() - 1; i >= 0; --i) {
                final String texture = chain.instances().get(i).instance().getTexture();
                if (texture != null) {
                    return texture;
                }
            }
            return chain.graph() == null ? null : textureOf(chain.graph());
        }
        try {
            final Object yaml =
                    new Yaml(new SafeConstructor(new LoaderOptions()))
                            .load(Files.readString(file, StandardCharsets.UTF_8));
            return yaml instanceof Map<?, ?> map && map.get("texture") instanceof String texture
                    ? texture
                    : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * A free path: the wanted one with a tag added before its extension, numbered from 2 when
     * taken, or the wanted one itself if the tag is empty and it is free.
     *
     * @param wanted The path, with its extension.
     * @param tag What to add to its name, like {@code _variant}, or empty.
     * @return A path no file has.
     */
    static Path free(Path wanted, String tag) {
        final String name = wanted.getFileName().toString();
        final int dot = extensionStart(name);
        final String stem = name.substring(0, dot) + tag;
        final String extension = name.substring(dot);
        Path at = wanted.resolveSibling(stem + extension);
        for (int n = 2; Files.exists(at); ++n) {
            at = wanted.resolveSibling(stem + n + extension);
        }
        return at;
    }

    /**
     * Where a file name's extension starts, counting the known two-part endings as one.
     *
     * @param name The name.
     * @return The index.
     */
    private static int extensionStart(String name) {
        for (String ending :
                List.of(
                        TextureGraph.SUFFIX,
                        TextureInstance.SUFFIX,
                        MATERIAL_SOURCE,
                        ".texparams.yml")) {
            if (name.endsWith(ending)) {
                return name.length() - ending.length();
            }
        }
        final int dot = name.lastIndexOf('.');
        return dot < 0 ? name.length() : dot;
    }

    /**
     * A file's name without an ending.
     *
     * @param file The file.
     * @param suffix The ending.
     * @return The rest.
     */
    private static String stem(Path file, String suffix) {
        final String name = file.getFileName().toString();
        return name.endsWith(suffix) ? name.substring(0, name.length() - suffix.length()) : name;
    }

    /**
     * An ID's path, after its namespace.
     *
     * @param id The ID.
     * @return The path.
     */
    private static String path(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    /**
     * Show a file selected in the system's file manager: Explorer on Windows, Finder on macOS, its
     * folder elsewhere.
     *
     * @param file The file.
     * @throws IOException If the file manager can't be started.
     */
    public static void reveal(@NonNull Path file) throws IOException {
        final String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        final String path = file.toAbsolutePath().normalize().toString();
        final ProcessBuilder builder;
        if (os.contains("win")) {
            // Apart: Java quotes an argument with spaces, and Explorer doesn't know a quoted
            // "/select,path", so it would open without selecting the file
            builder = new ProcessBuilder("explorer.exe", "/select,", path);
        } else if (os.contains("mac")) {
            builder = new ProcessBuilder("open", "-R", path);
        } else {
            builder = new ProcessBuilder("xdg-open", file.toAbsolutePath().getParent().toString());
        }
        builder.start();
    }
}
