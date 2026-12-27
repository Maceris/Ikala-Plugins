package com.ikalagaming.rpg.state;

import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

/**
 * Where something is on a map.
 *
 * @param map The map's ID.
 * @param at Its middle.
 * @param up How high its underside is above the floor.
 * @param turn How far it is turned, in thousandths of a degree clockwise from above.
 */
public record Position(@NonNull String map, @NonNull Point at, int up, int turn) {}
