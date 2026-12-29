package com.ikalagaming.networking.auth;

import lombok.NonNull;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * What each side signs when a player signs in, so a signature for one purpose, server or connection
 * can't be used for another.
 *
 * <ol>
 *   <li>The client sends a random nonce.
 *   <li>The server answers with its id, its host key, its own nonce, and a signature by the host
 *       key over {@link #host}: that proves it holds the host key, for this connection.
 *   <li>The client signs {@link #signIn} with its key for that server, which covers the host key
 *       and both nonces, so a fake server can't pass a real server's challenge on.
 * </ol>
 */
public final class SignInProof {

    /** How long each nonce is, in bytes. */
    public static final int NONCE_BYTES = 32;

    /** How long a server id is, in bytes. */
    public static final int SERVER_ID_BYTES = 32;

    /** Not made. */
    private SignInProof() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * What a server signs with its host key.
     *
     * @param game The game they play.
     * @param serverId The server's id.
     * @param hostKey The host public key, encoded.
     * @param clientNonce The client's nonce.
     * @param serverNonce The server's nonce.
     * @return The bytes to sign.
     */
    public static byte[] host(
            @NonNull GameName game,
            byte @NonNull [] serverId,
            byte @NonNull [] hostKey,
            byte @NonNull [] clientNonce,
            byte @NonNull [] serverNonce) {
        return join(game.hostProof(), serverId, hostKey, clientNonce, serverNonce);
    }

    /**
     * What a player signs with their key for the server.
     *
     * @param game The game they play.
     * @param serverId The server's id.
     * @param hostKey The host public key, encoded.
     * @param clientNonce The client's nonce.
     * @param serverNonce The server's nonce.
     * @param username The name they sign in as.
     * @param playerKey Their public key for this server, encoded.
     * @return The bytes to sign.
     */
    public static byte[] signIn(
            @NonNull GameName game,
            byte @NonNull [] serverId,
            byte @NonNull [] hostKey,
            byte @NonNull [] clientNonce,
            byte @NonNull [] serverNonce,
            @NonNull String username,
            byte @NonNull [] playerKey) {
        return join(
                game.signInProof(),
                serverId,
                hostKey,
                clientNonce,
                serverNonce,
                username.getBytes(StandardCharsets.UTF_8),
                playerKey);
    }

    /**
     * Join a context and fields, each field after its length, so no two lists of fields give the
     * same bytes.
     *
     * @param context What the bytes are for.
     * @param fields The fields.
     * @return The bytes.
     */
    private static byte[] join(byte @NonNull [] context, byte[]... fields) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeField(out, context);
        for (byte[] field : fields) {
            writeField(out, field);
        }
        return out.toByteArray();
    }

    /**
     * Write a field after its length.
     *
     * @param out Where to write.
     * @param field The field.
     */
    private static void writeField(@NonNull ByteArrayOutputStream out, byte @NonNull [] field) {
        out.write(field.length >>> 24);
        out.write(field.length >>> 16);
        out.write(field.length >>> 8);
        out.write(field.length);
        out.writeBytes(field);
    }
}
