package com.ikalagaming.networking.auth;

/**
 * A server's answer to a client's greeting: who it is, and a signature that proves it holds its
 * host key, for this connection alone. Everything is Base64 text, ready to go in a game's message.
 * One that arrived may hold anything, null included.
 *
 * @param serverId The server's id.
 * @param hostKey Its public key, X.509 encoded.
 * @param serverNonce Its random nonce, which the player's proof must cover.
 * @param signature The signature over {@link SignInProof#host}.
 */
public record HostProof(String serverId, String hostKey, String serverNonce, String signature) {}
