package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * Something that can be done.
 *
 * @param id What the game calls it.
 * @param roles Who and what it involves, besides whoever does it.
 */
public record Action(@NonNull String id, @NonNull List<Role> roles) {

    /**
     * Something an action involves.
     *
     * @param name What the game calls it.
     * @param part Which part of a sentence it is, unless a verb says otherwise. Languages know them
     *     by these names. {@link Language#OBJECT} is what someone acts on.
     * @param isNeeded Whether there has to be one.
     */
    public record Role(@NonNull String name, @NonNull String part, boolean isNeeded) {}

    /** Makes the list unchangeable. */
    public Action {
        roles = List.copyOf(roles);
    }
}
