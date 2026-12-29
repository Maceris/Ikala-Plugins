package com.ikalagaming.factory.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.networking.auth.Ed25519;
import com.ikalagaming.networking.auth.HostIdentity;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.networking.auth.SignInProof;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Holds keys, signatures and files to what players already have. Everything expected here was made
 * once and written down. If one of these fails, the code is wrong and not the test: with other keys
 * players lose their accounts, and with other signatures older games can't sign in.
 */
class TestLastingKeys {

    private static final HexFormat HEX = HexFormat.of();

    /** A player's identity file. The secret is the bytes 0 to 31. */
    private static final String IDENTITY_FILE =
            "lotomation-identity-v1\nAAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=\n";

    /** A server's id, as its file holds it. */
    private static final String SERVER_ID =
            "404142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f";

    /** The private key of the server, encoded. Its seed is the bytes 128 to 159. */
    private static final String HOST_PRIVATE =
            "MC4CAQAwBQYDK2VwBCIEIICBgoOEhYaHiImKi4yNjo+QkZKTlJWWl5iZmpucnZ6f";

    /** The public key of the server, encoded. */
    private static final String HOST_PUBLIC =
            "MCowBQYDK2VwAyEAzRSzf5VulTGU/3+3Oz2B3MVh1hp1OAlLfD4aZD7l86o=";

    /** The public key the identity has for the server, encoded. */
    private static final String PLAYER_PUBLIC =
            "302a300506032b65700321001b7c15d583d537a544b8cb3285965083f2f91976edb03a05424122dd2b89a6fa";

    private static final String USERNAME = "Miner_1";

    private static final byte[] CLIENT_NONCE = bytesFrom(0xA0);
    private static final byte[] SERVER_NONCE = bytesFrom(0xC0);

    /** The fields both proofs have after what they are for, each after its length. */
    private static final String PROOF_FIELDS =
            "00000020"
                    + SERVER_ID
                    + "0000002c"
                    + HEX.formatHex(Base64.getDecoder().decode(HOST_PUBLIC))
                    + "00000020"
                    + HEX.formatHex(CLIENT_NONCE)
                    + "00000020"
                    + HEX.formatHex(SERVER_NONCE);

    /** A file with the server's key pinned. */
    private static final String KNOWN_HOSTS_FILE =
            "AAAAAAAAAI0QAAAAQDQwNDE0MjQzNDQ0NTQ2NDc0ODQ5NGE0YjRjNGQ0ZTRmNTA1MTUyNTM1NDU1NTY1NzU4NTk1"
                    + "YTViNWM1ZDVlNWYAAAA8TUNvd0JRWURLMlZ3QXlFQXpSU3pmNVZ1bFRHVS8zKzNPejJCM01WaDFocDFPQWxM"
                    + "ZkQ0YVpEN2w4Nm89";

    /** A file with the player's account, who owns the save. */
    private static final String ACCOUNTS_FILE =
            "AAAAAAAAAQYMAAAACGFjY291bnRzAAAAAAAAAOEMAAAAJDE4NDUzOTk5LTZlYzUtNDE1NS05M2RlLTg0OTIyNGI2"
                    + "M2EzNwAAAAAAAACwAAAAAAZiYW5uZWQAAAAAAAdwZW5kaW5nABAAAAAJcHVibGljS2V5AAAAPE1Db3dC"
                    + "UVlESzJWd0F5RUFHM3dWMVlQVk42VkV1TXN5aFpaUWcvTDVHWGJ0c0RvRlFrRWkzU3VKcHZvPQoAAAAK"
                    + "cmVnaXN0ZXJlZAAAAAAAAATSEAAAAARyb2xlAAAABW93bmVyEAAAAAh1c2VybmFtZQAAAAdNaW5lcl8x"
                    + "CAAAAAd2ZXJzaW9uAAAAAQ==";

    /**
     * 32 bytes that count up.
     *
     * @param first The first one.
     * @return The bytes.
     */
    private static byte[] bytesFrom(int first) {
        final byte[] out = new byte[32];
        for (int i = 0; i < out.length; ++i) {
            out[i] = (byte) (first + i);
        }
        return out;
    }

    /**
     * The key the identity in the file has for the server.
     *
     * @param folder Where to put the file.
     * @return The key pair.
     * @throws IOException If the file can't be written or read.
     */
    private static KeyPair playerKey(Path folder) throws IOException {
        final Path file = folder.resolve("identity.key");
        Files.writeString(file, IDENTITY_FILE);
        final KeyPair key =
                Identity.loadOrCreate(LotomationKeys.GAME, file).keyFor(HEX.parseHex(SERVER_ID));
        assertEquals(IDENTITY_FILE, Files.readString(file), "reading it changed it");
        return key;
    }

    /**
     * The server's identity, from its files.
     *
     * @param save The save's folder, where the files go.
     * @return The identity.
     * @throws IOException If the files can't be written or read.
     */
    private static HostIdentity host(Path save) throws IOException {
        final Path folder = Files.createDirectories(save.resolve("host"));
        Files.writeString(folder.resolve("server.id"), SERVER_ID + "\n");
        Files.writeString(
                folder.resolve("host.key"),
                "lotomation-host-key-v1\n" + HOST_PRIVATE + "\n" + HOST_PUBLIC + "\n");
        return HostIdentity.loadOrCreate(LotomationKeys.GAME, save);
    }

    /**
     * An identity file still gives a player the key their account has.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testPlayerKey(@TempDir Path folder) throws Exception {
        assertEquals(PLAYER_PUBLIC, HEX.formatHex(playerKey(folder).getPublic().getEncoded()));
        final Path written = folder.resolve("written.key");
        new Identity(LotomationKeys.GAME, bytesFrom(0)).write(written);
        assertEquals(IDENTITY_FILE, Files.readString(written));
    }

    /**
     * A save's host files still give the id and key that players know it by.
     *
     * @param save A scratch save folder.
     */
    @Test
    void testHostFiles(@TempDir Path save) throws Exception {
        final HostIdentity host = host(save);
        assertEquals(SERVER_ID, host.serverIdHex());
        assertEquals(HOST_PUBLIC, Base64.getEncoder().encodeToString(host.publicKey()));
    }

    /**
     * New host files are laid out like the ones there are.
     *
     * @param save A scratch save folder.
     */
    @Test
    void testNewHostFiles(@TempDir Path save) throws Exception {
        final HostIdentity host = HostIdentity.loadOrCreate(LotomationKeys.GAME, save);
        final Base64.Encoder base64 = Base64.getEncoder();
        assertEquals(host.serverIdHex() + "\n", Files.readString(save.resolve("host/server.id")));
        assertEquals(
                "lotomation-host-key-v1\n"
                        + base64.encodeToString(host.getHostKey().getPrivate().getEncoded())
                        + "\n"
                        + base64.encodeToString(host.publicKey())
                        + "\n",
                Files.readString(save.resolve("host/host.key")));
    }

    /**
     * A server proves itself with the same bytes and signature.
     *
     * @param save A scratch save folder.
     */
    @Test
    void testHostProof(@TempDir Path save) throws Exception {
        final HostIdentity host = host(save);
        final byte[] proof =
                SignInProof.host(
                        LotomationKeys.GAME,
                        host.getServerId(),
                        host.publicKey(),
                        CLIENT_NONCE,
                        SERVER_NONCE);
        assertEquals(
                "00000018"
                        + HEX.formatHex(
                                "lotomation host proof v1".getBytes(StandardCharsets.US_ASCII))
                        + PROOF_FIELDS,
                HEX.formatHex(proof));
        assertEquals(
                "cc4a0807728de2df63c61b01646f43f871989fb418f67e5c10acbc3557c86e7b"
                        + "05673d879f50e60181ac2b1aec3c2f3ec566226c074d7a2d138d59d6fe25e20c",
                HEX.formatHex(Ed25519.sign(host.getHostKey().getPrivate(), proof)));
    }

    /**
     * A player signs in with the same bytes and signature.
     *
     * @param save A scratch save folder.
     */
    @Test
    void testSignInProof(@TempDir Path save) throws Exception {
        final HostIdentity host = host(save);
        final KeyPair player = playerKey(save);
        final byte[] proof =
                SignInProof.signIn(
                        LotomationKeys.GAME,
                        host.getServerId(),
                        host.publicKey(),
                        CLIENT_NONCE,
                        SERVER_NONCE,
                        USERNAME,
                        player.getPublic().getEncoded());
        assertEquals(
                "00000015"
                        + HEX.formatHex("lotomation sign in v1".getBytes(StandardCharsets.US_ASCII))
                        + PROOF_FIELDS
                        + "00000007"
                        + HEX.formatHex(USERNAME.getBytes(StandardCharsets.US_ASCII))
                        + "0000002c"
                        + PLAYER_PUBLIC,
                HEX.formatHex(proof));
        assertEquals(
                "defd8d3c3b7d7af234638fdf2db126c1a66f2e02e87df04f6b636f0339127741"
                        + "d34f831f19e7c75a39b7a9fb2c38aacdb3c902ad43b1b32fae0f234ec448e30e",
                HEX.formatHex(Ed25519.sign(player.getPrivate(), proof)));
    }

    /**
     * Pinned host keys are still found, and written the same.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testKnownHosts(@TempDir Path folder) throws Exception {
        final byte[] server = HEX.parseHex(SERVER_ID);
        final byte[] key = Base64.getDecoder().decode(HOST_PUBLIC);
        final Path file = folder.resolve("known_hosts.kvt");
        Files.write(file, Base64.getDecoder().decode(KNOWN_HOSTS_FILE));
        assertEquals(KnownHosts.Result.MATCH, new KnownHosts(file).check(server, key));
        assertEquals(
                KnownHosts.Result.CHANGED,
                new KnownHosts(file).check(server, HEX.parseHex(PLAYER_PUBLIC)));

        final Path written = folder.resolve("written.kvt");
        assertEquals(KnownHosts.Result.NEW, new KnownHosts(written).check(server, key));
        assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(written));
    }

    /**
     * The player's key still finds their account.
     *
     * @param save A scratch save folder.
     */
    @Test
    void testAccounts(@TempDir Path save) throws Exception {
        Files.write(save.resolve("accounts.kvt"), Base64.getDecoder().decode(ACCOUNTS_FILE));
        final Accounts accounts = Accounts.load(save);
        final Accounts.Account owner =
                accounts.byKey(playerKey(save).getPublic().getEncoded()).orElseThrow();
        assertEquals(USERNAME, owner.username());
        assertEquals(Accounts.Role.OWNER, owner.role());
        assertEquals("18453999-6ec5-4155-93de-849224b63a37", owner.id());
        assertEquals(List.of(owner), List.copyOf(accounts.all()));
    }
}
