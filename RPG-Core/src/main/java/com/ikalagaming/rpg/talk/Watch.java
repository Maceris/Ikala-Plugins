package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.rules.Formula;

import lombok.NonNull;

/**
 * Somewhere someone minds the party being. If they notice a character there, they walk up to them
 * and have something to say about it. Otherwise they stay where the map put them.
 *
 * @param id Its ID.
 * @param file The file it is in.
 * @param by The ID of the blueprint of whoever minds.
 * @param map The ID of the map.
 * @param area The area of it that nobody should be in.
 * @param test What has to be true for them to mind, or null if they always do. It is about {@code
 *     actor}, who is there, and {@link Topic#OTHER}, who minds.
 * @param go The name of the line of their conversation that they start with.
 */
public record Watch(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull String by,
        @NonNull String map,
        @NonNull String area,
        Formula test,
        @NonNull String go) {}
