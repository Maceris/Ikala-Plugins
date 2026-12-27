package com.ikalagaming.rpg.rules;

import lombok.NonNull;

/**
 * A number everything has, such as how hard it is to hit. A blueprint's properties say what it is,
 * or else its material's.
 *
 * @param name What it is called.
 * @param isPool Whether it goes down and up again, like hit points.
 * @param usual What it is for things that don't say.
 */
public record Stat(@NonNull String name, boolean isPool, @NonNull Formula usual) {}
