package com.ikalagaming.rpg.pack;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which packs with scripts the player lets run. Scripts can do whatever the game can, and packs in
 * the player's Home come from anywhere, so the player has to say so once for each of those. Shipped
 * packs are as good as the game itself.
 *
 * @param file The file with the IDs of the packs that were allowed, which may not exist yet.
 * @param folder The folder with the packs one has to ask about.
 */
@Slf4j
public record TrustedPacks(@NonNull Path file, @NonNull Path folder) {

    /** The folder of a pack that its scripts are in. */
    public static final String SCRIPTS_FOLDER = "scripts";

    private static final String FILE_NAME = "trusted_packs.txt";

    /**
     * What the player allowed so far.
     *
     * @return It.
     */
    public static TrustedPacks ofHome() {
        return new TrustedPacks(
                AppPaths.state().resolve(FILE_NAME), AppPaths.home().resolve(PackLibrary.FOLDER));
    }

    /**
     * Find the packs to ask the player about before they are loaded to play.
     *
     * @param packs The packs.
     * @return Those with scripts that weren't allowed yet.
     */
    public List<PackManifest> unknown(@NonNull PackSet packs) {
        final Set<String> allowed = allowed();
        final Path theirs = folder.toAbsolutePath().normalize();
        return packs.packs().stream()
                .filter(pack -> pack.folder().toAbsolutePath().normalize().startsWith(theirs))
                .filter(pack -> Files.isDirectory(pack.folder().resolve(SCRIPTS_FOLDER)))
                .filter(pack -> !allowed.contains(pack.id()))
                .toList();
    }

    /**
     * Let the scripts of packs run from now on.
     *
     * @param ids The IDs of the packs.
     */
    public void allow(@NonNull Collection<String> ids) {
        final Set<String> all = allowed();
        all.addAll(ids);
        try {
            SafeFiles.write(file, String.join("\n", all) + "\n");
        } catch (IOException e) {
            log.warn("Can't write {}", file, e);
        }
    }

    private Set<String> allowed() {
        final Set<String> out = new TreeSet<>();
        if (Files.exists(file)) {
            try {
                Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty())
                        .forEach(out::add);
            } catch (IOException e) {
                log.warn("Can't read {}", file, e);
            }
        }
        return out;
    }
}
