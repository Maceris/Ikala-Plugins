package com.ikalagaming.rpg.look;

import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;

/**
 * What a surface is covered with.
 *
 * @param id Its ID.
 * @param texture The file of its texture, or null if it is all one color.
 * @param color Its color, {@code #RRGGBB}, which a texture is multiplied by.
 * @param roughness How rough it is, from 0 like a mirror to 1 like chalk.
 * @param glow How brightly it shines by itself, in candela per square meter.
 * @param size How many meters its texture covers before it repeats.
 */
public record Paint(
        @NonNull String id,
        PackFile texture,
        @NonNull String color,
        double roughness,
        double glow,
        double size) {}
