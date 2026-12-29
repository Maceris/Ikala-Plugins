package com.ikalagaming.rpg.content;

import com.ikalagaming.content.ContentFolders;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** Finds the files of one kind in packs, with later packs' overrides in place of the originals. */
public final class PackFiles {

    /**
     * Every file of a kind, by ID.
     *
     * @param packs The packs, in the order they load.
     * @param folder The kind's folder, such as {@code blueprints}.
     * @param problems Told about files that can't be read as this kind, and overrides that don't
     *     work.
     * @return The files.
     */
    public static SortedMap<String, PackFile> list(
            @NonNull PackSet packs, @NonNull String folder, @NonNull Problems problems) {
        return list(packs, folder, PackYaml.EXTENSION, problems);
    }

    /**
     * Every file of a kind that isn't text, by ID.
     *
     * @param packs The packs, in the order they load.
     * @param folder The kind's folder, such as {@code art/models}.
     * @param extension What its files end in, such as {@code .ika}.
     * @param problems Told about files that can't be read as this kind, and overrides that don't
     *     work.
     * @return The files.
     */
    public static SortedMap<String, PackFile> list(
            @NonNull PackSet packs,
            @NonNull String folder,
            @NonNull String extension,
            @NonNull Problems problems) {
        final SortedMap<String, PackFile> out = new TreeMap<>();
        final Map<String, PackFile> overrides = new HashMap<>();
        for (PackManifest pack : packs.packs()) {
            final ContentFolders.Listing listing =
                    ContentFolders.filesOf(
                            List.of(new ContentFolders.Source(pack.id(), pack.folder())),
                            folder,
                            extension);
            for (ContentFolders.Skipped skipped : listing.skipped()) {
                final PackFile file = pack.file(skipped.file());
                if (skipped.problem() == ContentFolders.Problem.WRONG_EXTENSION) {
                    problems.add(file, "", ProblemKind.FILE_WRONG_KIND, extension);
                } else {
                    problems.add(file, "", ProblemKind.FILE_BAD_NAME);
                }
            }
            listing.files()
                    .forEach(
                            (id, path) -> {
                                final PackFile file = pack.file(path);
                                final String namespace = PackIds.packOf(id);
                                if (!namespace.equals(pack.id())) {
                                    if (!packs.mayUse(pack.id(), namespace)) {
                                        problems.add(
                                                file,
                                                "",
                                                ProblemKind.OVERRIDE_NOT_NEEDED,
                                                namespace,
                                                pack.id());
                                        return;
                                    }
                                    if (!out.containsKey(id)) {
                                        problems.add(file, "", ProblemKind.OVERRIDE_NOTHING, id);
                                        return;
                                    }
                                    final PackFile other = overrides.put(id, file);
                                    if (other != null) {
                                        problems.add(
                                                file,
                                                "",
                                                ProblemKind.OVERRIDE_TWICE,
                                                other.name(),
                                                id);
                                    }
                                }
                                out.put(id, file);
                            });
        }
        return out;
    }

    private PackFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
