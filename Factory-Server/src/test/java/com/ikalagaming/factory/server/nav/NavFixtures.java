package com.ikalagaming.factory.server.nav;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Test worlds drawn as text, and the test blocks they use; nothing from the game's content.
 *
 * <p>A world file has a line {@code y N} before each layer, then one row of characters per z from
 * 0, one character per x from 0. {@code #} lines before the first layer are comments. Cells not
 * drawn are air.
 */
final class NavFixtures {

    /** Stone, full. */
    static final Block STONE = new Block("t:stone", null);

    /** A slab on the bottom half. */
    static final Block SLAB = new Block("t:slab", null);

    /** A slab on the top half. */
    static final Block UPPER_SLAB = new Block("t:upper_slab", null);

    /** A block from 7/16 up to the top: a ceiling 1/16 lower than an upper slab. */
    static final Block LOW_CEILING = new Block("t:low_ceiling", null);

    /** Water. */
    static final Block WATER = new Block("t:water", null);

    /** A cobweb. */
    static final Block COBWEB = new Block("t:cobweb", null);

    /** The test blocks' media: water is a fluid, cobwebs thick. */
    private static final Map<String, Medium> MEDIA =
            Map.of(WATER.getName(), Medium.FLUID, COBWEB.getName(), Medium.THICK);

    /** The name of stairs, which face some way. */
    static final String STAIRS = "t:stairs";

    /** Stairs as they face north: a slab and the north half of the top. */
    static final BlockShape STAIRS_SHAPE = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** The name of a ladder, which faces the wall it hangs on. */
    static final String LADDER = "t:ladder";

    /**
     * A ladder as it faces north: a board 2/16 m deep on the north face, which it is climbed by.
     */
    static final BlockShape LADDER_SHAPE = BlockShape.of(0, 0, 0, 16, 16, 2);

    /** The name of a door, which faces some way and is open or closed. */
    static final String DOOR = "t:door";

    /** A door's panel as it faces north: 3/16 m deep against the north face. */
    static final BlockShape DOOR_SHAPE = BlockShape.of(0, 0, 0, 16, 16, 3);

    /** Fire: no collision, harmful. */
    static final Block FIRE = new Block("t:fire", null);

    /** Magma: full, harmful to stand on. */
    static final Block MAGMA = new Block("t:magma", null);

    /** Glass: full, too slick for anything to cling to. */
    static final Block GLASS = new Block("t:glass", null);

    /** The states of a block that faces north, east, south or west. */
    private static final BlockDefinition.States FACING =
            new BlockDefinition.States(
                    new StateList(List.of(BlockShapes.KEY_FACING), List.of(BlockShapes.FACINGS)),
                    OrientKind.FACING,
                    PlaceKind.FACING_FACE);

    /** The states of a door: its facing, and whether it is open. */
    private static final BlockDefinition.States DOOR_STATES =
            new BlockDefinition.States(
                    new StateList(
                            List.of(BlockShapes.KEY_FACING, NavBlocks.KEY_OPEN),
                            List.of(BlockShapes.FACINGS, List.of("false", "true"))),
                    OrientKind.FACING,
                    PlaceKind.FACING_FACE);

    /** The test blocks' cells. */
    static final NavBlocks BLOCKS = blocks();

    /**
     * The test blocks' cells: shaped blocks turn by facing, as {@link BlockShapes#of(Map)} turns
     * them, and the ladder hangs on the face it faces and is climbed by it.
     *
     * @return The cells.
     */
    private static NavBlocks blocks() {
        final Map<String, BlockShape> shapes =
                Map.of(
                        STONE.getName(),
                        BlockShape.FULL,
                        SLAB.getName(),
                        BlockShape.of(0, 0, 0, 16, 8, 16),
                        UPPER_SLAB.getName(),
                        BlockShape.of(0, 8, 0, 16, 16, 16),
                        LOW_CEILING.getName(),
                        BlockShape.of(0, 7, 0, 16, 16, 16),
                        WATER.getName(),
                        BlockShape.EMPTY,
                        COBWEB.getName(),
                        BlockShape.EMPTY,
                        STAIRS,
                        STAIRS_SHAPE,
                        FIRE.getName(),
                        BlockShape.EMPTY,
                        MAGMA.getName(),
                        BlockShape.FULL);
        final Map<String, BlockDefinition> definitions = new HashMap<>();
        shapes.forEach(
                (name, shape) ->
                        definitions.put(
                                name,
                                definition(
                                        name,
                                        shape,
                                        shape.kind() == BlockShape.Kind.SHAPED
                                                ? FACING
                                                : BlockDefinition.States.NONE,
                                        0,
                                        MEDIA.getOrDefault(name, Medium.AIR))));
        final int north = 1 << Aim.NORTH;
        definitions.put(LADDER, definition(LADDER, LADDER_SHAPE, FACING, north));
        definitions.put(DOOR, definition(DOOR, DOOR_SHAPE, DOOR_STATES, 0));
        definitions.put(
                GLASS.getName(),
                definition(GLASS.getName(), BlockShape.FULL, BlockDefinition.States.NONE, 0));
        return NavBlocks.of(
                StateTable.of(definitions),
                MEDIA,
                Set.of(DOOR),
                Set.of(FIRE.getName(), MAGMA.getName()),
                Set.of(GLASS.getName()));
    }

    /** Every test block, for random worlds. */
    static final List<Block> ALL =
            List.of(
                    World.AIR,
                    STONE,
                    SLAB,
                    UPPER_SLAB,
                    LOW_CEILING,
                    WATER,
                    COBWEB,
                    stairs("north"),
                    stairs("east"),
                    stairs("south"),
                    stairs("west"),
                    ladder("north"),
                    ladder("east"),
                    ladder("south"),
                    ladder("west"),
                    door("north", false),
                    door("east", true),
                    FIRE,
                    MAGMA);

    /** Not made. */
    private NavFixtures() {}

    /**
     * Stairs facing a way.
     *
     * @param facing The facing.
     * @return The block.
     */
    static Block stairs(String facing) {
        final Node state = new Node();
        state.add(BlockShapes.KEY_FACING, facing);
        return new Block(STAIRS, state);
    }

    /**
     * A test block's definition.
     *
     * @param name The full name.
     * @param shape The shape, facing north.
     * @param states The states.
     * @param faces The faces it is climbed by and hangs on, facing north, a mask of {@code 1 <<
     *     face}.
     * @return The definition.
     */
    private static BlockDefinition definition(
            String name, BlockShape shape, BlockDefinition.States states, int faces) {
        return definition(name, shape, states, faces, Medium.AIR);
    }

    /**
     * A test block's definition, in a medium: movement swims in a fluid as navigation does.
     *
     * @param name The full name.
     * @param shape The shape, facing north.
     * @param states The states.
     * @param faces The faces it is climbed by and hangs on, facing north.
     * @param medium What fills its open part.
     * @return The definition.
     */
    private static BlockDefinition definition(
            String name,
            BlockShape shape,
            BlockDefinition.States states,
            int faces,
            Medium medium) {
        final int colon = name.indexOf(':');
        return new BlockDefinition(
                name.substring(0, colon),
                name.substring(colon + 1),
                null,
                List.of(),
                shape,
                medium,
                BreakRule.DEFAULT,
                states,
                null,
                faces,
                faces);
    }

    /**
     * A door.
     *
     * @param facing The facing.
     * @param open Whether it is open.
     * @return The block.
     */
    static Block door(String facing, boolean open) {
        final Node state = new Node();
        state.add(BlockShapes.KEY_FACING, facing);
        state.add(NavBlocks.KEY_OPEN, String.valueOf(open));
        return new Block(DOOR, state);
    }

    /**
     * A ladder hanging on the face of its cell it faces.
     *
     * @param facing The facing.
     * @return The block.
     */
    static Block ladder(String facing) {
        final Node state = new Node();
        state.add(BlockShapes.KEY_FACING, facing);
        return new Block(LADDER, state);
    }

    /**
     * The block a character draws.
     *
     * @param c The character.
     * @return The block.
     */
    private static Block block(char c) {
        return switch (c) {
            case '.' -> World.AIR;
            case '#' -> STONE;
            case '_' -> SLAB;
            case '^' -> UPPER_SLAB;
            case 'v' -> LOW_CEILING;
            case '~' -> WATER;
            case '*' -> COBWEB;
            case 'n' -> stairs("north");
            case 'e' -> stairs("east");
            case 's' -> stairs("south");
            case 'w' -> stairs("west");
            case 'N' -> ladder("north");
            case 'E' -> ladder("east");
            case 'S' -> ladder("south");
            case 'W' -> ladder("west");
            case 'D' -> door("north", false);
            case 'O' -> door("east", true);
            case 'f' -> FIRE;
            case 'm' -> MAGMA;
            case 'g' -> GLASS;
            default -> throw new IllegalArgumentException("No block is drawn as " + c);
        };
    }

    /**
     * A chunk of air.
     *
     * @return The chunk.
     */
    static Chunk air() {
        return new Chunk(World.AIR, "t:plain");
    }

    /**
     * A box of chunks of air.
     *
     * @param low The corner with the least chunk coordinates.
     * @param high The corner with the greatest, included.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> air(ChunkPos low, ChunkPos high) {
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        for (int cy = low.y(); cy <= high.y(); ++cy) {
            for (int cz = low.z(); cz <= high.z(); ++cz) {
                for (int cx = low.x(); cx <= high.x(); ++cx) {
                    chunks.put(new ChunkPos(cx, cy, cz), air());
                }
            }
        }
        return chunks;
    }

    /**
     * The chunk at the origin and its 26 neighbors, all air.
     *
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> airAroundOrigin() {
        return air(new ChunkPos(-1, -1, -1), new ChunkPos(1, 1, 1));
    }

    /**
     * Read a drawn world into the chunk at the origin and its 26 neighbors, all air but what is
     * drawn.
     *
     * @param name The file's name in the test resources' {@code nav} folder.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> world(String name) {
        final Map<ChunkPos, Chunk> chunks = airAroundOrigin();
        try (InputStream in = NavFixtures.class.getResourceAsStream("/nav/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + name);
            }
            final BufferedReader reader =
                    new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Integer y = null;
            int z = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("y ")) {
                    y = Integer.parseInt(line.substring(2).trim());
                    z = 0;
                    continue;
                }
                if (y == null || line.isBlank()) {
                    continue;
                }
                for (int x = 0; x < line.length(); ++x) {
                    set(chunks, x, y, z, block(line.charAt(x)));
                }
                ++z;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return chunks;
    }

    /**
     * Set a block in a set of chunks.
     *
     * @param chunks The chunks.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The block.
     */
    static void set(Map<ChunkPos, Chunk> chunks, int x, int y, int z, Block block) {
        chunks.get(ChunkPos.containing(x, y, z))
                .setBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE),
                        block);
    }

    /**
     * The block at a place in a set of chunks.
     *
     * @param chunks The chunks.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The block.
     */
    static Block block(Map<ChunkPos, Chunk> chunks, int x, int y, int z) {
        return chunks.get(ChunkPos.containing(x, y, z))
                .getBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * Fill a box of cells with a block.
     *
     * @param chunks The chunks.
     * @param x0 The lowest x.
     * @param x1 The highest x, included.
     * @param y0 The lowest y.
     * @param y1 The highest y, included.
     * @param z0 The lowest z.
     * @param z1 The highest z, included.
     * @param block The block.
     */
    @SuppressWarnings("java:S107") // A box and what goes in it
    static void fill(
            Map<ChunkPos, Chunk> chunks,
            int x0,
            int x1,
            int y0,
            int y1,
            int z0,
            int z1,
            Block block) {
        for (int y = y0; y <= y1; ++y) {
            for (int z = z0; z <= z1; ++z) {
                for (int x = x0; x <= x1; ++x) {
                    set(chunks, x, y, z, block);
                }
            }
        }
    }

    /**
     * Set some cells to a block and tell navigation, as one frame's edits.
     *
     * @param navigation The navigation over the chunks.
     * @param chunks The chunks.
     * @param block The block.
     * @param cells The cells, as x, y and z.
     */
    static void edit(
            Navigation navigation, Map<ChunkPos, Chunk> chunks, Block block, int[]... cells) {
        for (int[] cell : cells) {
            set(chunks, cell[0], cell[1], cell[2], block);
        }
        final Map<ChunkPos, Chunk> changed = new HashMap<>();
        for (int[] cell : cells) {
            changed.computeIfAbsent(
                    ChunkPos.containing(cell[0], cell[1], cell[2]), pos -> chunks.get(pos).copy());
        }
        navigation.blocksChanged(changed, List.of(cells));
    }

    /**
     * Build the origin chunk's summary.
     *
     * @param chunks The chunks.
     * @return The summary.
     */
    static NavChunk build(Map<ChunkPos, Chunk> chunks) {
        return NavBuilder.build(new ChunkPos(0, 0, 0), 1, chunks::get, BLOCKS);
    }

    /**
     * A view of the origin chunk's summary alone: every other chunk is solid to it.
     *
     * @param chunks The chunks.
     * @return The view.
     */
    static NavView view(Map<ChunkPos, Chunk> chunks) {
        final NavChunk origin = build(chunks);
        return new NavView(pos -> pos.equals(origin.pos()) ? origin : null);
    }

    /**
     * A world as movement sees it, changing as its chunks do.
     *
     * @param chunks The chunks.
     * @return The blocks.
     */
    static BlockView blocks(Map<ChunkPos, Chunk> chunks) {
        return new ChunkBlockView(chunks::get, BLOCKS.shapes());
    }

    /**
     * The moves out of a place.
     *
     * @param view The world.
     * @param profile Who moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The moves.
     */
    static List<Move> moves(NavView view, MovementProfile profile, int x, int y, int z) {
        final List<Move> moves = new ArrayList<>();
        new MoveGenerator(view, profile).moves(x, y, z, moves::add);
        return moves;
    }

    /**
     * The moves of a kind out of a place.
     *
     * @param view The world.
     * @param profile Who moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param kind The kind.
     * @return The moves.
     */
    static List<Move> moves(
            NavView view, MovementProfile profile, int x, int y, int z, Move.Kind kind) {
        return moves(view, profile, x, y, z).stream().filter(move -> move.kind() == kind).toList();
    }

    /**
     * Every cell in some chunks that passes a test.
     *
     * @param chunks The chunks.
     * @param test The test.
     * @return The packed cells.
     */
    static List<Long> cells(List<ChunkPos> chunks, CellTest test) {
        final List<Long> cells = new ArrayList<>();
        for (ChunkPos pos : chunks) {
            for (int i = 0; i < World.CHUNK_VOLUME; ++i) {
                final int x = (int) pos.blockX() + ChunkGroups.indexX(i);
                final int y = (int) pos.blockY() + ChunkGroups.indexY(i);
                final int z = (int) pos.blockZ() + ChunkGroups.indexZ(i);
                if (test.passes(x, y, z)) {
                    cells.add(NavView.pack(x, y, z));
                }
            }
        }
        return cells;
    }

    /** Something a cell can be. */
    @FunctionalInterface
    interface CellTest {
        /**
         * Whether a cell is it.
         *
         * @param x The cell's x.
         * @param y The cell's y.
         * @param z The cell's z.
         * @return True if it is.
         */
        boolean passes(int x, int y, int z);
    }

    /**
     * A body standing in the middle of a cell, the floor at its bottom.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return Its movement.
     */
    static Movement standing(int x, int y, int z) {
        return standingAt(x, y * BlockShape.CELL, z);
    }

    /**
     * A body standing in the middle of a column.
     *
     * @param x The column's x.
     * @param feet The floor it stands on, in grid steps.
     * @param z The column's z.
     * @return Its movement.
     */
    static Movement standingAt(int x, int feet, int z) {
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE * x + Fixed.ONE / 2,
                (long) feet * Fixed.ONE / BlockShape.CELL,
                Fixed.ONE * z + Fixed.ONE / 2,
                0,
                0,
                0,
                0,
                0,
                true);
    }

    /**
     * Send a body to a goal and move it until it arrives, gives up or runs out of frames.
     *
     * @param goTo Steers it.
     * @param start Where it starts.
     * @param frames The most frames it may take.
     * @param mover Moves it a frame by its input.
     * @return Where it ended.
     */
    static Movement follow(
            GoTo goTo,
            Movement start,
            int frames,
            BiFunction<Movement, PlayerInput, Movement> mover) {
        Movement movement = start;
        for (int frame = 0; frame < frames; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = mover.apply(movement, input);
        }
        return movement;
    }
}
