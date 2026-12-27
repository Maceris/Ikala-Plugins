package com.ikalagaming.rpg.server;

import lombok.NonNull;

/**
 * What a playthrough has only one of.
 *
 * @param host The ID of the player whose game it is.
 * @param time How many steps of time have passed.
 * @param paused Whether everything is paused.
 * @param hostPauses Whether only the host may pause.
 */
record Session(@NonNull String host, long time, boolean paused, boolean hostPauses) {}
