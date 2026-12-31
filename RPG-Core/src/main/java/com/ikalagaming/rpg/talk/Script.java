package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.scripting.interpreter.ScriptRuntime;

import lombok.NonNull;

import java.util.Set;

/**
 * A script of a pack.
 *
 * @param file Its file.
 * @param program What it does. This one is only for copying.
 * @param says The IDs of the messages it tells players.
 */
public record Script(
        @NonNull PackFile file, @NonNull ScriptRuntime program, @NonNull Set<String> says) {

    /** Makes the set unchangeable. */
    public Script {
        says = Set.copyOf(says);
    }
}
