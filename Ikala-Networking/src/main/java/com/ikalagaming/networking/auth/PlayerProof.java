package com.ikalagaming.networking.auth;

/**
 * A player signing in: their name, their key for the server, and a signature that proves they hold
 * it, for this connection alone. The key and signature are Base64 text, ready to go in a game's
 * message. One that arrived may hold anything, null included.
 *
 * @param username The name they sign in as.
 * @param publicKey Their public key for this server, X.509 encoded.
 * @param signature The signature over {@link SignInProof#signIn}.
 */
public record PlayerProof(String username, String publicKey, String signature) {}
