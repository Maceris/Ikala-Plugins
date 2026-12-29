package com.ikalagaming.networking.auth;

import lombok.NonNull;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * The name that sets a game's keys, key files and signatures apart from other games', so that none
 * of them work in another. It can never change once anyone has played: every player's key is made
 * from it, so they would lose their accounts.
 *
 * @param name The name: lower case letters, digits and underscores, starting with a letter.
 */
public record GameName(@NonNull String name) {

    /** What a name looks like. */
    private static final Pattern VALID = Pattern.compile("[a-z][a-z0-9_]*");

    /**
     * Check the name.
     *
     * @throws IllegalArgumentException If the name isn't valid.
     */
    public GameName {
        if (!VALID.matcher(name).matches()) {
            throw new IllegalArgumentException("Not a game's name for keys: " + name);
        }
    }

    /**
     * The first line of a player's identity file, which marks its format.
     *
     * @return The line.
     */
    String identityHeader() {
        return name + "-identity-v1";
    }

    /**
     * The first line of a server's key file, which marks its format.
     *
     * @return The line.
     */
    String hostKeyHeader() {
        return name + "-host-key-v1";
    }

    /**
     * The HKDF salt for players' keys.
     *
     * @return The bytes.
     */
    byte[] playerKeySalt() {
        return bytes(" identity");
    }

    /**
     * The start of the HKDF info for a player's key, which the server's id follows.
     *
     * @return The bytes.
     */
    byte[] playerKeyInfo() {
        return bytes(" player key v1");
    }

    /**
     * What marks a server's proof.
     *
     * @return The bytes.
     */
    byte[] hostProof() {
        return bytes(" host proof v1");
    }

    /**
     * What marks a player's proof.
     *
     * @return The bytes.
     */
    byte[] signInProof() {
        return bytes(" sign in v1");
    }

    /**
     * The name with something after it, as bytes.
     *
     * @param use What the bytes are for.
     * @return The bytes.
     */
    private byte[] bytes(String use) {
        return (name + use).getBytes(StandardCharsets.UTF_8);
    }
}
