package com.ikalagaming.rpg.server;

import lombok.NonNull;

/**
 * Who is in charge of a character of the party.
 *
 * @param player The player's ID. They don't have to be here right now.
 */
record Control(@NonNull String player) {}
