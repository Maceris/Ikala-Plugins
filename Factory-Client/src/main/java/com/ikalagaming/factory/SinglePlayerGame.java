package com.ikalagaming.factory;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.client.Definitions;
import com.ikalagaming.factory.client.FrameClock;
import com.ikalagaming.factory.client.GameControls;
import com.ikalagaming.factory.client.Prediction;
import com.ikalagaming.factory.gui.AimOutline;
import com.ikalagaming.factory.gui.ChatBox;
import com.ikalagaming.factory.gui.CrackOverlay;
import com.ikalagaming.factory.gui.GameMenus;
import com.ikalagaming.factory.gui.HotbarHud;
import com.ikalagaming.factory.gui.InventoryScreen;
import com.ikalagaming.factory.gui.InventorySettings;
import com.ikalagaming.factory.gui.ItemCatalog;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.serialization.ConnectionCodec;
import com.ikalagaming.factory.render.BlockEffects;
import com.ikalagaming.factory.render.CreatureRenderer;
import com.ikalagaming.factory.render.PlayerCharacters;
import com.ikalagaming.factory.render.SkyLight;
import com.ikalagaming.factory.render.WorldRenderer;
import com.ikalagaming.factory.save.SaveSummary;
import com.ikalagaming.factory.saves.SaveUtil;
import com.ikalagaming.factory.saves.UserDataUtil;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.graphics.CameraManager;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.input.Controls;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.launcher.Launcher;
import com.ikalagaming.networking.Connection;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpClient;
import com.ikalagaming.networking.udp.UdpServer;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.function.Function;

/**
 * Starts a single player game: opens the save on the local server, joins it, and plays: each
 * command frame it samples the keys, predicts the player's movement and sends the inputs to the
 * server, and each drawn frame it puts the camera at the player's eye. See the Starting a Game and
 * Command Frames design docs.
 */
@Slf4j
public final class SinglePlayerGame {

    /** How high the eye is above the feet, in blocks. */
    public static final double EYE_HEIGHT = 1.62;

    /** The system property naming a server to join at start, as host:port. */
    public static final String CONNECT_PROPERTY = "ikala.connect";

    /**
     * The system property naming the username to join as, until the join screen asks for one. Two
     * games on one computer need different names to join the same server.
     */
    public static final String USERNAME_PROPERTY = "ikala.username";

    /** The name joined as without {@value #USERNAME_PROPERTY}. */
    private static final String PLAYER_NAME = "Player";

    /** The most command frames run in one drawn frame; any more wait for the next one. */
    private static final int MAX_FRAMES_PER_UPDATE = 8;

    /** The session of the game being played, or null. Main thread only. */
    private static ClientSession session;

    /** The world of that session and what draws it, or null. Main thread only. */
    private static PlayedWorld played;

    /** What the player is doing in that session, or null. Main thread only. */
    private static InputSampler sampler;

    /** Whether the game being played is on the local server, which can pause. */
    private static boolean local;

    /** Whether the local server is paused for the pause menu. */
    private static boolean paused;

    /** The menus, for the pause menu, or null. Main thread only. */
    private static GameMenus menus;

    /** The chat box, made with the first game. Main thread only. */
    private static ChatBox chat;

    /** The hotbar at the bottom of the screen, made with the first game. Main thread only. */
    private static HotbarHud hotbar;

    /** The inventory screen, made with the first game. Main thread only. */
    private static InventoryScreen inventoryScreen;

    /** Lights the world by its clock, or null. */
    private static SkyLight sky;

    /** The save last asked for, until the game is left, or null. Main thread only. */
    private static SaveSummary opening;

    /** The main loop stage that plays, or null. */
    private static UUID playStage;

    /**
     * Start playing a save.
     *
     * @param save The save.
     */
    public static void start(@NonNull SaveSummary save) {
        log.info(
                "Starting {} ({}, {} seed {})",
                save.name(),
                save.folder(),
                save.worldType(),
                save.seed());
        stop();
        setUpScene();
        opening = save;
        LocalServer.open(SaveUtil.savesFolder().resolve(save.folder()))
                .whenComplete(
                        (spawn, error) -> {
                            if (error != null) {
                                log.warn(
                                        SafeResourceLoader.getString(
                                                "NO_LOCAL_SERVER",
                                                FactoryClientPlugin.getResourceBundle()),
                                        error);
                                GraphicsManager.runOnMainThread(() -> openFailed(save));
                                return;
                            }
                            log.info(
                                    "Opened {}; new players start at {}, {}, {}",
                                    save.name(),
                                    spawn.x(),
                                    spawn.y(),
                                    spawn.z());
                            GraphicsManager.runOnMainThread(SinglePlayerGame::join);
                        });
    }

    /**
     * A save couldn't be opened: go back to the main menu and say so. Main thread only.
     *
     * @param save The save.
     */
    private static void openFailed(@NonNull SaveSummary save) {
        if (opening != save) {
            // Left, or started another since
            return;
        }
        stop();
        if (menus != null) {
            menus.showMainMenu(
                    SafeResourceLoader.getStringFormatted(
                            "MENU_MAIN_MENU_OPEN_FAILED",
                            FactoryClientPlugin.getResourceBundle(),
                            save.name()));
        }
    }

    /**
     * The username to join as.
     *
     * @return The name from {@value #USERNAME_PROPERTY}, or the default.
     */
    private static String username() {
        return System.getProperty(USERNAME_PROPERTY, PLAYER_NAME);
    }

    /** Hide the menus, as starting a game from them does. Main thread only. */
    static void hideMenus() {
        if (menus != null) {
            menus.hideAll();
        }
    }

    /**
     * How many other players are drawn as characters. Main thread only.
     *
     * @return The count.
     */
    static int shownCharacters() {
        final PlayerCharacters characters = characters();
        if (characters == null) {
            return 0;
        }
        return characters.shownCount() - (ownCharacterShown() ? 1 : 0);
    }

    /**
     * What a player's character draws. Main thread only.
     *
     * @param index Which other player, in the order they joined, or -1 for the player themself.
     * @return The description, or an empty string if they aren't drawn.
     */
    static String characterFingerprint(int index) {
        final PlayerCharacters characters = characters();
        if (characters == null) {
            return "";
        }
        final long entity =
                index < 0
                        ? session.getOthers().selfEntity()
                        : session.getOthers().drawnEntity(index);
        return entity < 0 ? "" : characters.fingerprint(entity);
    }

    /**
     * Whether the player's own character is drawn. Main thread only.
     *
     * @return True once its look is shown.
     */
    static boolean ownCharacterShown() {
        final PlayerCharacters characters = characters();
        return characters != null && characters.isShown(session.getOthers().selfEntity());
    }

    /**
     * What draws the players of the game being played.
     *
     * @return It, or null when not playing or without Ikala-Characters.
     */
    private static PlayerCharacters characters() {
        return played == null ? null : played.getCharacters();
    }

    /**
     * Use the game's menus for the pause menu.
     *
     * @param gameMenus The menus, or null to have none.
     */
    public static void setMenus(GameMenus gameMenus) {
        menus = gameMenus;
        if (gameMenus == null) {
            // Its frame task went with the plugin's graphics
            chat = null;
        }
        if (gameMenus != null) {
            gameMenus.setGameActions(
                    new GameMenus.GameActions() {
                        @Override
                        public void resume() {
                            SinglePlayerGame.resume();
                        }

                        @Override
                        public void exitToMainMenu() {
                            SinglePlayerGame.exitToMainMenu();
                        }
                    });
        }
    }

    /** Open the pause menu, and pause the world if it is single player. Main thread only. */
    public static void pause() {
        if (session == null || menus == null) {
            return;
        }
        menus.showPause();
        if (local && !paused && LocalServer.setPaused(true)) {
            paused = true;
            session.getClock().setPaused(true);
        }
    }

    /** Close the pause menu and carry on. Main thread only. */
    public static void resume() {
        if (menus != null) {
            menus.hideAll();
        }
        unpause();
    }

    /** Carry on the world if the pause menu paused it. */
    private static void unpause() {
        if (!paused) {
            return;
        }
        paused = false;
        LocalServer.setPaused(false);
        if (session != null) {
            session.getClock().setPaused(false);
            // Frames don't catch up on the time spent paused, on either side
            session.getFrameClock().start(System.nanoTime());
        }
    }

    /** Leave the game, save the world and show the main menu. Main thread only. */
    public static void exitToMainMenu() {
        final boolean wasLocal = local;
        stop();
        if (wasLocal) {
            LocalServer.stop();
        }
        if (menus != null) {
            menus.showMainMenu();
        }
    }

    /** Leave the game being played, if any. Main thread only. */
    public static void stop() {
        unpause();
        local = false;
        opening = null;
        if (playStage != null) {
            Launcher.removeMainThreadStage(playStage);
            playStage = null;
        }
        final CameraManager cameras = GraphicsManager.getCameraManager();
        if (cameras != null) {
            cameras.setMoving(true);
            cameras.setMouseLook(false);
        }
        if (played != null) {
            played.close();
            played = null;
            session = null;
            sampler = null;
        }
        if (chat != null) {
            chat.clear();
        }
        if (inventoryScreen != null) {
            inventoryScreen.close();
        }
        if (hotbar != null) {
            hotbar.setShown(false);
        }
        // Its sections are about the game, which is gone
        GraphicsManager.getDebugOverlay().setVisible(false);
        if (sky != null) {
            sky.restore();
            sky = null;
        }
    }

    /**
     * How many feet have been pressed into snow in the world being played, for checks.
     *
     * @return The count, 0 when not playing.
     */
    public static long footprintsPressed() {
        return played == null ? 0 : played.getFootprints().pressed();
    }

    /**
     * The lights and particle effects of blocks in the world being played.
     *
     * @return They, or null when not playing.
     */
    public static BlockEffects getBlockEffects() {
        return played == null ? null : played.getBlockEffects();
    }

    /**
     * What draws the creatures of the world being played. Render thread only.
     *
     * @return It, or null when not playing.
     */
    public static CreatureRenderer getCreatureRenderer() {
        return played == null ? null : played.getCreatureRenderer();
    }

    /**
     * The renderer drawing the world being played.
     *
     * @return The renderer, or null when not playing.
     */
    public static WorldRenderer getRenderer() {
        return played == null ? null : played.getRenderer();
    }

    /**
     * Whether the local server is paused for the pause menu.
     *
     * @return True while paused.
     */
    public static boolean isPaused() {
        return paused;
    }

    /**
     * Whether the player has flight on.
     *
     * @return True while flying.
     */
    public static boolean isFlying() {
        return sampler != null && sampler.isFlying();
    }

    /**
     * The session of the game being played.
     *
     * @return The session, or null when not playing.
     */
    public static ClientSession getSession() {
        return session;
    }

    /**
     * The inventory screen. Main thread only.
     *
     * @return The screen, or null when not playing.
     */
    static InventoryScreen inventoryScreen() {
        return inventoryScreen;
    }

    /** Connect to the local server and join. Main thread only. */
    private static void join() {
        final ClientSession joining = begin();
        local = true;
        final Connection<Request> connection = LocalServer.connect(joining);
        joining.join(connection, username());
    }

    /**
     * Join a server over the network. Until there is a menu for it, {@value #CONNECT_PROPERTY} does
     * this at start. Main thread only.
     *
     * @param address The server's address.
     */
    public static void joinServer(@NonNull InetSocketAddress address) {
        log.info("Joining {}", address);
        stop();
        setUpScene();
        final ClientSession joining = begin();
        UdpClient.connect(
                        address,
                        ConnectionCodec.forClient(),
                        joining,
                        connection -> GraphicsManager.runOnMainThread(() -> lost(joining)),
                        PacketEndpoint.Settings.DEFAULT,
                        UdpServer.packetLossFromProperties())
                .whenComplete(
                        (connection, error) ->
                                GraphicsManager.runOnMainThread(
                                        () -> {
                                            if (error != null) {
                                                log.warn("Could not join {}", address, error);
                                                lost(joining);
                                            } else if (session != joining) {
                                                connection.disconnect();
                                            } else {
                                                joining.join(connection, username());
                                            }
                                        }));
    }

    /**
     * Start a session: the client's world, its renderer, and the stage that plays. Main thread
     * only.
     *
     * @return The session, not yet connected.
     */
    private static ClientSession begin() {
        final ClientSession[] self = new ClientSession[1];
        final ClientSession joining =
                new ClientSession(
                        GraphicsManager::runOnMainThread,
                        UserDataUtil.identity(),
                        UserDataUtil.knownHosts(),
                        SinglePlayerGame::onJoined,
                        reason -> refused(self[0], reason));
        self[0] = joining;
        if (chat == null) {
            chat =
                    new ChatBox(
                            GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                            text -> {
                                if (session != null) {
                                    session.sendChat(text);
                                }
                            });
        }
        if (hotbar == null) {
            final GraphicsContext graphics =
                    GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME);
            hotbar = new HotbarHud(graphics, () -> session == null ? null : session.getInventory());
            new AimOutline(graphics, () -> session);
            new CrackOverlay(graphics, () -> session);
            inventoryScreen =
                    new InventoryScreen(
                            graphics,
                            new PlayingInventory(),
                            ItemCatalog.of(Definitions.registries()),
                            InventorySettings.load(
                                    AppPaths.settings().resolve(InventorySettings.FILE)));
            final Function<String, TextureHandle> icons =
                    item -> played == null ? null : played.getRenderer().icon(item);
            hotbar.setIcons(icons);
            inventoryScreen.setIcons(icons);
        }
        joining.setOnChat(
                text -> {
                    chat.add(text);
                    GameScripts.heard(text.plain());
                });
        played = new PlayedWorld(joining);
        sampler = new InputSampler(joining);
        session = joining;
        playStage = Launcher.addMainThreadStage(SinglePlayerGame::play);
        return joining;
    }

    /**
     * The server turned the player away, or couldn't prove who it is: stop and show why. Main
     * thread only.
     *
     * @param ended The session.
     * @param reason Why.
     */
    private static void refused(ClientSession ended, @NonNull String reason) {
        if (session != ended || session == null) {
            return;
        }
        stop();
        if (menus != null) {
            menus.showMainMenu(reason);
        }
    }

    /**
     * A session's connection is gone: stop playing, if it is still the one being played. Main
     * thread only.
     *
     * @param ended The session.
     */
    private static void lost(@NonNull ClientSession ended) {
        if (session == ended) {
            log.warn("The connection to the server is gone");
            stop();
            if (menus != null) {
                menus.showMainMenu();
            }
        }
    }

    /**
     * Put the camera at the player's eye once the server says where the player is, and start
     * stepping frames. The keys move the player from now on, not the camera.
     *
     * @param joined The server's answer.
     */
    private static void onJoined(@NonNull Joined joined) {
        log.info(
                "Joined as {} at {}, {}, {} on frame {}",
                joined.getPlayerId(),
                joined.getX(),
                joined.getY(),
                joined.getZ(),
                joined.getFrame());
        final Camera camera = GraphicsManager.getScene().getCamera();
        camera.setPosition(joined.getX(), joined.getY() + EYE_HEIGHT, joined.getZ());
        camera.setRotation(joined.getPitch(), joined.getYaw());
        final CameraManager cameras = GraphicsManager.getCameraManager();
        if (cameras != null) {
            cameras.setMoving(false);
        }
        // The player wears the design they saved in the character creator, if any
        final ClientSession joinedSession = session;
        if (joinedSession != null) {
            UserDataUtil.look().ifPresent(joinedSession::setLook);
        }
    }

    /**
     * Run the command frames that are due, send their inputs, and place the camera. A main loop
     * stage.
     *
     * @return The stage status.
     */
    private static int play() {
        final ClientSession playing = session;
        if (playing == null || playing.getPrediction() == null) {
            return 0;
        }
        if (sky != null && playing.getClock().isKnown()) {
            sky.update(playing.getClock().now());
            played.updateWeather();
        }
        handleMenuKeys();
        if (session != playing) {
            // Left the game from the menu
            return 0;
        }
        handleInventoryKeys(playing);
        final Prediction prediction = playing.getPrediction();
        final FrameClock clock = playing.getFrameClock();
        final long now = System.nanoTime();
        final boolean inMenu =
                (menus != null && menus.isShowing())
                        || (chat != null && chat.isOpen())
                        || (inventoryScreen != null && inventoryScreen.isOpen());
        updateMouseLook(inMenu);
        if (paused) {
            played.draw(clock.frameStartNanos() + clock.getFrameNanos());
            played.updateBlockEffects(now);
            return 0;
        }
        sampler.watch(inMenu);
        final int due = clock.due(now, MAX_FRAMES_PER_UPDATE);
        for (int i = 0; i < due; ++i) {
            final PlayerInput input = inMenu ? sampler.still() : sampler.sample();
            final long frame = prediction.step(input);
            playing.predictPlace(frame, input);
            playing.predictBreak(frame);
            played.splash(prediction.movement(frame - 1), prediction.movement(frame));
        }
        if (due > 0) {
            playing.sendInputs();
        }
        played.draw(now);
        played.updateBlockEffects(now);
        played.report();
        return 0;
    }

    /**
     * Hold the mouse for looking around while playing, and let it go for menus and the chat, or
     * while the free-mouse key is held, to click the debug overlay or a tool window.
     *
     * @param inMenu Whether a menu or the chat is open.
     */
    private static void updateMouseLook(boolean inMenu) {
        final CameraManager cameras = GraphicsManager.getCameraManager();
        if (cameras != null) {
            cameras.setMouseLook(
                    !inMenu && !GraphicsManager.getControls().isDown(GameControls.FREE_MOUSE));
        }
    }

    /** Open or step back through the pause menu when the pause key is pressed. */
    private static void handleMenuKeys() {
        if (menus == null || (chat != null && chat.isOpen())) {
            // The chat box handles its own keys
            return;
        }
        final Controls controls = GraphicsManager.getControls();
        if (inventoryScreen != null && inventoryScreen.isOpen()) {
            // The pause key closes the inventory, and chat waits until it is closed
            if (controls.wasPressed(GameControls.PAUSE)) {
                inventoryScreen.close();
            }
            return;
        }
        if (controls.wasPressed(GameControls.PAUSE)) {
            if (menus.isShowing()) {
                menus.back();
            } else {
                pause();
            }
            return;
        }
        if (menus.isShowing() || chat == null) {
            return;
        }
        if (controls.wasPressed(GameControls.COMMAND)) {
            chat.open("/", typedBy(GameControls.COMMAND));
        } else if (controls.wasPressed(GameControls.CHAT)) {
            chat.open("", typedBy(GameControls.CHAT));
        } else if (controls.wasPressed(GameControls.CHAT_ALTERNATE)) {
            chat.open("", typedBy(GameControls.CHAT_ALTERNATE));
        }
    }

    /**
     * Open and close the inventory, show hotbars and select slots, as the keys and the mouse wheel
     * say. The hotbar shows except in spectator mode.
     *
     * @param playing The session.
     */
    private static void handleInventoryKeys(@NonNull ClientSession playing) {
        if (hotbar == null || inventoryScreen == null || playing.getPrediction() == null) {
            return;
        }
        final boolean spectator = playing.getPrediction().gameMode() == GameMode.SPECTATOR;
        hotbar.setShown(!spectator);
        if (spectator) {
            inventoryScreen.close();
            return;
        }
        if ((menus != null && menus.isShowing()) || (chat != null && chat.isOpen())) {
            return;
        }
        final Controls controls = GraphicsManager.getControls();
        final ClientInventory inventory = playing.getInventory();
        if (controls.wasPressed(GameControls.INVENTORY) && !inventoryScreen.isTyping()) {
            if (inventoryScreen.isOpen()) {
                inventoryScreen.close();
            } else {
                inventoryScreen.open();
            }
        }
        for (int i = 0; i < GameControls.SHOW_HOTBARS.size(); ++i) {
            if (controls.wasPressed(GameControls.SHOW_HOTBARS.get(i))) {
                inventory.showBar(i);
            }
        }
        int slotPressed = -1;
        for (int i = 0; i < GameControls.HOTBAR_SLOTS.size(); ++i) {
            if (controls.wasPressed(GameControls.HOTBAR_SLOTS.get(i))) {
                slotPressed = i;
            }
        }
        if (inventoryScreen.isOpen()) {
            // Number keys point slots at the item under the mouse instead
            inventoryScreen.update(slotPressed);
            return;
        }
        if (slotPressed >= 0) {
            inventory.select(slotPressed);
        }
        if (controls.wasPressed(GameControls.PICK_BLOCK)
                && !controls.isDown(GameControls.FREE_MOUSE)
                && !IkGui.getIO().wantCaptureMouse) {
            playing.pickBlock();
        }
        // The wheel by default: down for the next slot, and with Ctrl, the next hotbar
        if (!controls.isDown(GameControls.FREE_MOUSE)) {
            if (controls.wasPressed(GameControls.NEXT_SLOT)) {
                inventory.select(inventory.getSelectedSlot() + 1);
            }
            if (controls.wasPressed(GameControls.PREVIOUS_SLOT)) {
                inventory.select(inventory.getSelectedSlot() - 1);
            }
            if (controls.wasPressed(GameControls.NEXT_HOTBAR)) {
                inventory.showBar(inventory.getShownBar() + 1);
            }
            if (controls.wasPressed(GameControls.PREVIOUS_HOTBAR)) {
                inventory.showBar(inventory.getShownBar() - 1);
            }
        }
    }

    /** The inventory screen's view of the session being played. Main thread only. */
    private static final class PlayingInventory implements InventoryScreen.Player {
        @Override
        public ClientInventory inventory() {
            return session == null ? null : session.getInventory();
        }

        @Override
        public boolean creative() {
            return session != null
                    && session.getPrediction() != null
                    && session.getPrediction().gameMode() == GameMode.CREATIVE;
        }

        @Override
        public void setHotbarSlot(int slot, @NonNull String item) {
            if (session != null) {
                session.sendHotbarSlot(slot, item);
            }
        }

        @Override
        public void creativeItems(@NonNull String item, long count) {
            if (session != null) {
                session.sendCreativeItems(item, count);
            }
        }
    }

    /**
     * The character the key an action was just pressed with types, if it is a plain letter, digit
     * or slash, so the chat box can undo it when the key that opened the box types it too.
     *
     * @param action The action.
     * @return The character, or blank.
     */
    private static String typedBy(@NonNull String action) {
        final KeyBinding binding = GraphicsManager.getControls().heldBinding(action);
        if (binding.ctrl() || binding.alt()) {
            return "";
        }
        final String name = binding.key().name();
        if (name.length() == 1) {
            final String letter = name.toLowerCase(java.util.Locale.ROOT);
            return binding.shift() ? letter.toUpperCase(java.util.Locale.ROOT) : letter;
        }
        return binding.key() == Key.FORWARD_SLASH ? "/" : "";
    }

    /** Light the scene by the world's clock and switch to drawing the world. */
    private static void setUpScene() {
        sky = new SkyLight(GraphicsManager.getScene());
        sky.update(WorldTime.START_TICKS);
        // The debug stage draws nothing until something asks for debug lines, like the overlay
        GraphicsManager.swapPipeline(RenderConfig.WORLD.withDebug(true));
    }

    /** Private constructor so this class is not instantiated. */
    private SinglePlayerGame() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
