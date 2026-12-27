package com.ikalagaming.rpg.content;

import lombok.NonNull;

/**
 * Something flat that maps are built of: a kind of ground or floor, or a kind of ceiling.
 *
 * @param id Its ID.
 * @param material What it is made of, or null.
 */
public record Surface(@NonNull String id, String material) {}
