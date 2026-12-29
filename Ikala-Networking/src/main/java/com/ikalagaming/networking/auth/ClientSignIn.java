package com.ikalagaming.networking.auth;

import com.ikalagaming.networking.auth.SignInException.Reason;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * A player's end of signing in to a server, for one connection. Send the {@link #nonce()} as a
 * greeting, then what {@link #answer} makes of the server's answer. See {@link SignInProof}.
 */
@Slf4j
public final class ClientSignIn {

    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private static final Base64.Decoder UNBASE64 = Base64.getDecoder();

    /** The game they play. */
    private final GameName game;

    /** The player's secret, which their key for each server comes from. */
    private final Identity identity;

    /** The servers' keys seen before. */
    private final KnownHosts knownHosts;

    /** The name they sign in as. */
    private final String username;

    /** This connection's nonce. */
    private final byte[] nonce = new byte[SignInProof.NONCE_BYTES];

    /**
     * Start signing in.
     *
     * @param game The game they play.
     * @param identity The player's secret.
     * @param knownHosts The servers' keys seen before.
     * @param username The name to sign in as.
     */
    public ClientSignIn(
            @NonNull GameName game,
            @NonNull Identity identity,
            @NonNull KnownHosts knownHosts,
            @NonNull String username) {
        this.game = game;
        this.identity = identity;
        this.knownHosts = knownHosts;
        this.username = username;
        new SecureRandom().nextBytes(nonce);
    }

    /**
     * What to greet the server with: a random nonce, which its proof must cover.
     *
     * @return The nonce, as Base64 text.
     */
    public String nonce() {
        return BASE64.encodeToString(nonce);
    }

    /**
     * Check who the server is, pinning its key on the first visit, and make the player's proof for
     * it.
     *
     * @param host The server's answer to the greeting.
     * @return What to sign in with.
     * @throws SignInException If the server didn't prove who it is, or its key has changed.
     */
    public PlayerProof answer(@NonNull HostProof host) throws SignInException {
        final byte[] serverId;
        final byte[] hostKey;
        final byte[] serverNonce;
        final boolean proven;
        try {
            serverId = UNBASE64.decode(host.serverId());
            hostKey = UNBASE64.decode(host.hostKey());
            serverNonce = UNBASE64.decode(host.serverNonce());
            proven =
                    serverId.length == SignInProof.SERVER_ID_BYTES
                            && Ed25519.verify(
                                    Ed25519.publicKey(hostKey),
                                    SignInProof.host(game, serverId, hostKey, nonce, serverNonce),
                                    UNBASE64.decode(host.signature()));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new SignInException(Reason.MALFORMED, e);
        }
        if (!proven) {
            throw new SignInException(Reason.UNPROVEN);
        }
        final String id = HexFormat.of().formatHex(serverId);
        switch (knownHosts.check(serverId, hostKey)) {
            case CHANGED -> throw new SignInException(Reason.HOST_KEY_CHANGED);
            case NEW -> log.info("First visit to server {}; its host key is now pinned", id);
            case MATCH -> log.debug("Server {} proved its host key", id);
        }
        final KeyPair key = identity.keyFor(serverId);
        final byte[] publicKey = key.getPublic().getEncoded();
        final byte[] proof =
                SignInProof.signIn(
                        game, serverId, hostKey, nonce, serverNonce, username, publicKey);
        return new PlayerProof(
                username,
                BASE64.encodeToString(publicKey),
                BASE64.encodeToString(Ed25519.sign(key.getPrivate(), proof)));
    }
}
