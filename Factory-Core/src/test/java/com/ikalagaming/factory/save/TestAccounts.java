package com.ikalagaming.factory.save;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.factory.networking.request.clientbound.PlayerLook;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.networking.auth.Ed25519;
import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Tests for accounts and player files. */
class TestAccounts {

    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1234), ZoneOffset.UTC);

    /**
     * Files that are damaged are never taken for new ones and written over.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testDamagedFilesAreKept(@TempDir Path folder) throws Exception {
        final byte[] damage = "not a tree".getBytes(StandardCharsets.UTF_8);
        final Path accounts = folder.resolve(Accounts.FILE);
        Files.write(accounts, damage);
        assertThrows(IOException.class, () -> Accounts.load(folder));
        assertArrayEquals(damage, Files.readAllBytes(accounts));

        final Path player = PlayerFiles.fileFor(folder, "a");
        Files.createDirectories(player.getParent());
        Files.write(player, damage);
        assertTrue(PlayerFiles.read(folder, "a").isEmpty());
        assertFalse(Files.exists(player));
        assertArrayEquals(
                damage,
                Files.readAllBytes(player.resolveSibling(player.getFileName() + SafeFiles.BROKEN)));
    }

    /**
     * An account that can't be read is kept in the file, and still counts as the owner.
     *
     * @param folder A scratch save folder.
     */
    @Test
    void testDamagedAccountIsKept(@TempDir Path folder) throws Exception {
        final Path file = folder.resolve(Accounts.FILE);
        Accounts.load(folder)
                .register("Owner_1", new byte[] {1}, Accounts.Role.OWNER, false, CLOCK);
        final Node root = KvtFiles.tryRead(file).orElseThrow();
        final Node list = root.get("accounts");
        final Node owner = list.get(list.getKeys().getFirst());
        owner.add("publicKey", "!");
        KvtFiles.write(root, file);

        final Accounts loaded = Accounts.load(folder);
        assertTrue(loaded.all().isEmpty());
        assertTrue(loaded.hasOwner());
        loaded.register("Friend", new byte[] {3}, Accounts.Role.PLAYER, false, CLOCK);
        final Node saved = KvtFiles.tryRead(file).orElseThrow().get("accounts");
        assertEquals(2, saved.getKeys().size());
        assertEquals(owner, saved.get(list.getKeys().getFirst()));
    }

    /**
     * Accounts register, refuse taken names and keys, change, and are read back.
     *
     * @param folder A scratch save folder.
     */
    @Test
    void testAccounts(@TempDir Path folder) throws Exception {
        final Accounts accounts = Accounts.load(folder);
        assertFalse(accounts.hasOwner());
        final byte[] key = Ed25519.generate().getPublic().getEncoded();
        final Accounts.Account owner =
                accounts.register("Owner_1", key, Accounts.Role.OWNER, false, CLOCK);
        assertTrue(accounts.hasOwner());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        accounts.register(
                                "owner_1", new byte[] {1}, Accounts.Role.PLAYER, false, CLOCK));
        assertThrows(
                IllegalArgumentException.class,
                () -> accounts.register("Someone", key, Accounts.Role.PLAYER, false, CLOCK));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        accounts.register(
                                "no spaces", new byte[] {2}, Accounts.Role.PLAYER, false, CLOCK));
        final Accounts.Account friend =
                accounts.register("Friend", new byte[] {3}, Accounts.Role.PLAYER, true, CLOCK);
        accounts.update(friend.withPending(false).withRole(Accounts.Role.OPERATOR));

        final Accounts loaded = Accounts.load(folder);
        assertEquals(owner, loaded.byKey(key).orElseThrow());
        final Accounts.Account reread = loaded.byName("FRIEND").orElseThrow();
        assertEquals(Accounts.Role.OPERATOR, reread.role());
        assertFalse(reread.pending());
        assertEquals(1234, reread.registered());
        assertTrue(loaded.remove(reread.id()));
        assertTrue(Accounts.load(folder).byId(reread.id()).isEmpty());
    }

    /**
     * A player's file is read back as written; a missing one is empty.
     *
     * @param folder A scratch save folder.
     */
    @Test
    void testPlayerFiles(@TempDir Path folder) throws Exception {
        final PlayerFiles.PlayerData data =
                new PlayerFiles.PlayerData(
                        "0f8fad5b-d9cb-469f-a165-70867728950e",
                        "overworld",
                        1.5,
                        -2.25,
                        3,
                        90,
                        -10,
                        "creative",
                        Appearance.of("test:design/miner")
                                .withEquipped("head", "test:item/helmet")
                                .withEquipped("mainHand", "test:item/pick"));
        assertTrue(PlayerFiles.read(folder, data.accountId()).isEmpty());
        PlayerFiles.write(folder, data);
        assertEquals(data, PlayerFiles.read(folder, data.accountId()).orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> PlayerFiles.fileFor(folder, "../x"));
        assertNotEquals(PlayerFiles.fileFor(folder, "a"), PlayerFiles.fileFor(folder, "b"));
        final PlayerFiles.PlayerData unstyled =
                new PlayerFiles.PlayerData(
                        data.accountId(), "overworld", 0, 0, 0, 0, 0, "survival", null);
        PlayerFiles.write(folder, unstyled);
        assertEquals(unstyled, PlayerFiles.read(folder, data.accountId()).orElseThrow());
        // A player's own design is kept as its text, quotes and all
        final PlayerFiles.PlayerData own =
                new PlayerFiles.PlayerData(
                        data.accountId(),
                        "overworld",
                        0,
                        0,
                        0,
                        0,
                        0,
                        "survival",
                        data.appearance()
                                .withLook("{\"id\":\"player:design/look\",\"x\":\"a\\b\"}"));
        PlayerFiles.write(folder, own);
        assertEquals(own, PlayerFiles.read(folder, data.accountId()).orElseThrow());
        // The inventory and hotbars come back as written, items no plugin defines included
        final List<String> hotbars = new ArrayList<>(Collections.nCopies(Hotbars.TOTAL, ""));
        hotbars.set(3, "test:stone");
        final PlayerFiles.PlayerData carrying =
                new PlayerFiles.PlayerData(
                        data.accountId(),
                        "overworld",
                        0,
                        0,
                        0,
                        0,
                        0,
                        "survival",
                        null,
                        Map.of("test:stone", 64L, "gone:widget", MergedInventory.MAX_COUNT),
                        hotbars);
        PlayerFiles.write(folder, carrying);
        assertEquals(carrying, PlayerFiles.read(folder, data.accountId()).orElseThrow());
        assertThrows(
                IllegalArgumentException.class,
                () -> data.appearance().withLook("x".repeat(Appearance.MAX_LOOK_CHARS + 1)));
        final PlayerLook message = PlayerLook.of(7, own.appearance());
        assertEquals(own.appearance(), message.appearance());
        message.setLook(null);
        assertEquals("", message.appearance().look(), "an older sender sends no look");
    }
}
