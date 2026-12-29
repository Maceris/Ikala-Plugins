package com.ikalagaming.networking.auth;

import com.ikalagaming.networking.auth.SignInException.Reason;

import lombok.NonNull;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * A server's end of a player signing in, for one connection. It is made from the client's greeting.
 * Send the {@link #proof()} back, then {@link #verify} what the client signs in with. Which players
 * may join is up to the game. See {@link SignInProof}.
 */
public final class ServerSignIn {

    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private static final Base64.Decoder UNBASE64 = Base64.getDecoder();

    /** The game they play. */
    private final GameName game;

    /** Who the server is. */
    private final HostIdentity host;

    /** The client's nonce. */
    private final byte[] clientNonce;

    /** This connection's nonce. */
    private final byte[] serverNonce = new byte[SignInProof.NONCE_BYTES];

    /**
     * Start signing a player in.
     *
     * @param game The game they play.
     * @param host Who the server is.
     * @param greeting What the client greeted with: its nonce as Base64 text, if it can be trusted.
     * @throws SignInException If the greeting isn't a nonce.
     */
    public ServerSignIn(@NonNull GameName game, @NonNull HostIdentity host, String greeting)
            throws SignInException {
        this.game = game;
        this.host = host;
        try {
            clientNonce = UNBASE64.decode(greeting);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new SignInException(Reason.MALFORMED, e);
        }
        if (clientNonce.length != SignInProof.NONCE_BYTES) {
            throw new SignInException(Reason.MALFORMED);
        }
        new SecureRandom().nextBytes(serverNonce);
    }

    /**
     * What to answer the greeting with.
     *
     * @return Who the server is, and proof of it.
     */
    public HostProof proof() {
        final byte[] serverId = host.getServerId();
        final byte[] hostKey = host.publicKey();
        final byte[] proof = SignInProof.host(game, serverId, hostKey, clientNonce, serverNonce);
        return new HostProof(
                BASE64.encodeToString(serverId),
                BASE64.encodeToString(hostKey),
                BASE64.encodeToString(serverNonce),
                BASE64.encodeToString(Ed25519.sign(host.getHostKey().getPrivate(), proof)));
    }

    /**
     * Check that a player holds the key they sign in with. That says nothing about their name,
     * which is only what they ask to be called.
     *
     * @param player What the client signed in with.
     * @return The player's public key for this server, which tells them apart from all others.
     * @throws SignInException If they didn't prove it.
     */
    public byte[] verify(@NonNull PlayerProof player) throws SignInException {
        final byte[] publicKey;
        final boolean proven;
        try {
            publicKey = UNBASE64.decode(player.publicKey());
            final byte[] signature = UNBASE64.decode(player.signature());
            proven =
                    player.username() != null
                            && Ed25519.verify(
                                    Ed25519.publicKey(publicKey),
                                    SignInProof.signIn(
                                            game,
                                            host.getServerId(),
                                            host.publicKey(),
                                            clientNonce,
                                            serverNonce,
                                            player.username(),
                                            publicKey),
                                    signature);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new SignInException(Reason.MALFORMED, e);
        }
        if (!proven) {
            throw new SignInException(Reason.UNPROVEN);
        }
        return publicKey;
    }
}
