package com.ikalagaming.characters.bake;

import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.RigMap;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.view.CharacterFiles;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetFormatException;
import com.ikalagaming.graphics.asset.AssetMetadata;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Bakes characters: for each glTF file in a content folder, writes the {@code .ika} file beside it
 * ({@code x.glb} gives {@code x.ika}) holding what a build reads from it, already on its rig (see
 * {@link CharacterSections}). Games read only those; see {@link CharacterFiles#setReadBaked}.
 *
 * <p>Bakes run by hand, like other exports. A baked file records the hash of what it was made from:
 * the glTF file, the tint masks beside it, and the loaded rigs and rig maps. A file whose hash and
 * bake version still match is left alone.
 *
 * @author Ches Burks
 */
public final class CharacterBake {
    /** What wrote baked files, in their metadata. */
    public static final String EXPORTER = "Ikala-Characters bake";

    /**
     * The bake's version, in baked files' metadata. Raise it when what a build reads from a glTF
     * file changes, so every file is baked again.
     */
    public static final String BAKE_VERSION = "1";

    /** What a baked file's name ends with. */
    public static final String EXTENSION = ".ika";

    /** What glTF files' names end with. */
    private static final List<String> SOURCE_ENDINGS = List.of(".glb", ".gltf");

    /** The option to bake files that are already current. */
    private static final String FORCE = "--force";

    /** What happened to one file. */
    public enum Outcome {
        /** It was baked. */
        BAKED,
        /** Its baked file was current, so it was left alone. */
        CURRENT
    }

    /**
     * What a bake did.
     *
     * @param baked How many files were baked.
     * @param current How many were already current.
     * @param failures Each file that couldn't be baked, and why.
     */
    public record Result(int baked, int current, @NonNull List<String> failures) {
        /**
         * The result as a line for a log.
         *
         * @return The summary.
         */
        public String summary() {
            return baked + " baked, " + current + " current, " + failures.size() + " failed";
        }
    }

    /** The private constructor so this utility class isn't instantiated. */
    private CharacterBake() {}

    /**
     * The baked file beside a glTF file: its name with {@value #EXTENSION} for its ending.
     *
     * @param source The glTF file.
     * @return The baked file.
     */
    public static Path bakedFile(@NonNull Path source) {
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return source.resolveSibling((dot > 0 ? name.substring(0, dot) : name) + EXTENSION);
    }

    /**
     * Whether a file is a glTF file a bake reads.
     *
     * @param file The file.
     * @return Whether its name ends as glTF files do.
     */
    public static boolean isSource(@NonNull Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return SOURCE_ENDINGS.stream().anyMatch(name::endsWith);
    }

    /**
     * Bake every glTF file in some content folders. Folders that aren't on disk, like built-in
     * content in a jar, are skipped.
     *
     * @param sources The content folders.
     * @param registry The definitions loaded from them, which give the rigs and rig maps.
     * @param force Whether to bake files whose baked file is current.
     * @return What was done.
     */
    public static Result bake(
            @NonNull List<ContentSource> sources,
            @NonNull CharacterRegistry registry,
            boolean force) {
        int baked = 0;
        int current = 0;
        List<String> failures = new ArrayList<>();
        String definitions = definitions(registry);
        for (ContentSource source : sources) {
            if (!Files.isDirectory(source.root())) {
                continue;
            }
            List<Path> files;
            try (Stream<Path> walk = Files.walk(source.root())) {
                files =
                        walk.filter(Files::isRegularFile)
                                .filter(CharacterBake::isSource)
                                .sorted(Comparator.naturalOrder())
                                .toList();
            } catch (IOException | UncheckedIOException e) {
                failures.add(source.root() + ": " + e.getMessage());
                continue;
            }
            for (Path file : files) {
                try {
                    if (bake(file, registry, definitions, force) == Outcome.BAKED) {
                        ++baked;
                    } else {
                        ++current;
                    }
                } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
                    failures.add(file + ": " + e.getMessage());
                }
            }
        }
        return new Result(baked, current, List.copyOf(failures));
    }

    /**
     * Bake one glTF file.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @param force Whether to bake it even if its baked file is current.
     * @return What was done.
     * @throws IOException If a file can't be read or written.
     * @throws IllegalArgumentException If it holds no usable character.
     */
    public static Outcome bake(
            @NonNull Path file, @NonNull CharacterRegistry registry, boolean force)
            throws IOException {
        return bake(file, registry, definitions(registry), force);
    }

    /**
     * Bake one glTF file.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @param definitions The rigs and rig maps it is placed with, as text.
     * @param force Whether to bake it even if its baked file is current.
     * @return What was done.
     * @throws IOException If a file can't be read or written.
     */
    private static Outcome bake(
            Path file, CharacterRegistry registry, String definitions, boolean force)
            throws IOException {
        Path baked = bakedFile(file);
        String hash = hash(file, definitions);
        if (!force && isCurrent(baked, hash)) {
            return Outcome.CURRENT;
        }
        CharacterFiles.Placed placed = CharacterFiles.place(file, registry);
        AssetMetadata metadata =
                AssetMetadata.of(EXPORTER, BAKE_VERSION)
                        .with(AssetMetadata.SOURCE, file.getFileName().toString())
                        .with(AssetMetadata.SOURCE_HASH, hash);
        // Written beside it and moved over it, so a reader never sees half a file
        Path partial = baked.resolveSibling(baked.getFileName() + ".partial");
        CharacterSections.encode(placed.character(), metadata).write(partial);
        try {
            Files.move(
                    partial,
                    baked,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(partial, baked, StandardCopyOption.REPLACE_EXISTING);
        }
        return Outcome.BAKED;
    }

    /**
     * Whether a baked file was made from these inputs by this version of the bake.
     *
     * @param baked The baked file.
     * @param hash The inputs' hash.
     * @return Whether it is current; false if it is missing or can't be read.
     */
    private static boolean isCurrent(Path baked, String hash) {
        if (!Files.isRegularFile(baked)) {
            return false;
        }
        try {
            AssetMetadata metadata = AssetFile.open(baked, CharacterSections.known()).metadata();
            return EXPORTER.equals(metadata.exporter())
                    && BAKE_VERSION.equals(metadata.exporterVersion())
                    && hash.equals(metadata.get(AssetMetadata.SOURCE_HASH));
        } catch (AssetFormatException | UncheckedIOException e) {
            return false;
        }
    }

    /**
     * The loaded rigs and rig maps, as text, in a fixed order: what files are placed on rigs with.
     *
     * @param registry The loaded definitions.
     * @return The text.
     */
    private static String definitions(CharacterRegistry registry) {
        StringBuilder text = new StringBuilder();
        registry.all(Rig.class).stream()
                .sorted(Comparator.comparing(rig -> rig.id().toString()))
                .forEach(rig -> text.append(rig).append('\n'));
        registry.all(RigMap.class).stream()
                .sorted(Comparator.comparing(map -> map.id().toString()))
                .forEach(map -> text.append(map).append('\n'));
        return text.toString();
    }

    /**
     * The hash of what a glTF file is baked from, as its baked file records it when current.
     *
     * @param file The glTF file.
     * @param registry The loaded definitions.
     * @return The hash, in hex.
     * @throws IOException If a file can't be read.
     */
    public static String sourceHash(@NonNull Path file, @NonNull CharacterRegistry registry)
            throws IOException {
        return hash(file, definitions(registry));
    }

    /**
     * The SHA-256 hash of what a glTF file is baked from: the file, its tint masks by name, and the
     * definitions it is placed with.
     *
     * @param file The glTF file.
     * @param definitions The rigs and rig maps, as text.
     * @return The hash, in hex.
     * @throws IOException If a file can't be read.
     */
    static String hash(Path file, String definitions) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Java always has SHA-256", e);
        }
        digest.update(Files.readAllBytes(file));
        Path masks = CharacterFiles.maskFolder(file);
        if (Files.isDirectory(masks)) {
            List<Path> files;
            try (Stream<Path> list = Files.list(masks)) {
                files = list.filter(Files::isRegularFile).sorted().toList();
            }
            for (Path mask : files) {
                digest.update(mask.getFileName().toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(mask));
            }
        }
        digest.update(definitions.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * Bake the content folders given as {@code namespace=folder}, after {@value #FORCE} to bake
     * every file even if it is current. Their definitions are loaded with the built-in ones.
     *
     * @param args The arguments.
     * @throws IOException If the built-in definitions can't be read.
     */
    public static void main(String[] args) throws IOException {
        boolean force = false;
        List<ContentSource> sources = new ArrayList<>();
        for (String arg : args) {
            if (FORCE.equals(arg)) {
                force = true;
                continue;
            }
            int equals = arg.indexOf('=');
            if (equals <= 0 || equals == arg.length() - 1) {
                System.err.println("Usage: bakeCharacters [--force] namespace=folder...");
                System.exit(1);
            }
            Path folder = Path.of(arg.substring(equals + 1));
            sources.add(new ContentSource(arg.substring(0, equals), folder, folder.toString()));
        }
        if (sources.isEmpty()) {
            System.err.println("Usage: bakeCharacters [--force] namespace=folder...");
            System.exit(1);
        }
        CharacterLoader.Result loaded = BuiltInContent.loadWith(sources);
        for (Problem problem : loaded.problems()) {
            System.err.println(problem);
        }
        Result result = bake(sources, loaded.registry(), force);
        for (String failure : result.failures()) {
            System.err.println("Couldn't bake " + failure);
        }
        System.out.println(result.summary());
        if (!result.failures().isEmpty()) {
            System.exit(1);
        }
    }
}
