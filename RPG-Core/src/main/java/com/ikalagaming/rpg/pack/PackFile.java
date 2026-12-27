package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.nio.file.Path;

/**
 * A file in a pack.
 *
 * @param pack The ID of the pack it is in.
 * @param path Where it is.
 * @param name What to call it in messages: the pack and the path within it, like {@code
 *     tavern/maps/taproom.yml}.
 */
public record PackFile(@NonNull String pack, @NonNull Path path, @NonNull String name) {

    /**
     * A file in a pack.
     *
     * @param pack The pack's ID.
     * @param folder The pack's folder.
     * @param path The file.
     * @return The file, named by its path within the pack.
     */
    public static PackFile of(@NonNull String pack, @NonNull Path folder, @NonNull Path path) {
        return new PackFile(
                pack, path, pack + "/" + folder.relativize(path).toString().replace('\\', '/'));
    }
}
