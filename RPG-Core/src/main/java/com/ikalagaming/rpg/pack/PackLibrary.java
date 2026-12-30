package com.ikalagaming.rpg.pack;

import com.ikalagaming.launcher.AppPaths;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * The packs there are to choose from.
 *
 * @param packs The packs by ID.
 * @param problems What is wrong with folders that look like packs but can't be used.
 */
public record PackLibrary(
        @NonNull SortedMap<String, PackManifest> packs, @NonNull Problems problems) {

    /** The folder packs are in, both in the install folder and in the player's Home. */
    public static final String FOLDER = "packs";

    /**
     * Look for packs where the game has them: the shipped ones, and the player's in their Home.
     *
     * @return The packs found.
     */
    public static PackLibrary ofGame() {
        return find(List.of(AppPaths.install().resolve(FOLDER), AppPaths.home().resolve(FOLDER)));
    }

    /** Makes the packs unchangeable. */
    public PackLibrary {
        packs = Collections.unmodifiableSortedMap(new TreeMap<>(packs));
    }

    /**
     * Look for packs.
     *
     * @param folders Folders that hold a folder for each pack, such as the shipped packs and the
     *     player's. Ones that don't exist are fine. If two have the same pack, the first is used.
     * @return The packs found.
     */
    public static PackLibrary find(@NonNull List<Path> folders) {
        final SortedMap<String, PackManifest> packs = new TreeMap<>();
        final Problems problems = new Problems();
        for (Path folder : folders) {
            for (Path candidate : children(folder, problems)) {
                PackManifest.read(candidate, problems)
                        .ifPresent(
                                pack -> {
                                    final PackManifest first = packs.putIfAbsent(pack.id(), pack);
                                    if (first != null) {
                                        problems.add(
                                                pack.file(),
                                                "",
                                                ProblemKind.PACK_TWICE,
                                                pack.id(),
                                                first.folder());
                                    }
                                });
            }
        }
        return new PackLibrary(packs, problems);
    }

    /**
     * A pack.
     *
     * @param id Its ID.
     * @return The pack, or empty if it isn't here.
     */
    public Optional<PackManifest> pack(@NonNull String id) {
        return Optional.ofNullable(packs.get(id));
    }

    /**
     * The folders in a folder that have a manifest.
     *
     * @param folder The folder, which may not exist.
     * @param problems Told if it can't be read.
     * @return The folders, sorted by name.
     */
    private static List<Path> children(@NonNull Path folder, @NonNull Problems problems) {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.filter(child -> Files.isRegularFile(child.resolve(PackManifest.FILE_NAME)))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            problems.add(folder.toString(), "", ProblemKind.FILE_UNREADABLE, e.getMessage());
            return List.of();
        }
    }
}
