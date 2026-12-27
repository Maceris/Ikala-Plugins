package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.ToClient;

import lombok.NonNull;

/** Tells players what happened. */
@FunctionalInterface
interface Narrator {
    /**
     * Tell one player something.
     *
     * @param player The player's ID. If they aren't here, nobody hears it.
     * @param told What to tell them.
     */
    void tell(@NonNull String player, @NonNull ToClient.Told told);
}
