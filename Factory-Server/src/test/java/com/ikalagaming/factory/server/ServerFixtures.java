package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.networking.base.Connection;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ChatMessage;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.permissions.PermissionDefault;
import com.ikalagaming.permissions.PermissionPlugin;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * What the server tests share: worlds to run, players in them whose clients record what they are
 * sent, and the plugin's permission nodes.
 */
final class ServerFixtures {
    /** The plugin's permission nodes, on the test class path. */
    static final String PERMISSIONS_FILE = "/permissions.yml";

    /** A local client that records what the server sends it. */
    static final class Recorder implements Connection {
        /** Everything sent, in order. */
        final List<Request> sent = new CopyOnWriteArrayList<>();

        @Override
        public void connect() {}

        @Override
        public void disconnect() {}

        @Override
        public boolean isLocal() {
            return true;
        }

        @Override
        public void receive(Request request) {}

        @Override
        public void send(Request request) {
            sent.add(request);
        }

        /**
         * How many requests of a type were sent.
         *
         * @param type The type.
         * @return The count.
         */
        long count(Class<?> type) {
            return sent.stream().filter(type::isInstance).count();
        }

        /**
         * The requests of a type sent, in order.
         *
         * @param type The type.
         * @return The requests.
         */
        <T extends Request> List<T> all(Class<T> type) {
            return sent.stream().filter(type::isInstance).map(type::cast).toList();
        }

        /**
         * The last request of a type sent.
         *
         * @param type The type.
         * @return The request.
         */
        <T extends Request> T newest(Class<T> type) {
            return all(type).getLast();
        }

        /**
         * The chat lines sent, as plain text.
         *
         * @return The lines.
         */
        List<String> chat() {
            return all(ChatMessage.class).stream().map(message -> message.text().plain()).toList();
        }

        /**
         * The last chat line sent.
         *
         * @return The line.
         */
        ChatText last() {
            return newest(ChatMessage.class).text();
        }
    }

    /** Declares the plugin's permission nodes for a test class, as enabling it does. */
    static final class PermissionNodes implements BeforeAllCallback, AfterAllCallback {
        @Override
        public void beforeAll(ExtensionContext context) throws IOException {
            try (InputStream in = ServerFixtures.class.getResourceAsStream(PERMISSIONS_FILE)) {
                final Map<?, ?> nodes = new Yaml().load(in);
                PermissionPlugin.getRegistry()
                        .registerAll(
                                context.getRequiredTestClass().getName(),
                                nodes,
                                PermissionDefault.OP);
            }
        }

        @Override
        public void afterAll(ExtensionContext context) {
            PermissionPlugin.getRegistry()
                    .removeAllOwnedBy(context.getRequiredTestClass().getName());
        }
    }

    /** A world open for a test, whose frames the test runs. */
    static final class Session implements AutoCloseable {
        /** The name of the account {@link #joinOwner()} joins with. */
        static final String OWNER = "Owner";

        /** The world's folder in the save. */
        private static final String WORLD_FOLDER = "world";

        /** How many threads generate chunks. */
        private static final int THREADS = 2;

        /** The world. */
        final ServerWorld world;

        /**
         * Open a world.
         *
         * @param saveFolder Where it saves.
         * @param generator Makes its chunks.
         * @param platform Whether there is a platform to stand on at the spawn, at 0, 64, 0.
         * @param shapes The blocks' shapes.
         */
        private Session(
                Path saveFolder, WorldGenerator generator, boolean platform, BlockShapes shapes) {
            world =
                    new ServerWorld(
                            saveFolder,
                            WORLD_FOLDER,
                            generator,
                            new SpawnFinder.Spawn(0, 64, 0, platform),
                            THREADS,
                            0,
                            shapes);
        }

        /**
         * Open a world of air, with nothing to stand on: whoever doesn't hover falls.
         *
         * @param saveFolder Where it saves.
         * @return The world.
         */
        static Session inAir(Path saveFolder) {
            return inAir(saveFolder, TestServerWorld.emptyWorld());
        }

        /**
         * Open a world with nothing to stand on.
         *
         * @param saveFolder Where it saves.
         * @param generator Makes its chunks.
         * @return The world.
         */
        static Session inAir(Path saveFolder, WorldGenerator generator) {
            return new Session(saveFolder, generator, false, BlockShapes.of(Map.of()));
        }

        /**
         * Open a world of air with a platform at the spawn.
         *
         * @param saveFolder Where it saves.
         * @param shapes The blocks' shapes.
         * @return The world.
         */
        static Session onPlatform(Path saveFolder, BlockShapes shapes) {
            return new Session(saveFolder, TestServerWorld.emptyWorld(), true, shapes);
        }

        /**
         * Make an account.
         *
         * @param name Its name.
         * @param role Its role.
         * @param pending Whether it waits to be accepted.
         * @return The account.
         */
        Accounts.Account register(String name, Accounts.Role role, boolean pending) {
            return world.getAccess()
                    .accounts()
                    .register(
                            name,
                            name.getBytes(StandardCharsets.UTF_8),
                            role,
                            pending,
                            Clock.systemUTC());
        }

        /**
         * Join with a new account that owns the server.
         *
         * @return The player.
         */
        Member joinOwner() {
            return join(register(OWNER, Accounts.Role.OWNER, false));
        }

        /**
         * Join with a new account that owns the server, hovering as a spectator from the first
         * frame.
         *
         * @return The player.
         */
        Member joinHoveringOwner() {
            return joinHovering(register(OWNER, Accounts.Role.OWNER, false));
        }

        /**
         * Join with a new account that has no special role.
         *
         * @param name The account's name.
         * @return The player.
         */
        Member joinPlayer(String name) {
            return join(register(name, Accounts.Role.PLAYER, false));
        }

        /**
         * Join an account's player and run a frame.
         *
         * @param account The account.
         * @return The player.
         */
        Member join(Accounts.Account account) {
            final Recorder client = new Recorder();
            final ServerPlayer[] joined = new ServerPlayer[1];
            run(() -> joined[0] = world.join(account, client));
            return new Member(this, account, joined[0], client);
        }

        /**
         * Join an account's player as a spectator, so they hover from the first frame, and run a
         * frame.
         *
         * @param account The account.
         * @return The player.
         */
        Member joinHovering(Accounts.Account account) {
            final Recorder client = new Recorder();
            final ServerPlayer[] joined = new ServerPlayer[1];
            run(
                    () -> {
                        joined[0] = world.join(account, client);
                        world.setGameMode(joined[0], GameMode.SPECTATOR);
                    });
            return new Member(this, account, joined[0], client);
        }

        /**
         * Run something on the tick thread, and a frame.
         *
         * @param task The work.
         */
        void run(Runnable task) {
            world.post(task);
            world.frame();
        }

        /**
         * Ask something on the tick thread, and run a frame.
         *
         * @param question The question.
         * @return The answer.
         */
        <T> T ask(Supplier<T> question) {
            final AtomicReference<T> answer = new AtomicReference<>();
            run(() -> answer.set(question.get()));
            return answer.get();
        }

        /**
         * Run frames.
         *
         * @param count How many.
         */
        void frames(int count) {
            for (int i = 0; i < count; ++i) {
                world.frame();
            }
        }

        /**
         * Set a block and run a frame.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @param block The block.
         */
        void set(int x, int y, int z, Block block) {
            run(() -> world.setBlock(x, y, z, block));
        }

        /**
         * A loaded block.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The block.
         */
        Block block(int x, int y, int z) {
            return world.loadedChunk(ChunkPos.containing(x, y, z))
                    .orElseThrow()
                    .getBlock(
                            Math.floorMod(x, World.CHUNK_SIZE),
                            Math.floorMod(y, World.CHUNK_SIZE),
                            Math.floorMod(z, World.CHUNK_SIZE));
        }

        @Override
        public void close() {
            world.close();
        }
    }

    /**
     * Someone who joined a world.
     *
     * @param session The world.
     * @param account Their account.
     * @param player Their player.
     * @param client Their client.
     */
    record Member(Session session, Accounts.Account account, ServerPlayer player, Recorder client) {
        /**
         * Say something in chat and run a frame.
         *
         * @param text What they say.
         * @return The last line they were told.
         */
        String say(String text) {
            session.run(() -> session.world.chat(player, text));
            return heard();
        }

        /**
         * The last chat line they were told.
         *
         * @return The line, as plain text.
         */
        String heard() {
            return client.last().plain();
        }

        /**
         * Run a frame where they press buttons, looking level to the north.
         *
         * @param buttons The buttons.
         * @param slot The hotbar slot selected.
         * @return The frame.
         */
        long press(int buttons, int slot) {
            final long frame = session.world.getFrames();
            player.inputs.offer(frame, frame, new PlayerInput(buttons, 0, 0, slot));
            session.world.frame();
            return frame;
        }

        /**
         * Change their game mode and run a frame.
         *
         * @param mode The game mode.
         */
        void setGameMode(GameMode mode) {
            session.run(() -> session.world.setGameMode(player, mode));
        }

        /**
         * Put an item in their hotbar and run a frame.
         *
         * @param slot The slot.
         * @param item The item.
         */
        void setHotbarSlot(int slot, String item) {
            session.run(() -> session.world.setHotbarSlot(player, slot, item));
        }

        /**
         * Give them an item and run a frame.
         *
         * @param item The item.
         * @param count How many.
         */
        void give(String item, long count) {
            session.run(() -> session.world.give(player, item, count));
        }

        /**
         * Run frames until they have every chunk around the spawn, so blocks set there stay and
         * they hear of them.
         *
         * @return This.
         */
        Member awaitSpawnChunks() throws InterruptedException {
            TestServerWorld.awaitSpawnChunks(session.world, player);
            return this;
        }

        /**
         * The frame of the last answer to their block actions.
         *
         * @return The frame.
         */
        long lastAnswer() {
            return client.newest(BlockActionsAnswered.class).getFrame();
        }

        /**
         * The last block changes they were sent.
         *
         * @return The changes.
         */
        BlockChanges lastChanges() {
            return client.newest(BlockChanges.class);
        }
    }

    private ServerFixtures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
