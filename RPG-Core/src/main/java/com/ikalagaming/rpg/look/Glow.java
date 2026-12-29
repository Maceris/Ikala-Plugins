package com.ikalagaming.rpg.look;

import lombok.NonNull;

/**
 * A light that something gives.
 *
 * @param across How far right of the thing's middle it is, in meters.
 * @param deep How far in front of its middle.
 * @param up How far above its underside.
 * @param color Its color, {@code #RRGGBB}.
 * @param candela How bright it is.
 * @param reach How far it can be seen on other things, in meters.
 */
public record Glow(
        double across,
        double deep,
        double up,
        @NonNull String color,
        double candela,
        double reach) {}
