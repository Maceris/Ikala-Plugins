package com.ikalagaming.factory;

import com.ikalagaming.factory.client.BlockCollisions;
import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.client.FrameClock;
import com.ikalagaming.factory.client.OtherPlayers;
import com.ikalagaming.factory.client.Prediction;
import com.ikalagaming.factory.networking.udp.UdpConnection;
import com.ikalagaming.factory.render.BlockEffects;
import com.ikalagaming.factory.render.CreatureRenderer;
import com.ikalagaming.factory.render.Footprints;
import com.ikalagaming.factory.render.ItemRenderer;
import com.ikalagaming.factory.render.PlayerCharacters;
import com.ikalagaming.factory.render.PlayerSplashes;
import com.ikalagaming.factory.render.WaterRenderer;
import com.ikalagaming.factory.render.WeatherLook;
import com.ikalagaming.factory.render.WorldRenderer;
import com.ikalagaming.factory.render.looks.BlockLooks;
import com.ikalagaming.factory.render.looks.WaterLooks;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.util.List;

/**
 * The world being played: its session, and everything that draws it. Closing it leaves the world
 * and removes what was drawn. Main thread only.
 */
@Slf4j
final class PlayedWorld implements AutoCloseable {

    /** How often the client's chunk count is logged when it changes, in milliseconds. */
    private static final long REPORT_INTERVAL_MILLIS = 5000;

    /** How often the client's state is logged when nothing changes, in milliseconds. */
    private static final long IDLE_REPORT_MILLIS = 30_000;

    /** The session. */
    private final ClientSession session;

    /** What it is drawn with. */
    private final GraphicsContext graphics;

    /** Draws the chunks the server sends. */
    @Getter private final WorldRenderer renderer;

    /** Draws item entities. */
    private final ItemRenderer itemRenderer;

    /** Draws the creatures. */
    @Getter private final CreatureRenderer creatureRenderer;

    /** Draws the water the server sends. */
    private final WaterRenderer water;

    /** Shows the world's weather. */
    private final WeatherLook weatherLook;

    /** Presses footprints into snow. */
    @Getter private final Footprints footprints;

    /** The lights and particle effects of blocks like fire. */
    @Getter private final BlockEffects blockEffects;

    /** Draws the players, or null without Ikala-Characters. */
    @Getter private final PlayerCharacters characters;

    /** Ripples and splashes from the player in water. */
    private final PlayerSplashes splashes = new PlayerSplashes();

    /** Whether there is water at a block. */
    private final PlayerSplashes.WaterAt waterAt = this::isWater;

    /** Where players are, for the items flying to them. */
    private final ItemRenderer.PlayerPlaces places = this::findPlayer;

    /** Where the player is in the frame being drawn. */
    private Movement own;

    /** When the chunk count was last logged, in milliseconds. */
    private long lastReportMillis;

    /** The chunk count last logged. */
    private int lastReported = -1;

    /** The player's movement last logged, or null. */
    private Movement lastReportedMovement;

    /**
     * Get ready to draw a session's world.
     *
     * @param session The session, not yet connected.
     */
    PlayedWorld(@NonNull ClientSession session) {
        this.session = session;
        graphics = GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME);
        renderer = new WorldRenderer(graphics, BlockCollisions.states());
        session.getWorld().addListener(renderer);
        itemRenderer = new ItemRenderer(graphics, renderer);
        creatureRenderer = new CreatureRenderer(graphics);
        water =
                new WaterRenderer(
                        graphics, renderer::isFluid, new WaterLooks(BlockLooks.defaultRoots()));
        session.getWorld().addListener(water);
        weatherLook =
                new WeatherLook(
                        graphics, GraphicsManager.getScene(), water, renderer::snowMaterial);
        footprints = new Footprints(graphics, session.getWorld()::snow);
        blockEffects = new BlockEffects(graphics, renderer.looks(), BlockCollisions.states());
        session.getWorld().addListener(blockEffects);
        characters = PlayerCharacters.open();
    }

    /**
     * Put the camera at the player's eye, and everything that moves where it is at a time: the
     * player between the last two frames by how far the clock is into the next one, so it moves
     * smoothly at any drawing rate, and the rest a little in the past.
     *
     * @param now The time, from {@link System#nanoTime()}.
     */
    void draw(long now) {
        final Prediction prediction = session.getPrediction();
        final FrameClock clock = session.getFrameClock();
        final long frame = prediction.getFrame();
        final double t =
                Math.clamp((double) (now - clock.frameStartNanos()) / clock.getFrameNanos(), 0, 1);
        final Movement before = prediction.movement(frame - 1);
        final Movement after = prediction.movement(frame);
        placeCamera(before, after, t);
        own = OtherPlayers.between(before, after, t);
        final double clientFrame = frame - 1 + t;
        drawPlayers(clientFrame);
        creatureRenderer.update(session.getCreatures(), clientFrame);
        itemRenderer.update(session.getItems(), clientFrame, places);
    }

    /**
     * Show the lights and particle effects of the blocks nearest the camera, and flicker them.
     *
     * @param now The time, from {@link System#nanoTime()}.
     */
    void updateBlockEffects(long now) {
        blockEffects.update(GraphicsManager.getScene().getCamera().getPosition(), now);
    }

    /**
     * Put the camera at the player's eye, part way between two frames.
     *
     * @param before The movement in the first.
     * @param after The movement in the second.
     * @param t How far between them, 0 to 1.
     */
    private static void placeCamera(@NonNull Movement before, @NonNull Movement after, double t) {
        final double x = (before.x() + (after.x() - before.x()) * t) / Fixed.ONE;
        final double y = (before.y() + (after.y() - before.y()) * t) / Fixed.ONE;
        final double z = (before.z() + (after.z() - before.z()) * t) / Fixed.ONE;
        GraphicsManager.getScene().getCamera().setPosition(x, y + SinglePlayerGame.EYE_HEIGHT, z);
    }

    /**
     * Place the other players where they were a little before the drawn frame, and the player where
     * the camera is, and draw them.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     */
    private void drawPlayers(double clientFrame) {
        if (characters == null) {
            return;
        }
        final OtherPlayers others = session.getOthers();
        others.update(clientFrame);
        // The player's own character goes where the camera is, its head seen only in shadows
        characters.setFirstPerson(others.placeSelf(own));
        characters.update(others.getWorld());
        pressFootprints();
    }

    /** Press the footprints of the player and the others drawn, where they walk on snow. */
    private void pressFootprints() {
        final OtherPlayers others = session.getOthers();
        walk(others.selfEntity(), own);
        for (int i = 0; i < others.count(); ++i) {
            final long entity = others.drawnEntity(i);
            final Movement at = others.getWorld().get(PlayerSimulation.MOVEMENT, entity);
            if (at != null) {
                walk(entity, at);
            }
        }
        footprints.forgetGone();
    }

    /**
     * Follow one walker for footprints.
     *
     * @param entity The walker.
     * @param at Where it is.
     */
    private void walk(long entity, @NonNull Movement at) {
        footprints.walk(
                entity,
                (double) at.x() / Fixed.ONE,
                (double) at.y() / Fixed.ONE,
                (double) at.z() / Fixed.ONE,
                at.onGround() && at.mode() == MoveMode.WALKING);
    }

    /**
     * Find where a player is drawn.
     *
     * @param entity Their entity on the server.
     * @param into Where to put the middle of their feet.
     * @return False if they aren't near.
     */
    private boolean findPlayer(long entity, @NonNull Vector3d into) {
        final Movement at = session.getOthers().drawnMovement(entity, own);
        if (at == null) {
            return false;
        }
        into.set(
                (double) at.x() / Fixed.ONE,
                (double) at.y() / Fixed.ONE,
                (double) at.z() / Fixed.ONE);
        return true;
    }

    /**
     * Show the weather at the world's time, with rain or snow by what falls where the camera is.
     */
    void updateWeather() {
        final Vector3d camera = GraphicsManager.getScene().getCamera().getPosition();
        final String biome =
                session.getWorld()
                        .biome(
                                (long) Math.floor(camera.x),
                                (long) Math.floor(camera.y),
                                (long) Math.floor(camera.z));
        final Weather.Falling here =
                biome == null ? Weather.Falling.RAIN : session.getClimates().in(biome);
        weatherLook.update(session.getWeather().at(session.getClock().now()), here);
    }

    /**
     * Ripple and splash the water where one frame took the player.
     *
     * @param before The movement before the frame.
     * @param after The movement after it.
     */
    void splash(@NonNull Movement before, @NonNull Movement after) {
        final List<PlayerSplashes.Splash> made = splashes.step(before, after, waterAt);
        if (made.isEmpty()) {
            return;
        }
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
     * Whether a block is water.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return True if it is known to be.
     */
    private boolean isWater(long x, long y, long z) {
        final String block = session.getWorld().blockName(x, y, z);
        return block != null && renderer.isFluid(block);
    }

    /**
     * Log the client's chunks, the time and the player now and then, when the count changes or the
     * player moved.
     */
    void report() {
        final long nowMillis = System.currentTimeMillis();
        final int chunks = session.getWorld().size();
        final Prediction prediction = session.getPrediction();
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
                renderer.sectionCount(),
                String.format("%.2f", WorldTime.hour(session.getClock().now())),
                String.format("%.2f", (double) movement.x() / Fixed.ONE),
                String.format("%.2f", (double) movement.y() / Fixed.ONE),
                String.format("%.2f", (double) movement.z() / Fixed.ONE),
                prediction.getFrame(),
                prediction.getMispredicts(),
                prediction.getServerBuffered(),
                prediction.getServerMisses(),
                String.format("%.1f", session.getFrameClock().roundTripMillis()),
                prediction.getFrame() - prediction.getAcknowledged(),
                session.getFrameClock().getTarget(),
                String.format("%.1f", session.getFrameClock().rate() * 100),
                session.getFrameClock().getResyncs());
        if (session.getConnection() instanceof UdpConnection udp) {
            log.trace(
                    "UDP traffic: {} B/s up, {} B/s down",
                    Math.round(udp.sendRate()),
                    Math.round(udp.receiveRate()));
        }
    }

    @Override
    public void close() {
        if (characters != null) {
            characters.close();
        }
        session.getOthers().clear();
        session.close();
        itemRenderer.close();
        creatureRenderer.close();
        renderer.close();
        weatherLook.close();
        water.close();
        blockEffects.close();
    }
}
