package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * That a creature attacks someone whenever it can.
 *
 * @param whom Whom.
 */
record Foe(@NonNull ThingId whom) {}
