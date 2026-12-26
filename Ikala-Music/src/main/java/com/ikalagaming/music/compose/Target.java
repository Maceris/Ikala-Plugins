package com.ikalagaming.music.compose;

import lombok.NonNull;

/**
 * What the music should become. It gets there as soon as it can do so musically.
 *
 * @param genre The genre's ID.
 * @param energy How much should be going on, from 0 to 10.
 * @param tension How unsettled it should be, from 0 to 10.
 * @param silent Whether it should wind down and stop until this changes.
 */
public record Target(@NonNull String genre, double energy, double tension, boolean silent) {}
