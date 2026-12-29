package com.ikalagaming.rpg.network;

import com.ikalagaming.content.ContentFolders;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * What tells whether two computers have the same pack, without sending it.
 *
 * @param id The pack's ID.
 * @param version Its version, as text.
 * @param contents A hash of its files. Those with words or looks don't count, since everyone can
 *     read and see a game in their own way, and neither do hidden files or how lines end.
 */
public record PackPrint(@NonNull String id, @NonNull String version, @NonNull String contents) {

    /** The hash. */
    private static final String ALGORITHM = "SHA-256";

    /** The folders that may differ, since they change nothing about what happens. */
    private static final Set<String> OWN_WAY =
            Set.of(PackLanguage.FOLDER, Looks.FOLDER, Looks.ART_FOLDER);

    /**
     * The print of a pack.
     *
     * @param pack The pack.
     * @return Its print.
     * @throws IOException If a file can't be read.
     */
    public static PackPrint of(@NonNull PackManifest pack) throws IOException {
        // By name as text, since the order of paths differs between systems
        final SortedMap<String, Path> files = new TreeMap<>();
        try (Stream<Path> all = Files.walk(pack.folder())) {
            all.filter(Files::isRegularFile)
                    .forEach(
                            file -> {
                                final Path path = pack.folder().relativize(file);
                                if (counts(path)) {
                                    files.put(path.toString().replace('\\', '/'), file);
                                }
                            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java has " + ALGORITHM, e);
        }
        for (Map.Entry<String, Path> file : files.entrySet()) {
            add(digest, file.getKey().getBytes(StandardCharsets.UTF_8));
            add(digest, withPlainLines(Files.readAllBytes(file.getValue())));
        }
        return new PackPrint(
                pack.id(), pack.version().toString(), HexFormat.of().formatHex(digest.digest()));
    }

    /**
     * The prints of packs.
     *
     * @param packs The packs.
     * @return Their prints, in the order the packs load.
     * @throws IOException If a file can't be read.
     */
    public static List<PackPrint> of(@NonNull PackSet packs) throws IOException {
        final List<PackPrint> out = new ArrayList<>();
        for (PackManifest pack : packs.packs()) {
            out.add(of(pack));
        }
        return out;
    }

    /**
     * Find the same packs on this computer.
     *
     * @param theirs The packs of a game somewhere else, in the order they load there.
     * @param library The packs there are here.
     * @return The packs.
     * @throws IOException If a file can't be read.
     * @throws PackException If a pack is missing or isn't the same. It names all of them.
     */
    public static PackSet find(@NonNull List<PackPrint> theirs, @NonNull PackLibrary library)
            throws IOException, PackException {
        final Problems problems = new Problems();
        for (PackPrint print : theirs) {
            final PackManifest pack = library.pack(print.id()).orElse(null);
            if (pack == null) {
                problems.add(print.id(), "", ProblemKind.PACK_MISSING, print.id());
            } else if (!pack.version().toString().equals(print.version())) {
                problems.add(
                        print.id(),
                        "",
                        ProblemKind.PACK_OTHER_VERSION,
                        print.version(),
                        pack.version());
            } else if (!of(pack).equals(print)) {
                problems.add(print.id(), "", ProblemKind.PACK_OTHER_CONTENTS, print.version());
            }
        }
        if (!problems.errors().isEmpty()) {
            throw new PackException(problems.errors());
        }
        return PackSet.resolve(library, theirs.stream().map(PackPrint::id).toList());
    }

    private static boolean counts(@NonNull Path path) {
        // What replaces another pack's files is laid out like a pack, two folders down
        final int root = ContentFolders.OVERRIDES_FOLDER.equals(path.getName(0).toString()) ? 2 : 0;
        if (path.getNameCount() > root && OWN_WAY.contains(path.getName(root).toString())) {
            return false;
        }
        for (Path part : path) {
            if (part.toString().startsWith(".")) {
                return false;
            }
        }
        return true;
    }

    /**
     * Add something to a hash, with its length, so that nothing can move from one file to the next
     * without a difference.
     *
     * @param digest The hash.
     * @param bytes What to add.
     */
    private static void add(@NonNull MessageDigest digest, byte @NonNull [] bytes) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    /**
     * Git and editors turn line ends into those of the system, which changes nothing about a pack.
     *
     * @param bytes A file.
     * @return It with only a line feed at the end of each line.
     */
    private static byte[] withPlainLines(byte @NonNull [] bytes) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
        for (int i = 0; i < bytes.length; ++i) {
            if (bytes[i] != '\r' || i + 1 == bytes.length || bytes[i + 1] != '\n') {
                out.write(bytes[i]);
            }
        }
        return out.toByteArray();
    }
}
