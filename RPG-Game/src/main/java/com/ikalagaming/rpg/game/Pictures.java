package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.launcher.events.Shutdown;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.client.view.GameView;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Saves pictures of maps from a few sides, then stops the game. */
@Slf4j
@RequiredArgsConstructor
final class Pictures {

    /** How many frames it takes until what is kept between frames has settled. */
    private static final int SETTLE_FRAMES = 60;

    /** How many frames to wait before the first picture. */
    private static final int LOAD_FRAMES = 240;

    /** How far away a whole map is seen from, for each meter across. */
    private static final double WHOLE = 1.55;

    /** How far away a place is looked at closely from, in meters. */
    private static final double CLOSE = 6;

    /** How far down that looks, in degrees. */
    private static final double CLOSE_PITCH = 32;

    /** Which ways it looks. */
    private static final int[] CLOSE_YAWS = {20, 200};

    private final GraphicsContext graphics;
    private final GameView view;
    private final LoadedPacks packs;
    private final Path folder;

    /** A place to look at closely, in meters, or null. */
    private final Vector3d place;

    /**
     * Start taking them.
     *
     * @param maps The maps to show one after another, or none for whatever is shown already.
     */
    void take(@NonNull List<String> maps) {
        final Thread thread = new Thread(() -> run(maps), "rpg-pictures");
        thread.setDaemon(true);
        thread.start();
    }

    private void run(@NonNull List<String> maps) {
        try {
            wait(LOAD_FRAMES);
            if (maps.isEmpty()) {
                save("start");
            }
            for (String map : maps) {
                WholeMap.tell(packs, map, view::hear);
                wait(SETTLE_FRAMES);
                final String name = map.replace(':', '_');
                if (place != null) {
                    for (int yaw : CLOSE_YAWS) {
                        view.look(camera -> camera.set(place, yaw, CLOSE_PITCH, CLOSE));
                        save(name + "_close_" + yaw);
                    }
                    continue;
                }
                save(name + "_near");
                whole(packs.maps().get(map), 0);
                save(name + "_front");
                whole(packs.maps().get(map), 145);
                save(name + "_back");
            }
        } catch (RuntimeException e) {
            log.error("Can't take pictures", e);
        } finally {
            new Shutdown().fire();
        }
    }

    /** Look at all of a map. */
    private void whole(@NonNull GameMap map, double yaw) {
        final List<Point> corners =
                Stream.concat(
                                map.areas().values().stream()
                                        .flatMap(shape -> shape.corners().stream()),
                                map.ground().keySet().stream().map(Pictures::corner))
                        .toList();
        final Vector3d low = new Vector3d(Double.POSITIVE_INFINITY);
        final Vector3d high = new Vector3d(Double.NEGATIVE_INFINITY);
        for (Point corner : corners) {
            final Vector3d at = new Vector3d(corner.x(), 0, corner.y()).div(1000);
            low.min(at);
            high.max(at);
        }
        final Vector3d middle = new Vector3d(low).add(high).mul(0.5);
        final double distance =
                Math.clamp(low.distance(high) * WHOLE, MapCamera.NEAREST, MapCamera.FURTHEST);
        view.look(camera -> camera.set(middle, yaw, MapCamera.MOST_PITCH - 5, distance));
    }

    private static Point corner(@NonNull Cell cell) {
        return new Point(cell.x() * 1000, cell.y() * 1000);
    }

    private void wait(int frames) {
        graphics.ui().automate(steps -> steps.frames(frames)).join();
    }

    private void save(@NonNull String name) {
        wait(SETTLE_FRAMES);
        GraphicsManager.getRenderInstance().saveWindow(folder.resolve(name + ".png")).join();
    }
}
