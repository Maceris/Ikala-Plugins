package com.ikalagaming.rpg.game;

import lombok.NonNull;

/**
 * How others can join a game.
 *
 * @param name What they call whoever hosts it.
 * @param password What they have to know, or null to let anyone in.
 * @param port The UDP port.
 */
record Hosting(@NonNull String name, String password, int port) {}
