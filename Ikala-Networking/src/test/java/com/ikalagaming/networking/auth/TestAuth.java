package com.ikalagaming.networking.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Tests for identities, host keys, sign-in proofs and pinned hosts. */
class TestAuth {

    private static final HexFormat HEX = HexFormat.of();
    private static final GameName GAME = new GameName("test");

    /** HKDF gives RFC 5869's first test vector. */
    @Test
    void testHkdf() {
        final byte[] ikm = new byte[22];
        Arrays.fill(ikm, (byte) 0x0b);
        final byte[] okm =
                Hkdf.derive(
                        ikm,
                        HEX.parseHex("000102030405060708090a0b0c"),
                        HEX.parseHex("f0f1f2f3f4f5f6f7f8f9"),
                        42);
        assertEquals(
                "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
                HEX.formatHex(okm));
    }

    /** The same seed always gives the same keys, and the keys sign and verify. */
    @Test
    void testSeededKeys() {
        final byte[] seed = new byte[Ed25519.SEED_BYTES];
        seed[0] = 7;
        final KeyPair first = Ed25519.fromSeed(seed);
        final KeyPair second = Ed25519.fromSeed(seed);
        assertArrayEquals(first.getPublic().getEncoded(), second.getPublic().getEncoded());
        final byte[] data = "hello".getBytes(StandardCharsets.UTF_8);
        final byte[] signature = Ed25519.sign(first.getPrivate(), data);
        assertTrue(Ed25519.verify(second.getPublic(), data, signature));
        assertFalse(Ed25519.verify(Ed25519.generate().getPublic(), data, signature));
        assertFalse(
                Ed25519.verify(
                        first.getPublic(), "hellO".getBytes(StandardCharsets.UTF_8), signature));
        assertArrayEquals(
                first.getPublic().getEncoded(),
                Ed25519.publicKey(first.getPublic().getEncoded()).getEncoded());
        assertThrows(IllegalArgumentException.class, () -> Ed25519.fromSeed(new byte[5]));
    }

    /**
     * An identity gives each server its own key, the same every time, and survives being saved; an
     * old-format file is kept aside.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testIdentity(@TempDir Path folder) throws Exception {
        final Path file = folder.resolve("identity").resolve("identity.key");
        final Identity made = Identity.loadOrCreate(GAME, file);
        final byte[] serverA = new byte[32];
        final byte[] serverB = new byte[32];
        serverB[31] = 1;
        final byte[] keyA = made.keyFor(serverA).getPublic().getEncoded();
        assertFalse(Arrays.equals(keyA, made.keyFor(serverB).getPublic().getEncoded()));
        final Identity loaded = Identity.loadOrCreate(GAME, file);
        assertArrayEquals(keyA, loaded.keyFor(serverA).getPublic().getEncoded());

        Files.writeString(file, "-----BEGIN RSA PRIVATE KEY-----\n");
        final Identity replaced = Identity.loadOrCreate(GAME, file);
        assertTrue(Files.exists(file.resolveSibling("identity.key.old")));
        assertFalse(Arrays.equals(keyA, replaced.keyFor(serverA).getPublic().getEncoded()));
    }

    /**
     * A save's host identity is made once and read back the same.
     *
     * @param folder A scratch save folder.
     */
    @Test
    void testHostIdentity(@TempDir Path folder) throws Exception {
        final HostIdentity made = HostIdentity.loadOrCreate(GAME, folder);
        final HostIdentity loaded = HostIdentity.loadOrCreate(GAME, folder);
        assertArrayEquals(made.getServerId(), loaded.getServerId());
        assertArrayEquals(made.publicKey(), loaded.publicKey());
        final byte[] data = new byte[] {1, 2, 3};
        assertTrue(
                Ed25519.verify(
                        made.getHostKey().getPublic(),
                        data,
                        Ed25519.sign(loaded.getHostKey().getPrivate(), data)));
    }

    /**
     * Files holding secrets can be read by their owner alone, where the file system can say so.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testPrivateFiles(@TempDir Path folder) throws Exception {
        final Path file = folder.resolve("identity.key");
        Identity.loadOrCreate(GAME, file);
        HostIdentity.loadOrCreate(GAME, folder);
        for (Path secret :
                List.of(file, folder.resolve(HostIdentity.FOLDER).resolve(HostIdentity.KEY_FILE))) {
            final PosixFileAttributeView posix =
                    Files.getFileAttributeView(secret, PosixFileAttributeView.class);
            if (posix != null) {
                assertEquals(
                        "rw-------",
                        PosixFilePermissions.toString(posix.readAttributes().permissions()));
                continue;
            }
            final AclFileAttributeView acl =
                    Files.getFileAttributeView(secret, AclFileAttributeView.class);
            if (acl != null) {
                final String user = System.getProperty("user.name").toLowerCase(Locale.ROOT);
                for (AclEntry entry : acl.getAcl()) {
                    assertTrue(
                            entry.principal().equals(acl.getOwner())
                                    || entry.principal()
                                            .getName()
                                            .toLowerCase(Locale.ROOT)
                                            .endsWith(user),
                            entry.toString());
                }
            }
        }
    }

    /** Proofs differ when any field moves between fields, so they can't be spliced. */
    @Test
    void testProofFraming() {
        final byte[] a = {1, 2};
        final byte[] b = {3};
        final byte[] nonce = new byte[32];
        assertFalse(
                Arrays.equals(
                        SignInProof.host(GAME, a, b, nonce, nonce),
                        SignInProof.host(GAME, new byte[] {1}, new byte[] {2, 3}, nonce, nonce)));
        assertFalse(
                Arrays.equals(
                        SignInProof.host(GAME, a, b, nonce, nonce),
                        SignInProof.signIn(GAME, a, b, nonce, nonce, "", new byte[0])));
    }

    /**
     * The first key seen for a server is pinned; the same key matches and another is a change.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testKnownHosts(@TempDir Path folder) {
        final KnownHosts hosts = new KnownHosts(folder.resolve(KnownHosts.FILE));
        final byte[] server = new byte[32];
        final byte[] key = Ed25519.generate().getPublic().getEncoded();
        assertEquals(KnownHosts.Result.NEW, hosts.check(server, key));
        assertEquals(KnownHosts.Result.MATCH, hosts.check(server, key));
        final KnownHosts reread = new KnownHosts(folder.resolve(KnownHosts.FILE));
        assertEquals(KnownHosts.Result.MATCH, reread.check(server, key));
        assertEquals(
                KnownHosts.Result.CHANGED,
                reread.check(server, Ed25519.generate().getPublic().getEncoded()));
    }

    /**
     * Files that are damaged are never taken for new ones and written over.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testDamagedFilesAreKept(@TempDir Path folder) throws Exception {
        final byte[] damage = "not a tree".getBytes(StandardCharsets.UTF_8);
        final Path hosts = folder.resolve(KnownHosts.FILE);
        Files.write(hosts, damage);
        final byte[] key = Ed25519.generate().getPublic().getEncoded();
        assertEquals(KnownHosts.Result.NEW, new KnownHosts(hosts).check(new byte[32], key));
        assertEquals(KnownHosts.Result.MATCH, new KnownHosts(hosts).check(new byte[32], key));
        assertArrayEquals(
                damage, Files.readAllBytes(folder.resolve(KnownHosts.FILE + SafeFiles.BROKEN)));
    }

    /** Another game has other keys, files and proofs, though the secret and server are the same. */
    @Test
    void testOtherGame(@TempDir Path folder) throws Exception {
        final GameName other = new GameName("other");
        final byte[] bytes = new byte[32];
        assertFalse(
                Arrays.equals(
                        new Identity(GAME, bytes).keyFor(bytes).getPublic().getEncoded(),
                        new Identity(other, bytes).keyFor(bytes).getPublic().getEncoded()));
        assertFalse(
                Arrays.equals(
                        SignInProof.host(GAME, bytes, bytes, bytes, bytes),
                        SignInProof.host(other, bytes, bytes, bytes, bytes)));
        HostIdentity.loadOrCreate(GAME, folder);
        assertThrows(IOException.class, () -> HostIdentity.loadOrCreate(other, folder));
        for (String bad : List.of("", "Test", "a b", "1st")) {
            assertThrows(IllegalArgumentException.class, () -> new GameName(bad));
        }
    }
}
