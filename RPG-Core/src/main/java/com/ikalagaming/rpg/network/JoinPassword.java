package com.ikalagaming.rpg.network;

import com.ikalagaming.networking.auth.HostProof;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A password that a host asks of everyone who joins. It is never sent, since others could listen.
 * Instead, a guest proves to know it, in a way that is only good for one connection to one host.
 */
public final class JoinPassword {

    /** Makes a key from a password. */
    private static final String DERIVATION = "PBKDF2WithHmacSHA256";

    /**
     * How much work a key takes, so that trying many passwords takes long, whether by joining or
     * from a proof someone overheard. Both ends need the same.
     */
    private static final int ITERATIONS = 600_000;

    /** How long the key is, in bits. */
    private static final int KEY_BITS = 256;

    /** Makes a proof with the key. */
    private static final String ALGORITHM = "HmacSHA256";

    /** Sets the proof apart from anything else that might be made with the key. */
    private static final String PURPOSE = "rpg join password v1";

    /** What proofs are made with. */
    private final SecretKeySpec key;

    /**
     * Get a password ready for one host, which takes a moment on purpose.
     *
     * @param password The password, which can't be empty.
     * @param serverId The host's ID, as {@link HostProof} has it.
     */
    public JoinPassword(@NonNull String password, @NonNull String serverId) {
        if (password.isEmpty()) {
            throw new IllegalArgumentException("A password can't be empty");
        }
        // The same letters can be typed in several ways
        final PBEKeySpec spec =
                new PBEKeySpec(
                        Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray(),
                        serverId.getBytes(StandardCharsets.UTF_8),
                        ITERATIONS,
                        KEY_BITS);
        try {
            key =
                    new SecretKeySpec(
                            SecretKeyFactory.getInstance(DERIVATION)
                                    .generateSecret(spec)
                                    .getEncoded(),
                            ALGORITHM);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java has " + DERIVATION, e);
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * Prove to know the password.
     *
     * @param nonce What the guest greeted the host with.
     * @param host What the host answered.
     * @param publicKey The key the guest signs in with, as text.
     * @return The proof, as Base64 text.
     */
    public String proof(@NonNull String nonce, @NonNull HostProof host, @NonNull String publicKey) {
        final Mac mac;
        try {
            mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java has " + ALGORITHM, e);
        }
        add(mac, PURPOSE);
        add(mac, host.hostKey());
        add(mac, nonce);
        add(mac, host.serverNonce());
        add(mac, publicKey);
        return Base64.getEncoder().encodeToString(mac.doFinal());
    }

    /**
     * Check a guest's proof.
     *
     * @param proof What the guest sent, which can be anything.
     * @param nonce What the guest greeted the host with.
     * @param host What the host answered.
     * @param publicKey The key the guest signed in with, as text.
     * @return True if they know the password.
     */
    public boolean isProven(
            @NonNull String proof,
            @NonNull String nonce,
            @NonNull HostProof host,
            @NonNull String publicKey) {
        return MessageDigest.isEqual(
                proof(nonce, host, publicKey).getBytes(StandardCharsets.UTF_8),
                proof.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Add a part with its length, so that no two sets of parts look the same.
     *
     * @param mac Where to.
     * @param part The part.
     */
    private static void add(@NonNull Mac mac, @NonNull String part) {
        final byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
        mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        mac.update(bytes);
    }
}
