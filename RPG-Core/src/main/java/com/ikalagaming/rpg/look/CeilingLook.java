package com.ikalagaming.rpg.look;

import lombok.NonNull;

/**
 * How a kind of ceiling looks.
 *
 * @param paint The ID of its paint.
 * @param beams The ID of the paint of the beams under it, or null if there are none.
 * @param every How far it is from one beam to the next, in meters.
 */
public record CeilingLook(@NonNull String paint, String beams, double every) {}
