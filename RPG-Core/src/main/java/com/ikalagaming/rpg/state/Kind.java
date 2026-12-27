package com.ikalagaming.rpg.state;

import lombok.NonNull;

/**
 * What a thing is, which never changes.
 *
 * @param id What it is called.
 * @param blueprint The ID of the kind of thing it is.
 */
public record Kind(@NonNull ThingId id, @NonNull String blueprint) {}
