package com.ikalagaming.factory.server.nav;

import lombok.NonNull;

/**
 * A move that leaves a group: from a place in it to a place outside it, perhaps in another chunk,
 * with the least reach a profile needs to make it.
 *
 * @param from The packed place it starts at.
 * @param move The move, with the place it ends at in world coordinates.
 * @param need What a profile needs to make it.
 */
public record Link(long from, @NonNull Move move, @NonNull Reach need) {}
