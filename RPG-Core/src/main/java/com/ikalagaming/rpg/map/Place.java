package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.content.Relation;

import lombok.NonNull;

/**
 * Where a map says a thing is.
 *
 * @param at Its middle on the map, or how far that is from the middle of what it is on.
 * @param up How high its underside hangs above the floor. 0 if it stands on it.
 * @param turn How far it is turned, in thousandths of a degree clockwise from above.
 * @param relation How it is on another thing, or null if it is on the map itself.
 * @param holder The ID of the thing it is on, or null.
 */
public record Place(@NonNull Point at, int up, int turn, Relation relation, String holder) {}
