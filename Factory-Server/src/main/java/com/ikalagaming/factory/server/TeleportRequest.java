package com.ikalagaming.factory.server;

/**
 * Where a creature's behavior wants it to teleport this frame: its feet at a point. The world
 * moves it there if its kind teleports that far, its last teleport is long enough ago, and its body
 * fits there.
 *
 * @param x The x of the feet, in {@link com.ikalagaming.factory.sim.Fixed} units.
 * @param y The y of the feet, in units.
 * @param z The z of the feet, in units.
 */
public record TeleportRequest(long x, long y, long z) {}
