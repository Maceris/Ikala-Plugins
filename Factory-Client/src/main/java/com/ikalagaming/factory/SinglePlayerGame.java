package com.ikalagaming.factory;

import com.ikalagaming.factory.client.BlockCollisions;
import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.client.Definitions;
import com.ikalagaming.factory.client.FrameClock;
import com.ikalagaming.factory.client.GameControls;
import com.ikalagaming.factory.client.OtherPlayers;
import com.ikalagaming.factory.client.PlacePresses;
import com.ikalagaming.factory.client.Prediction;
import com.ikalagaming.factory.gui.AimOutline;
import com.ikalagaming.factory.gui.ChatBox;
import com.ikalagaming.factory.gui.CrackOverlay;
import com.ikalagaming.factory.gui.GameMenus;
import com.ikalagaming.factory.gui.HotbarHud;
import com.ikalagaming.factory.gui.InventoryScreen;
import com.ikalagaming.factory.gui.InventorySettings;
import com.ikalagaming.factory.gui.ItemCatalog;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.base.Connection;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.udp.PacketEndpoint;
import com.ikalagaming.factory.networking.udp.UdpClient;
import com.ikalagaming.factory.networking.udp.UdpConnection;
import com.ikalagaming.factory.networking.udp.UdpServer;
import com.ikalagaming.factory.render.BlockEffects;
import com.ikalagaming.factory.render.CreatureRenderer;
import com.ikalagaming.factory.render.Footprints;
import com.ikalagaming.factory.render.ItemRenderer;
import com.ikalagaming.factory.render.PlayerCharacters;
import com.ikalagaming.factory.render.PlayerSplashes;
import com.ikalagaming.factory.render.SkyLight;
import com.ikalagaming.factory.render.WaterRenderer;
import com.ikalagaming.factory.render.WeatherLook;
import com.ikalagaming.factory.render.WorldRenderer;
import com.ikalagaming.factory.render.looks.BlockLooks;
import com.ikalagaming.factory.render.looks.WaterLooks;
import com.ikalagaming.factory.save.SaveSummary;
import com.ikalagaming.factory.saves.SaveUtil;
import com.ikalagaming.factory.saves.UserDataUtil;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.graphics.CameraManager;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.Window;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.input.Controls;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.launcher.Launcher;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

    /** How often the client's chunk count is logged when it changes, in milliseconds. */
    private static final long REPORT_INTERVAL_MILLIS = 5000;

    /** How often the client's state is logged when nothing changes, in milliseconds. */
    private static final long IDLE_REPORT_MILLIS = 30_000;

    /** The most command frames run in one drawn frame; any more wait for the next one. */
    private static final int MAX_FRAMES_PER_UPDATE = 8;

    /** Radians in a turn. */
    private static final double TURN_RADIANS = 2 * Math.PI;

    /** The session of the game being played, or null. Main thread only. */
    private static ClientSession session;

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

    /**
     * Whether the player has creative flight on, toggled by tapping jump twice. Main thread only.
     */
    private static boolean flying;

    /** Whether jump was down when the last input was sampled, to see presses. */
    private static boolean jumpWasDown;

    /** When holding the place button places. Main thread only. */
    private static PlacePresses placePresses = new PlacePresses();

    /** The command frame jump was last pressed on, to see double taps. */
    private static long lastJumpPress = Long.MIN_VALUE / 2;

    /** How many command frames apart two jump presses can be to toggle flight: about 0.3 s. */
    private static final int DOUBLE_TAP_FRAMES = 18;

    /** Draws the chunks the server sends, or null. */
    private static WorldRenderer renderer;

    /** Draws item entities, while playing. */
    private static ItemRenderer itemRenderer;

    /** Draws the creatures. Render thread only. */
    private static CreatureRenderer creatureRenderer;

    /** Whether a throw key was down when input was last sampled, so holding throws once. */
    private static boolean dropWasDown;

    /** Ripples and splashes from the player in water. Main thread only. */
    private static PlayerSplashes splashes = new PlayerSplashes();

    /** Draws the water the server sends, or null. */
    private static WaterRenderer water;

    /** The lights and particle effects of blocks like fire, or null. */
    private static BlockEffects blockEffects;

    /** Draws the other players, or null when not playing or without Ikala-Characters. */
    private static PlayerCharacters characters;

    /** Lights the world by its clock, or null. */
    private static SkyLight sky;

    /** Shows the world's weather, or null. */
    private static WeatherLook weatherLook;

    /** Presses footprints into snow, or null. */
    private static Footprints footprints;

    /** The save last asked for, until the game is left, or null. Main thread only. */
    private static SaveSummary opening;

    /** The main loop stage that plays, or null. */
    private static UUID playStage;

    /** When the chunk count was last logged, in milliseconds. */
    private static long lastReportMillis;

    /** The chunk count last logged. */
    private static int lastReported = -1;

    /** The player's movement last logged, or null. */
    private static Movement lastReportedMovement;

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
        if (characters == null || session == null) {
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
        return characters != null
                && session != null
                && characters.isShown(session.getOthers().selfEntity());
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
        flying = false;
        jumpWasDown = false;
        dropWasDown = false;
        opening = null;
        // The next game's frames start over
        placePresses = new PlacePresses();
        lastJumpPress = Long.MIN_VALUE / 2;
        if (playStage != null) {
            Launcher.removeMainThreadStage(playStage);
            playStage = null;
        }
        final CameraManager cameras = GraphicsManager.getCameraManager();
        if (cameras != null) {
            cameras.setMoving(true);
            cameras.setMouseLook(false);
        }
        if (characters != null) {
            characters.close();
            characters = null;
        }
        if (session != null) {
            session.getOthers().clear();
            session.close();
            session = null;
        }
        lastReportedMovement = null;
        lastReported = -1;
        if (chat != null) {
            chat.clear();
        }
        if (inventoryScreen != null) {
            inventoryScreen.close();
        }
        if (hotbar != null) {
            hotbar.setShown(false);
        }
        if (itemRenderer != null) {
            itemRenderer.close();
            itemRenderer = null;
        }
        if (creatureRenderer != null) {
            creatureRenderer.close();
            creatureRenderer = null;
        }
        if (renderer != null) {
            renderer.close();
            renderer = null;
        }
        if (weatherLook != null) {
            weatherLook.close();
            weatherLook = null;
        }
        footprints = null;
        if (water != null) {
            water.close();
            water = null;
        }
        if (blockEffects != null) {
            blockEffects.close();
            blockEffects = null;
        }
        splashes = new PlayerSplashes();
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
        final Footprints prints = footprints;
        return prints == null ? 0 : prints.pressed();
    }

    /**
     * The lights and particle effects of blocks in the world being played.
     *
     * @return They, or null when not playing.
     */
    public static BlockEffects getBlockEffects() {
        return blockEffects;
    }

    /**
     * What draws the creatures of the world being played. Render thread only.
     *
     * @return It, or null when not playing.
     */
    public static CreatureRenderer getCreatureRenderer() {
        return creatureRenderer;
    }

    /**
     * The renderer drawing the world being played.
     *
     * @return The renderer, or null when not playing.
     */
    public static WorldRenderer getRenderer() {
        return renderer;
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
        return flying;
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
        final Connection connection = LocalServer.connect(joining);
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
                    item -> renderer == null ? null : renderer.icon(item);
            hotbar.setIcons(icons);
            inventoryScreen.setIcons(icons);
        }
        joining.setOnChat(
                text -> {
                    chat.add(text);
                    GameScripts.heard(text.plain());
                });
        renderer =
                new WorldRenderer(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                        BlockCollisions.states());
        joining.getWorld().addListener(renderer);
        itemRenderer =
                new ItemRenderer(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME), renderer);
        creatureRenderer =
                new CreatureRenderer(GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME));
        water =
                new WaterRenderer(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                        renderer::isFluid,
                        new WaterLooks(BlockLooks.defaultRoots()));
        joining.getWorld().addListener(water);
        weatherLook =
                new WeatherLook(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                        GraphicsManager.getScene(),
                        water,
                        renderer::snowMaterial);
        footprints =
                new Footprints(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                        joining.getWorld()::snow);
        blockEffects =
                new BlockEffects(
                        GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME),
                        renderer.looks(),
                        BlockCollisions.states());
        joining.getWorld().addListener(blockEffects);
        characters = PlayerCharacters.open();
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
            updateWeather(playing);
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
            placeCamera(prediction, clock, clock.frameStartNanos() + clock.getFrameNanos());
            drawPlayers(
                    playing, prediction, clock, clock.frameStartNanos() + clock.getFrameNanos());
            drawItems(playing, prediction, clock, clock.frameStartNanos() + clock.getFrameNanos());
            updateBlockEffects(now);
            return 0;
        }
        final int due = clock.due(now, MAX_FRAMES_PER_UPDATE);
        for (int i = 0; i < due; ++i) {
            final PlayerInput input = inMenu ? stillInput() : sampleInput();
            final long frame = prediction.step(input);
            playing.predictPlace(frame, input);
            playing.predictBreak(frame);
            splash(playing, prediction.movement(frame - 1), prediction.movement(frame));
        }
        if (due > 0) {
            playing.sendInputs();
        }
        placeCamera(prediction, clock, now);
        drawPlayers(playing, prediction, clock, now);
        drawItems(playing, prediction, clock, now);
        updateBlockEffects(now);
        report(playing);
        return 0;
    }

    /**
     * Show the lights and particle effects of the blocks nearest the camera, and flicker them.
     *
     * @param now The time, from {@link System#nanoTime()}.
     */
    private static void updateBlockEffects(long now) {
        if (blockEffects != null) {
            blockEffects.update(GraphicsManager.getScene().getCamera().getPosition(), now);
        }
    }

    /**
     * Place the other players where they were a little before the drawn frame, and the player where
     * the camera is, and draw them.
     *
     * @param playing The session.
     * @param prediction The prediction.
     * @param clock When frames run.
     * @param now The time, from {@link System#nanoTime()}.
     */
    private static void drawPlayers(
            @NonNull ClientSession playing,
            @NonNull Prediction prediction,
            @NonNull FrameClock clock,
            long now) {
        if (characters == null) {
            return;
        }
        final double t =
                Math.clamp((double) (now - clock.frameStartNanos()) / clock.getFrameNanos(), 0, 1);
        playing.getOthers().update(prediction.getFrame() - 1 + t);
        // The player's own character goes where the camera is, its head seen only in shadows
        final long frame = prediction.getFrame();
        final long self =
                playing.getOthers()
                        .placeSelf(
                                OtherPlayers.between(
                                        prediction.movement(frame - 1),
                                        prediction.movement(frame),
                                        t));
        characters.setFirstPerson(self);
        characters.update(playing.getOthers().getWorld());
        pressFootprints(playing, prediction, t);
    }

    /**
     * Show the weather at the world's time, with rain or snow by what falls where the camera is.
     *
     * @param playing The session.
     */
    private static void updateWeather(@NonNull ClientSession playing) {
        if (weatherLook == null) {
            return;
        }
        final Vector3d camera = GraphicsManager.getScene().getCamera().getPosition();
        final String biome =
                playing.getWorld()
                        .biome(
                                (long) Math.floor(camera.x),
                                (long) Math.floor(camera.y),
                                (long) Math.floor(camera.z));
        final Weather.Falling here =
                biome == null ? Weather.Falling.RAIN : playing.getClimates().in(biome);
        weatherLook.update(playing.getWeather().at(playing.getClock().now()), here);
    }

    /**
     * Press the footprints of the player and the others drawn, where they walk on snow.
     *
     * @param playing The session.
     * @param prediction The prediction.
     * @param t How far the drawn frame is between the last two, 0 to 1.
     */
    private static void pressFootprints(
            @NonNull ClientSession playing, @NonNull Prediction prediction, double t) {
        if (footprints == null) {
            return;
        }
        final OtherPlayers others = playing.getOthers();
        final long frame = prediction.getFrame();
        final Set<Long> present = new HashSet<>();
        final Movement own =
                OtherPlayers.between(prediction.movement(frame - 1), prediction.movement(frame), t);
        walk(others.selfEntity(), own, present);
        for (int i = 0; i < others.count(); ++i) {
            final long entity = others.drawnEntity(i);
            final Movement at = others.getWorld().get(PlayerSimulation.MOVEMENT, entity);
            if (at != null) {
                walk(entity, at, present);
            }
        }
        footprints.keepOnly(present);
    }

    /**
     * Follow one walker for footprints.
     *
     * @param entity The walker.
     * @param at Where it is.
     * @param present The walkers seen this frame, which it joins.
     */
    private static void walk(long entity, @NonNull Movement at, @NonNull Set<Long> present) {
        present.add(entity);
        footprints.walk(
                entity,
                (double) at.x() / Fixed.ONE,
                (double) at.y() / Fixed.ONE,
                (double) at.z() / Fixed.ONE,
                at.onGround() && at.mode() == MoveMode.WALKING);
    }

    /**
     * Draw the item entities and creatures a little in the past, flying picked up items to whoever
     * took them.
     *
     * @param playing The session.
     * @param prediction The prediction.
     * @param clock When frames run.
     * @param now The time, from {@link System#nanoTime()}.
     */
    private static void drawItems(
            @NonNull ClientSession playing,
            @NonNull Prediction prediction,
            @NonNull FrameClock clock,
            long now) {
        if (itemRenderer == null) {
            return;
        }
        final double t =
                Math.clamp((double) (now - clock.frameStartNanos()) / clock.getFrameNanos(), 0, 1);
        final long frame = prediction.getFrame();
        if (creatureRenderer != null) {
            creatureRenderer.update(playing.getCreatures(), frame - 1 + t);
        }
        final Movement own =
                OtherPlayers.between(prediction.movement(frame - 1), prediction.movement(frame), t);
        itemRenderer.update(
                playing.getItems(),
                frame - 1 + t,
                entity -> {
                    final Movement at = playing.getOthers().drawnMovement(entity, own);
                    return at == null
                            ? null
                            : new Vector3d(
                                    (double) at.x() / Fixed.ONE,
                                    (double) at.y() / Fixed.ONE,
                                    (double) at.z() / Fixed.ONE);
                });
    }

    /**
     * Ripple and splash the water where one frame took the player.
     *
     * @param playing The session.
     * @param before The movement before the frame.
     * @param after The movement after it.
     */
    private static void splash(
            @NonNull ClientSession playing, @NonNull Movement before, @NonNull Movement after) {
        final WorldRenderer blocks = renderer;
        if (blocks == null) {
            return;
        }
        final List<PlayerSplashes.Splash> made =
                splashes.step(
                        before,
                        after,
                        (x, y, z) -> {
                            final String block = playing.getWorld().blockName(x, y, z);
                            return block != null && blocks.isFluid(block);
                        });
        if (made.isEmpty()) {
            return;
        }
        final GraphicsContext graphics = GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME);
        for (PlayerSplashes.Splash splash : made) {
            log.trace(
                    "Splash at {}, {} m across, {} m high",
                    splash.position(),
                    splash.radius() * 2,
                    splash.strength());
            graphics.water().disturb(splash.position(), splash.radius(), splash.strength());
        }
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
     * The character a key bound to an action types, if it is a plain letter, digit or slash, so the
     * chat box can undo it when the key that opened the box types it too.
     *
     * @param action The action.
     * @return The character, or blank.
     */
    private static String typedBy(@NonNull String action) {
        final KeyBinding binding = GraphicsManager.getControls().binding(action);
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

    /**
     * No buttons, looking where the camera looks, for frames while a menu has the keys.
     *
     * @return The input.
     */
    private static PlayerInput stillInput() {
        // Flight stays as it was, so a flying player doesn't drop while in a menu
        return sampleLook(flying ? PlayerInput.FLY : 0);
    }

    /**
     * What the player is doing now: the keys held in the scene window, unless a window is taking
     * the keyboard, and where the camera looks.
     *
     * @return The input.
     */
    private static PlayerInput sampleInput() {
        int buttons = 0;
        final Window window = GraphicsManager.getSceneWindow();
        if (window != null && !IkGui.getIO().wantCaptureKeyboard) {
            final Controls controls = GraphicsManager.getControls();
            buttons |= controls.isDown(GameControls.FORWARD) ? PlayerInput.FORWARD : 0;
            buttons |= controls.isDown(GameControls.BACK) ? PlayerInput.BACK : 0;
            buttons |= controls.isDown(GameControls.LEFT) ? PlayerInput.LEFT : 0;
            buttons |= controls.isDown(GameControls.RIGHT) ? PlayerInput.RIGHT : 0;
            buttons |= controls.isDown(GameControls.JUMP) ? PlayerInput.UP : 0;
            buttons |= controls.isDown(GameControls.SNEAK) ? PlayerInput.DOWN : 0;
            buttons |= controls.isDown(GameControls.SPRINT) ? PlayerInput.SPRINT : 0;
            updateFlight(controls.isDown(GameControls.JUMP));
            final boolean aiming =
                    !controls.isDown(GameControls.FREE_MOUSE) && !IkGui.getIO().wantCaptureMouse;
            final boolean place = controls.isDown(GameControls.PLACE) && aiming;
            buttons |= placePresses.press(place, nextFrame()) ? PlayerInput.PLACE : 0;
            buttons |= controls.isDown(GameControls.USE) && aiming ? PlayerInput.USE : 0;
            // Ctrl+Q holds only the throw-all binding, which outranks plain Q
            final boolean dropAll = controls.isDown(GameControls.DROP_ALL);
            final boolean drop = dropAll || controls.isDown(GameControls.DROP);
            if (drop && !dropWasDown) {
                buttons |= PlayerInput.DROP | (dropAll ? PlayerInput.DROP_ALL : 0);
            }
            dropWasDown = drop;
        }
        buttons |= flying ? PlayerInput.FLY : 0;
        return sampleLook(buttons);
    }

    /**
     * Toggle creative flight on a double tap of jump, and let go of it on landing or outside
     * creative, from the predicted state before the frame being sampled.
     *
     * @param jump Whether jump is held.
     */
    private static void updateFlight(boolean jump) {
        final Prediction prediction = session == null ? null : session.getPrediction();
        if (prediction == null) {
            return;
        }
        final long frame = prediction.getFrame() + 1;
        final boolean creative = prediction.gameMode() == GameMode.CREATIVE;
        if (jump && !jumpWasDown) {
            if (creative && frame - lastJumpPress <= DOUBLE_TAP_FRAMES) {
                flying = !flying;
                lastJumpPress = Long.MIN_VALUE / 2;
            } else {
                lastJumpPress = frame;
            }
        }
        jumpWasDown = jump;
        final Movement now = prediction.movement(prediction.getFrame());
        if (!creative || (flying && now.mode() == MoveMode.FLYING && now.onGround())) {
            flying = false;
        }
    }

    /**
     * The frame the input being sampled is for.
     *
     * @return The frame, or 0 before joining.
     */
    private static long nextFrame() {
        final Prediction prediction = session == null ? null : session.getPrediction();
        return prediction == null ? 0 : prediction.getFrame() + 1;
    }

    /**
     * An input with buttons, looking where the camera looks.
     *
     * @param buttons The buttons held.
     * @return The input.
     */
    private static PlayerInput sampleLook(int buttons) {
        final Camera camera = GraphicsManager.getScene().getCamera();
        final int yaw = Angle.wrap(Math.round(camera.getRotation().y / TURN_RADIANS * Angle.TURN));
        final int pitch =
                Math.clamp(
                        Math.round(camera.getRotation().x / TURN_RADIANS * Angle.TURN),
                        -Angle.QUARTER,
                        Angle.QUARTER);
        final ClientInventory inventory = session == null ? null : session.getInventory();
        final int slot =
                inventory == null
                        ? 0
                        : inventory.getShownBar() * Hotbars.SLOTS + inventory.getSelectedSlot();
        return new PlayerInput(buttons, yaw, pitch, slot);
    }

    /**
     * Put the camera at the player's eye, between the last two frames by how far the clock is into
     * the next one, so it moves smoothly at any drawing rate.
     *
     * @param prediction The prediction.
     * @param clock When frames run.
     * @param now The time, from {@link System#nanoTime()}.
     */
    private static void placeCamera(
            @NonNull Prediction prediction, @NonNull FrameClock clock, long now) {
        final long frame = prediction.getFrame();
        final Movement before = prediction.movement(frame - 1);
        final Movement after = prediction.movement(frame);
        final double t =
                Math.clamp((double) (now - clock.frameStartNanos()) / clock.getFrameNanos(), 0, 1);
        final double x = (before.x() + (after.x() - before.x()) * t) / Fixed.ONE;
        final double y = (before.y() + (after.y() - before.y()) * t) / Fixed.ONE;
        final double z = (before.z() + (after.z() - before.z()) * t) / Fixed.ONE;
        GraphicsManager.getScene().getCamera().setPosition(x, y + EYE_HEIGHT, z);
    }

    /**
     * Log the client's chunks, the time and the player now and then, when the count changes or the
     * player moved.
     *
     * @param playing The session.
     */
    private static void report(@NonNull ClientSession playing) {
        final long nowMillis = System.currentTimeMillis();
        final int chunks = playing.getWorld().size();
        final Prediction prediction = playing.getPrediction();
        final Movement movement = prediction.movement(prediction.getFrame());
        final boolean moved =
                lastReportedMovement == null
                        || movement.x() != lastReportedMovement.x()
                        || movement.y() != lastReportedMovement.y()
                        || movement.z() != lastReportedMovement.z();
        final long since = nowMillis - lastReportMillis;
        if (since < REPORT_INTERVAL_MILLIS
                || (chunks == lastReported && !moved && since < IDLE_REPORT_MILLIS)) {
            return;
        }
        lastReported = chunks;
        lastReportMillis = nowMillis;
        lastReportedMovement = movement;
        // The debug overlay shows these all the time; the log has them for headless checks
        log.trace(
                "The client has {} chunks, {} with sections; it is {} o'clock; the player is at"
                        + " {}, {}, {} on frame {}, {} mispredicts, server holds {} inputs and"
                        + " missed {}; round trip {} ms, {} frames ahead, aiming for {}, rate {}%,"
                        + " {} resyncs",
                chunks,
                renderer == null ? 0 : renderer.sectionCount(),
                String.format("%.2f", WorldTime.hour(playing.getClock().now())),
                String.format("%.2f", (double) movement.x() / Fixed.ONE),
                String.format("%.2f", (double) movement.y() / Fixed.ONE),
                String.format("%.2f", (double) movement.z() / Fixed.ONE),
                prediction.getFrame(),
                prediction.getMispredicts(),
                prediction.getServerBuffered(),
                prediction.getServerMisses(),
                String.format("%.1f", playing.getFrameClock().roundTripMillis()),
                prediction.getFrame() - prediction.getAcknowledged(),
                playing.getFrameClock().getTarget(),
                String.format("%.1f", playing.getFrameClock().rate() * 100),
                playing.getFrameClock().getResyncs());
        if (playing.getConnection() instanceof UdpConnection udp) {
            log.trace(
                    "UDP traffic: {} B/s up, {} B/s down",
                    Math.round(udp.sendRate()),
                    Math.round(udp.receiveRate()));
        }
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
