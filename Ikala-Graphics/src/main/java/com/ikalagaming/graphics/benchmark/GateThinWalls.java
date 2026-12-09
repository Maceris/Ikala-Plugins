package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.lod.LodStore;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The {@code .thinWalls=true} option's scene, to check light through gaps smaller than a voxel from
 * lights without shadow maps, in the huts recipe with the huts near the origin cleared away. Each
 * set is a plank wall 5 blocks wide and 3 high with a torch on its near side, and the ground on its
 * far side shows what gets through:
 *
 * <ul>
 *   <li>Door sets: a doorway 2 high in the middle, a thin panel in it as a door stands, closed
 *       against its near or far side or open against a side of the doorway, and the torch beside
 *       the doorway. A row of walls along x, torches south, and a row along z, torches west.
 *   <li>Stair sets: walls of stairs under a plank cap, the torch before their middle: stairs turned
 *       so the open top of each runs through the wall, a tunnel a quarter of each block's face; the
 *       same upside down, the tunnel at the bottom; and stairs climbing toward the torch, which
 *       leave no way through. A plank screen stands behind each to catch what comes through.
 * </ul>
 *
 * <p>{@code .doorToggle=<seconds>} opens the closed doors and closes the open ones that often, and
 * bakes their sections again, to see the light follow. Builder and render threads, as noted.
 */
@Slf4j
final class GateThinWalls {

    /** The option. */
    static final String OPTION = "thinWalls";

    /** The option that opens and closes the doors, every so many seconds. */
    static final String TOGGLE = "doorToggle";

    /** How far each set's wall reaches from its middle, in blocks. */
    private static final int HALF_WIDTH = 2;

    /** How tall the walls are, in blocks, from the ground's top. */
    private static final int HEIGHT = 3;

    /** How tall the doorways are, in blocks. */
    private static final int DOOR_HEIGHT = 2;

    /** The block y of the ground's top, which the walls stand on. Matches the huts recipe. */
    private static final int FLOOR = 1;

    /** How far apart the sets in a row are, in blocks. */
    private static final int SPACING = 12;

    /** Where the first set of each row is along its row, in blocks. */
    private static final int FIRST = -24;

    /** The block z of the row of door walls along x. */
    private static final int ROW_ALONG_X = -10;

    /** The middle z of the row of door walls along z. */
    private static final int ROW_ALONG_Z = 4;

    /** The block z of the row of stair walls, along x. */
    private static final int ROW_STAIRS = 16;

    /**
     * How far behind each stair wall a plank screen stands, in blocks, to catch the light that
     * comes through it nearly level.
     */
    private static final int SCREEN_BEHIND = 4;

    /** How far from the origin the huts are cleared along x, in blocks. */
    private static final int CLEAR_X = 33;

    /** How far from the origin the huts are cleared along z, in blocks. */
    private static final int CLEAR_Z = 27;

    /**
     * How far out from its wall a door set's torch is, in meters: far enough that its light reaches
     * through the doorway beside it to the ground beyond.
     */
    private static final double DOOR_TORCH_GAP = 1.0;

    /** How high above the ground a door set's torch is, in meters. */
    private static final double DOOR_TORCH_HEIGHT = 1.2;

    /** How far out from its wall a stair set's torch is, in meters. */
    private static final double STAIR_TORCH_GAP = 0.5;

    /**
     * How high above the ground each stair set's torch is, in meters: level with the middle of the
     * second row's tunnels, the top half of each block or, upside down, the bottom half, so light
     * runs straight through them; the middle of the wall for the stairs with none.
     */
    private static final double[] STAIR_TORCH_HEIGHTS = {1.75, 1.25, 1.5};

    /** Where the camera looks down from: over the sets' middle. */
    private static final Vector3d CAMERA = new Vector3d(-6, 34, 6);

    /** Which way the camera looks, in radians of yaw: toward -z, so the rows run across. */
    static final double HEADING = 0;

    /** How far down the camera looks, in radians: nearly straight down. */
    static final float PITCH = 1.45f;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /**
     * One door set.
     *
     * @param x The doorway's block x.
     * @param z The doorway's block z.
     * @param shut The panel's facing while it is shut, see {@link SyntheticTerrain#PANEL_FIRST}.
     * @param open Its facing while it is open.
     * @param startsOpen Whether it starts open.
     * @param alongX Whether its wall runs along x, the torch south of it, else along z, the torch
     *     west.
     */
    record DoorSet(int x, int z, int shut, int open, boolean startsOpen, boolean alongX) {}

    /**
     * The door sets: walls along x with the panel shut against the near (-z) or far (+z) side, or
     * open against a side of the doorway, then the same in walls along z, near being -x.
     */
    static final List<DoorSet> DOORS =
            List.of(
                    new DoorSet(FIRST, ROW_ALONG_X, 0, 3, false, true),
                    new DoorSet(FIRST + SPACING, ROW_ALONG_X, 2, 1, false, true),
                    new DoorSet(FIRST + 2 * SPACING, ROW_ALONG_X, 0, 3, true, true),
                    new DoorSet(FIRST + 3 * SPACING, ROW_ALONG_X, 2, 1, true, true),
                    new DoorSet(FIRST, ROW_ALONG_Z, 3, 2, false, false),
                    new DoorSet(FIRST + SPACING, ROW_ALONG_Z, 1, 0, false, false),
                    new DoorSet(FIRST + 2 * SPACING, ROW_ALONG_Z, 3, 2, true, false),
                    new DoorSet(FIRST + 3 * SPACING, ROW_ALONG_Z, 1, 0, true, false));

    /**
     * The stair sets' stairs, each a wall along x: turned so each one's open top runs through the
     * wall, the same upside down, and climbing toward the torch.
     */
    static final List<Byte> STAIRS =
            List.of(
                    SyntheticTerrain.stairs(SyntheticTerrain.STAIRS_STRAIGHT, false, 1),
                    SyntheticTerrain.stairs(SyntheticTerrain.STAIRS_STRAIGHT, true, 1),
                    SyntheticTerrain.stairs(SyntheticTerrain.STAIRS_STRAIGHT, false, 2));

    /** The world, once laid out. */
    private final SyntheticTerrain world;

    /** Whether the doors are each the other way from how they started. */
    private boolean toggled;

    /** When the doors last changed, from {@link System#nanoTime()}, or 0 before the first step. */
    private long lastToggle;

    /**
     * Whether the option is set.
     *
     * @param options The run's options.
     * @return True if it asks for the scene.
     */
    static boolean isOn(@NonNull GateOptions options) {
        return options.flag(OPTION);
    }

    /**
     * Clear the huts near the origin and lay the sets, if the option is set. Before any blocks are
     * read.
     *
     * @param options The run's options.
     * @param world The world, the huts recipe.
     * @return The scene, to open and close its doors, or null if the option isn't set.
     */
    static GateThinWalls lay(@NonNull GateOptions options, @NonNull SyntheticTerrain world) {
        if (!isOn(options)) {
            return null;
        }
        for (int z = -CLEAR_Z; z <= CLEAR_Z; ++z) {
            for (int x = -CLEAR_X; x <= CLEAR_X; ++x) {
                for (int y = FLOOR; y < FLOOR + HEIGHT + 1; ++y) {
                    if (world.block(x, y, z) != SyntheticTerrain.AIR) {
                        world.setBlock(x, y, z, SyntheticTerrain.AIR);
                    }
                }
            }
        }
        final GateThinWalls scene = new GateThinWalls(world);
        for (DoorSet door : DOORS) {
            for (int along = -HALF_WIDTH; along <= HALF_WIDTH; ++along) {
                for (int y = FLOOR; y < FLOOR + HEIGHT; ++y) {
                    final int x = door.alongX() ? door.x() + along : door.x();
                    final int z = door.alongX() ? door.z() : door.z() + along;
                    world.setBlock(x, y, z, SyntheticTerrain.PLANKS);
                }
            }
            scene.setDoor(door, door.startsOpen());
        }
        for (int i = 0; i < STAIRS.size(); ++i) {
            final int middle = FIRST + i * SPACING;
            for (int along = -HALF_WIDTH; along <= HALF_WIDTH; ++along) {
                for (int y = FLOOR; y < FLOOR + HEIGHT; ++y) {
                    world.setBlock(middle + along, y, ROW_STAIRS, STAIRS.get(i));
                }
                world.setBlock(middle + along, FLOOR + HEIGHT, ROW_STAIRS, SyntheticTerrain.PLANKS);
            }
            for (int along = -HALF_WIDTH - 1; along <= HALF_WIDTH + 1; ++along) {
                for (int y = FLOOR; y <= FLOOR + HEIGHT; ++y) {
                    world.setBlock(
                            middle + along, y, ROW_STAIRS + SCREEN_BEHIND, SyntheticTerrain.PLANKS);
                }
            }
        }
        log.info(
                "Gate benchmark thin walls: {} door sets, {} stair sets",
                DOORS.size(),
                STAIRS.size());
        return scene;
    }

    /**
     * Where the torches go: beside each doorway on its near side, and before the middle of each
     * stair wall.
     *
     * @return The torches' flames.
     */
    static List<Vector3d> torches() {
        final List<Vector3d> out = new ArrayList<>();
        final double height = FLOOR + DOOR_TORCH_HEIGHT;
        for (DoorSet door : DOORS) {
            if (door.alongX()) {
                out.add(new Vector3d(door.x() + 1.5, height, door.z() - DOOR_TORCH_GAP));
            } else {
                out.add(new Vector3d(door.x() - DOOR_TORCH_GAP, height, door.z() + 1.5));
            }
        }
        for (int i = 0; i < STAIRS.size(); ++i) {
            out.add(
                    new Vector3d(
                            FIRST + i * SPACING + 0.5,
                            FLOOR + STAIR_TORCH_HEIGHTS[i],
                            ROW_STAIRS - STAIR_TORCH_GAP));
        }
        return out;
    }

    /**
     * Where the camera looks down from.
     *
     * @return The place.
     */
    static Vector3d camera() {
        return new Vector3d(CAMERA);
    }

    /**
     * The scene in a world.
     *
     * @param world The world.
     */
    private GateThinWalls(@NonNull SyntheticTerrain world) {
        this.world = world;
    }

    /**
     * Put a door set's panel in its doorway, shut or open.
     *
     * @param door The set.
     * @param open Whether it is open.
     */
    private void setDoor(@NonNull DoorSet door, boolean open) {
        final byte panel =
                (byte) (SyntheticTerrain.PANEL_FIRST + (open ? door.open() : door.shut()));
        for (int y = FLOOR; y < FLOOR + DOOR_HEIGHT; ++y) {
            world.setBlock(door.x(), y, door.z(), panel);
        }
    }

    /**
     * Open the shut doors and shut the open ones once the option's seconds have passed since they
     * last changed, and bake their sections again. Render thread.
     *
     * @param options The run's options.
     * @param gate The world's sections, to bake again.
     */
    void step(@NonNull GateOptions options, @NonNull GateWorld gate) {
        final String every = options.get(TOGGLE);
        if (every == null) {
            return;
        }
        final long now = System.nanoTime();
        if (lastToggle == 0) {
            lastToggle = now;
            return;
        }
        if ((now - lastToggle) / NANOS_PER_SECOND < Double.parseDouble(every.trim())) {
            return;
        }
        lastToggle = now;
        toggled = !toggled;
        final Set<LodStore.SectionPos> touched = new LinkedHashSet<>();
        final int size = SyntheticTerrain.SECTION;
        for (DoorSet door : DOORS) {
            setDoor(door, door.startsOpen() != toggled);
            for (int y = FLOOR; y < FLOOR + DOOR_HEIGHT; ++y) {
                // Its section, and any neighbor whose faces it masks
                for (int d = -1; d <= 1; ++d) {
                    touched.add(section(door.x() + d, y, door.z(), size));
                    touched.add(section(door.x(), y + d, door.z(), size));
                    touched.add(section(door.x(), y, door.z() + d, size));
                }
            }
        }
        for (LodStore.SectionPos position : touched) {
            gate.rebake(world, position);
        }
        log.info("Gate benchmark thin walls: doors {}", toggled ? "toggled" : "as they started");
    }

    /**
     * The section holding a block.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param size The section size, in blocks.
     * @return The section.
     */
    private static LodStore.SectionPos section(int x, int y, int z, int size) {
        return new LodStore.SectionPos(
                Math.floorDiv(x, size), Math.floorDiv(y, size), Math.floorDiv(z, size));
    }
}
