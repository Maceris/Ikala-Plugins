package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.factory.networking.request.clientbound.ChunkData;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.serverbound.CreativeItems;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.networking.request.serverbound.SetHotbarSlot;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.networking.Compression;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Tests for writing requests into packets. */
class TestConnectionCodec {

    /** Register the requests. */
    @BeforeAll
    static void setUp() {
        RequestRegistry.registerDefaults();
    }

    /**
     * Write and read a request.
     *
     * @param request The request.
     * @param direction Which way it goes.
     * @return What came back.
     */
    private static Request roundTrip(Request request, RequestDirection direction) {
        final boolean toServer = direction == RequestDirection.SERVER_BOUND;
        final ConnectionCodec from =
                toServer ? ConnectionCodec.forClient() : ConnectionCodec.forServer();
        final ConnectionCodec to =
                toServer ? ConnectionCodec.forServer() : ConnectionCodec.forClient();
        final Optional<Request> back = to.decode(from.encode(request), 0);
        assertTrue(back.isPresent(), () -> request + " didn't come back");
        return back.get();
    }

    /** Other requests go as their id and a tree. */
    @Test
    void testGeneral() {
        final Hello join = new Hello("Somebody");
        assertEquals(join, roundTrip(join, RequestDirection.SERVER_BOUND));
        final Joined joined = new Joined("id", 1.5, 2.5, -3.5, 0.25f, -0.5f, 8, 4, 1234, 0, 7);
        assertEquals(joined, roundTrip(joined, RequestDirection.CLIENT_BOUND));
        final InventoryUpdate update =
                InventoryUpdate.of(
                        true,
                        new TreeMap<>(Map.of("t:stone", 1L << 61, "t:dirt", 0L)),
                        List.of("t:stone", ""));
        assertEquals(update, roundTrip(update, RequestDirection.CLIENT_BOUND));
        final InventoryUpdate empty = InventoryUpdate.of(false, Map.of(), List.of());
        assertEquals(empty, roundTrip(empty, RequestDirection.CLIENT_BOUND));
        final SetHotbarSlot slot = new SetHotbarSlot(42, "t:stone");
        assertEquals(slot, roundTrip(slot, RequestDirection.SERVER_BOUND));
        final CreativeItems creative = new CreativeItems("t:stone", -64);
        assertEquals(creative, roundTrip(creative, RequestDirection.SERVER_BOUND));
    }

    /**
     * A chunk with a few kinds of block in a pattern, like terrain.
     *
     * @return The chunk.
     */
    private static Chunk terrain() {
        final Block stone = new Block("t:stone", null);
        final Block dirt = new Block("t:dirt", null);
        final Block grass = new Block("t:grass", null);
        final Chunk chunk = new Chunk(World.AIR, "t:plains");
        for (int x = 0; x < 16; ++x) {
            for (int z = 0; z < 16; ++z) {
                final int top = 6 + (x * 7 + z * 3) % 5;
                for (int y = 0; y < top; ++y) {
                    chunk.setBlock(x, y, z, y == top - 1 ? grass : y > top - 4 ? dirt : stone);
                }
            }
        }
        return chunk;
    }

    /**
     * The bytes of a request uncompressed, as its id and tree.
     *
     * @param request The request.
     * @return The bytes.
     */
    private static int treeSize(Request request) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        RequestCodec.encode(request, RequestDirection.CLIENT_BOUND, out);
        return out.size();
    }

    /** Chunks are compressed and come back the same; small requests are not compressed. */
    @Test
    void testCompressed() {
        final Chunk chunk = terrain();
        final ChunkData data = new ChunkData(1, -2, 3, ChunkCodec.encode(chunk));
        final byte[] bytes = ConnectionCodec.forServer().encode(data);
        assertEquals(ConnectionCodec.DEFLATED, bytes[0]);
        final int plain = treeSize(data);
        assertTrue(
                bytes.length * 3 < plain,
                () -> "a chunk of " + plain + " bytes compressed to " + bytes.length);
        final ChunkData back = (ChunkData) roundTrip(data, RequestDirection.CLIENT_BOUND);
        assertEquals(List.of(1, -2, 3), List.of(back.getX(), back.getY(), back.getZ()));
        final Chunk backChunk = ChunkCodec.decode(back.getChunk());
        for (int x = 0; x < 16; ++x) {
            for (int y = 0; y < 16; ++y) {
                for (int z = 0; z < 16; ++z) {
                    assertEquals(chunk.getBlock(x, y, z), backChunk.getBlock(x, y, z));
                }
            }
        }
        assertEquals(
                ConnectionCodec.GENERAL,
                ConnectionCodec.forClient().encode(new Hello("Somebody"))[0]);
    }

    /**
     * Compressed bytes that are cut off, lie about their length or inflate too far give nothing.
     */
    @Test
    void testBadCompressed() {
        final byte[] bytes =
                ConnectionCodec.forServer()
                        .encode(new ChunkData(0, 0, 0, ChunkCodec.encode(terrain())));
        final List<byte[]> bad = new ArrayList<>();
        bad.add(Arrays.copyOf(bytes, bytes.length - 1));
        bad.add(Arrays.copyOf(bytes, bytes.length + 1));
        bad.add(Arrays.copyOf(bytes, 3));
        for (int change : new int[] {-1, 1, Compression.MAX_INFLATED}) {
            final byte[] lying = bytes.clone();
            final ByteBuffer length = ByteBuffer.wrap(lying, 1, Integer.BYTES);
            length.putInt(1, length.getInt(1) + change);
            bad.add(lying);
        }
        final byte[] junk = new byte[64];
        junk[0] = ConnectionCodec.DEFLATED;
        ByteBuffer.wrap(junk).putInt(1, 1000);
        Arrays.fill(junk, 5, junk.length, (byte) 0x5A);
        bad.add(junk);
        for (byte[] data : bad) {
            assertUnreadable(ConnectionCodec.forClient(), data);
        }
    }

    /**
     * Assert that bytes don't make a request.
     *
     * @param codec What to read them with.
     * @param data The bytes.
     */
    private static void assertUnreadable(ConnectionCodec codec, byte[] data) {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(data, 0));
    }

    /** Inputs and states are packed against what went before, and may be lost. */
    @Test
    void testPerFrame() {
        final ConnectionCodec server = ConnectionCodec.forServer();
        final ConnectionCodec client = ConnectionCodec.forClient();
        final PlayerInputs inputs = PlayerInputs.of(1, List.of(PlayerInput.NONE));
        assertTrue(client.isStateful(inputs));
        assertFalse(client.isReliable(inputs));
        final PlayerState first = state(1);
        final PlayerState second = state(2);
        assertTrue(server.isStateful(first));
        assertFalse(server.isReliable(first));

        final byte[] whole = server.encode(first);
        assertEquals(ConnectionCodec.STATE, whole[0]);
        assertEquals(1, ((PlayerState) client.decode(whole, 0).orElseThrow()).getFrame());
        // The inputs tell the server which state the client has, so the next is only the changes
        final byte[] packed = client.encode(inputs);
        assertEquals(ConnectionCodec.INPUTS, packed[0]);
        assertEquals(1, ((PlayerInputs) server.decode(packed, 0).orElseThrow()).getFirstFrame());
        final byte[] changes = server.encode(second);
        assertTrue(changes.length < whole.length);
        assertEquals(2, ((PlayerState) client.decode(changes, 0).orElseThrow()).getFrame());
        // Another client never had the first, which is no reason to close its connection
        assertTrue(ConnectionCodec.forClient().decode(changes, 0).isEmpty());
    }

    /**
     * A state far from the origin, so that writing it whole takes some room.
     *
     * @param frame Its frame.
     * @return The state.
     */
    private static PlayerState state(long frame) {
        return PlayerState.of(
                frame,
                Movement.at(MoveMode.FLYING, 1 << 20, 1 << 20, 1 << 20),
                GameMode.SURVIVAL,
                0,
                0);
    }

    /** Everything else must arrive, and only being turned away ends the connection. */
    @Test
    void testWhatRequestsNeed() {
        final ConnectionCodec server = ConnectionCodec.forServer();
        final Disconnect goodbye = new Disconnect("No room");
        assertTrue(server.isLast(goodbye));
        assertTrue(server.isReliable(goodbye));
        assertFalse(server.isStateful(goodbye));
        final InventoryUpdate update = InventoryUpdate.of(false, Map.of(), List.of());
        assertFalse(server.isLast(update));
        assertTrue(server.isReliable(update));
        assertFalse(server.isStateful(update));
    }

    /** Requests are only read at the end they are for. */
    @Test
    void testWrongEnd() {
        final ConnectionCodec client = ConnectionCodec.forClient();
        assertThrows(
                IllegalArgumentException.class, () -> client.encode(new Disconnect("No room")));
    }

    /** Junk and cut-off bytes are refused. */
    @Test
    void testJunk() {
        assertUnreadable(ConnectionCodec.forClient(), new byte[0]);
        assertUnreadable(ConnectionCodec.forClient(), new byte[] {9, 1, 2});
        assertUnreadable(ConnectionCodec.forClient(), new byte[] {ConnectionCodec.STATE, 1});
        final byte[] general = ConnectionCodec.forClient().encode(new Hello("x"));
        assertUnreadable(ConnectionCodec.forServer(), Arrays.copyOf(general, general.length - 2));
    }
}
