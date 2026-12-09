package com.ikalagaming.graphics.benchmark;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The {@code .leakTest=true} or {@code .leakTest=x,z} option's scene, to check light through walls
 * a block thick near lights without shadow maps: the hut nearest the origin, or the column, closed
 * with a plank roof, a torch outside its east wall as a sconce holds one, a torch standing on its
 * roof, and the camera inside by the west wall looking east, so any light inside is light that came
 * through a wall or the roof.
 */
@Slf4j
final class GateLeakTest {

    /** The option. */
    static final String OPTION = "leakTest";

    /** How far out from the hut's east wall the wall torch's flame is, in meters: a sconce. */
    private static final double WALL_GAP = 0.3;

    /** How high above the hut's floor the wall torch's flame is, in meters. */
    private static final double WALL_HEIGHT = 1.5;

    /** How high above the roof the roof torch's flame is, in meters: a torch standing on it. */
    private static final double ROOF_HEIGHT = 0.3;

    /** How far in from the hut's west wall the camera stands, in meters. */
    private static final double CAMERA_IN = 0.3;

    /** How high above the hut's floor the camera is, in meters. */
    private static final double CAMERA_HEIGHT = 1.6;

    /** Which way the camera looks, in radians of yaw: east, toward the wall torch. */
    static final double HEADING = Math.PI / 2;

    /** How far down the camera looks, in radians: level, so it sees the floor and the roof. */
    static final float PITCH = 0;

    /**
     * Whether the option is set.
     *
     * @param options The run's options.
     * @return True if it asks for the scene.
     */
    static boolean isOn(@NonNull GateOptions options) {
        final String value = options.get(OPTION);
        return value != null && !"false".equalsIgnoreCase(value);
    }

    /**
     * The hut the scene uses.
     *
     * @param options The run's options.
     * @param world The world.
     * @return The hut's middle x, the y of its floor and its middle z, or null if the option isn't
     *     set, doesn't read, or no hut is near.
     */
    @Nullable static int[] hut(@NonNull GateOptions options, @NonNull SyntheticTerrain world) {
        if (!isOn(options)) {
            return null;
        }
        final String value = options.get(OPTION);
        int x = 0;
        int z = 0;
        if (!Boolean.parseBoolean(value)) {
            final String[] parts = value.split(",");
            if (parts.length != 2) {
                log.warn("The benchmark's {} must be true or x,z, not {}", OPTION, value);
                return null;
            }
            x = Integer.parseInt(parts[0].trim());
            z = Integer.parseInt(parts[1].trim());
        }
        return world.hutNear(x, z, GateWorld.HUT_SEARCH_CELLS);
    }

    /**
     * Close the hut with a plank roof a block thick on its walls, if the option is set. Before any
     * blocks are read.
     *
     * @param options The run's options.
     * @param world The world.
     */
    static void addRoof(@NonNull GateOptions options, @NonNull SyntheticTerrain world) {
        final int[] hut = hut(options, world);
        if (hut == null) {
            if (isOn(options)) {
                log.warn("Gate benchmark found no hut for the leak test");
            }
            return;
        }
        world.addRoof(
                hut[0], hut[1] + SyntheticTerrain.HUT_HEIGHT, hut[2], SyntheticTerrain.HUT_RADIUS);
        log.info("Gate benchmark leak test hut at ({}, {}, {})", hut[0], hut[1], hut[2]);
    }

    /**
     * Where the wall torch's flame is: outside the east wall, by its middle.
     *
     * @param hut The hut.
     * @return The place.
     */
    static Vector3d wallTorch(int @NonNull [] hut) {
        return new Vector3d(
                hut[0] + SyntheticTerrain.HUT_RADIUS + 1 + WALL_GAP,
                hut[1] + WALL_HEIGHT,
                hut[2] + 0.5);
    }

    /**
     * Where the roof torch's flame is: over the hut's middle block.
     *
     * @param hut The hut.
     * @return The place.
     */
    static Vector3d roofTorch(int @NonNull [] hut) {
        return new Vector3d(
                hut[0] + 0.5, hut[1] + SyntheticTerrain.HUT_HEIGHT + 1 + ROOF_HEIGHT, hut[2] + 0.5);
    }

    /**
     * Where the camera stands: inside, by the west wall, across from the wall torch.
     *
     * @param hut The hut.
     * @return The place.
     */
    static Vector3d camera(int @NonNull [] hut) {
        return new Vector3d(
                hut[0] - SyntheticTerrain.HUT_RADIUS + 1 + CAMERA_IN,
                hut[1] + CAMERA_HEIGHT,
                hut[2] + 0.5);
    }

    /** Static helpers only. */
    private GateLeakTest() {}
}
