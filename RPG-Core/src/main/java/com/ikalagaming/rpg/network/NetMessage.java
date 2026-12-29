package com.ikalagaming.rpg.network;

import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.PlayerProof;

import lombok.NonNull;

import java.util.List;

/**
 * What travels between a player and the game they join over a network. First comes a {@link Hello},
 * which the host answers with a {@link Host}. The {@link SignIn} is answered with the {@link
 * Packs}, and once the player has those, they {@link Enter}. From then on it is all {@link Play},
 * until a {@link Goodbye} or the connection ends.
 */
public sealed interface NetMessage {

    /**
     * The first thing a player's game sends. It must stay readable by every other version.
     *
     * @param protocol The {@link RpgNetwork#PROTOCOL} it speaks.
     * @param nonce What the host's proof has to cover.
     */
    record Hello(int protocol, @NonNull String nonce) implements NetMessage {}

    /**
     * Who the host is. Strangers can ask for this, so it says nothing about the game.
     *
     * @param proof Proof of who it is.
     */
    record Host(@NonNull HostProof proof) implements NetMessage {}

    /**
     * A player who wants in.
     *
     * @param proof Proof of who they are, with what they want to be called.
     * @param password Proof that they know the host's {@link JoinPassword}, or null if they gave
     *     none.
     */
    record SignIn(@NonNull PlayerProof proof, String password) implements NetMessage {}

    /**
     * What is played there, for those who may join.
     *
     * @param packs The packs of the game, in the order they load. A player needs the same.
     */
    record Packs(@NonNull List<PackPrint> packs) implements NetMessage {
        /** Makes the list unchangeable. */
        public Packs {
            packs = List.copyOf(packs);
        }
    }

    /**
     * A player who signed in and has the packs joins the game.
     *
     * @param as The blueprint of whom they want to play if they have no character yet, or null to
     *     leave that to the campaign.
     */
    record Enter(String as) implements NetMessage {}

    /**
     * The game goes on without the player.
     *
     * @param why Why.
     */
    record Goodbye(@NonNull Parting why) implements NetMessage {}

    /**
     * Something the game itself says.
     *
     * @param message From a player, a {@link com.ikalagaming.rpg.message.ToServer} as bytes. From
     *     the host, a {@link com.ikalagaming.rpg.message.ToClient}.
     */
    record Play(byte @NonNull [] message) implements NetMessage {}
}
