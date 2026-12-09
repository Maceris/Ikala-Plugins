package com.ikalagaming.factory.sim;

import lombok.NonNull;

/**
 * What makes an entity a creature: its kind, and the body and gait it moves with. A simulated
 * component; the kind's other data is in its definition.
 *
 * @param kind The kind's full name.
 * @param body The box it moves as.
 * @param gait Its speeds.
 */
public record Creature(@NonNull String kind, @NonNull Body body, @NonNull Gait gait) {}
