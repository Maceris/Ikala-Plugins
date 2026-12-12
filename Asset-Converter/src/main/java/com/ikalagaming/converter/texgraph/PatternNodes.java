package com.ikalagaming.converter.texgraph;

import static com.ikalagaming.converter.texgraph.CoreNodes.param;
import static com.ikalagaming.converter.texgraph.CoreNodes.pin;
import static com.ikalagaming.converter.texgraph.CoreNodes.type;
import static com.ikalagaming.converter.texgraph.TexturePins.HEIGHT;
import static com.ikalagaming.converter.texgraph.TexturePins.MASK;
import static com.ikalagaming.converter.texgraph.TexturePins.SCALAR;

import com.ikalagaming.converter.noise.Noise.Kind;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;

/**
 * Pattern generators, sized in pixels, the unit pixel art is drawn in, and wrapping at the tile's
 * edges: bricks, planks, tiles, wood grain, rivets, panel seams, stripes, checker, gradients and
 * scratches. Laid out patterns give a mask (1 on the piece, 0 in the gaps), a random value per
 * piece from the node's seed, and a height that bevels toward the gaps.
 */
public final class PatternNodes {
    /** The category they are listed under. */
    static final String PATTERNS = "Patterns";

    /** The mask output. */
    static final String MASK_OUT = "mask";

    /** The per-piece random value output. */
    static final String ID = "id";

    /** The height output. */
    static final String HEIGHT_OUT = "height";

    /** The value output. */
    static final String VALUE = "value";

    /** Voronoi cells. */
    static final String VORONOI = "noise/voronoi";

    /** The distance to the nearest point. */
    static final String F1 = "f1";

    /** The distance to the second nearest point. */
    static final String F2 = "f2";

    /** F2 minus F1, small near a cell's edge. */
    static final String EDGE = "edge";

    /** Random piece lengths along a row: the shortest. */
    static final String MIN_LENGTH = "min_length";

    /** Random piece lengths along a row: the longest. */
    static final String MAX_LENGTH = "max_length";

    /** How often a row is a double row. */
    static final String DOUBLE = "double_rows";

    /** How far each piece's sides may move in, at random. */
    static final String JITTER = "jitter";

    /** A width parameter: of a brick, a plank, a seam or a stripe. */
    public static final String WIDTH = "width";

    /** A brick's height parameter. */
    public static final String HEIGHT_PARAM = "height";

    /** How far each row is shifted. */
    public static final String SHIFT = "shift";

    /** How wide the beveled edges are. */
    public static final String BEVEL = "bevel";

    /** A length parameter: of a plank or a scratch. */
    public static final String LENGTH = "length";

    /** The Bricks node type. */
    public static final String BRICKS_TYPE = "pattern/bricks";

    /** The Planks node type. */
    public static final String PLANKS_TYPE = "pattern/planks";

    /** The Panel Seams node type. */
    public static final String PANEL_SEAMS_TYPE = "pattern/panel_seams";

    /** The Rivets node type. */
    public static final String RIVETS_TYPE = "pattern/rivets";

    /** The Stripes node type. */
    public static final String STRIPES_TYPE = "pattern/stripes";

    /** The Wood Grain node type. */
    public static final String WOOD_GRAIN_TYPE = "pattern/wood_grain";

    /** The Scratches node type. */
    public static final String SCRATCHES_TYPE = "pattern/scratches";

    /** Not made. */
    private PatternNodes() {}

    /**
     * Add the pattern nodes to a library.
     *
     * @param library The library.
     * @return The library.
     */
    public static TextureLibrary register(@NonNull TextureLibrary library) {
        register(
                library,
                pieces(BRICKS_TYPE, "Bricks"),
                irregular(
                        param(WIDTH, "8"),
                        param(HEIGHT_PARAM, "4"),
                        param("gap", "1"),
                        param(SHIFT, "0.5"),
                        param(BEVEL, "1")),
                context ->
                        courses(
                                context,
                                context.number(WIDTH),
                                context.number(HEIGHT_PARAM),
                                context.number("gap"),
                                context.number(SHIFT),
                                false));
        register(
                library,
                pieces(PLANKS_TYPE, "Planks"),
                irregular(
                        param(WIDTH, "4"),
                        param(LENGTH, "16"),
                        param("gap", "1"),
                        param(SHIFT, "0.37"),
                        param(BEVEL, "1")),
                context ->
                        courses(
                                context,
                                context.number(LENGTH),
                                context.number(WIDTH),
                                context.number("gap"),
                                context.number(SHIFT),
                                true));
        register(
                library,
                pieces("pattern/tiles", "Tiles"),
                irregular(param("size", "8"), param("gap", "1"), param(BEVEL, "1")),
                context ->
                        courses(
                                context,
                                context.number("size"),
                                context.number("size"),
                                context.number("gap"),
                                0,
                                false));
        library.register(
                type(
                        VORONOI,
                        "Voronoi",
                        CoreNodes.NOISE,
                        List.of(),
                        List.of(
                                pin(F1, SCALAR),
                                pin(F2, SCALAR),
                                pin(EDGE, SCALAR),
                                pin(ID, SCALAR),
                                pin(MASK_OUT, MASK),
                                pin(HEIGHT_OUT, HEIGHT)),
                        List.of(
                                param("size", "4"),
                                param(JITTER, "1"),
                                param("gap", "0"),
                                param(BEVEL, "1"),
                                CoreNodes.seedParam())),
                PatternNodes::voronoi);
        library.register(
                type(
                        PANEL_SEAMS_TYPE,
                        "Panel Seams",
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK), pin(HEIGHT_OUT, HEIGHT)),
                        List.of(param("size", "16"), param(WIDTH, "1"), param("depth", "0.5"))),
                context -> {
                    final int size = Math.max(1, Math.round(context.number("size")));
                    final int width = Math.max(1, Math.round(context.number(WIDTH)));
                    final float depth = context.number("depth");
                    final Plane mask = context.plane(1);
                    final Plane height = context.plane(1);
                    for (int y = 0; y < context.getHeight(); ++y) {
                        for (int x = 0; x < context.getWidth(); ++x) {
                            final boolean seam =
                                    Math.floorMod(x, size) < width
                                            || Math.floorMod(y, size) < width;
                            mask.set(x, y, 0, seam ? 0 : 1);
                            height.set(x, y, 0, seam ? 1 - depth : 1);
                        }
                    }
                    context.output(MASK_OUT, mask);
                    context.output(HEIGHT_OUT, height);
                });
        library.register(
                type(
                        RIVETS_TYPE,
                        "Rivets",
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK), pin(HEIGHT_OUT, HEIGHT)),
                        List.of(param("spacing", "8"), param("radius", "1"), param("inset", "2"))),
                context -> {
                    final float spacing = Math.max(1, context.number("spacing"));
                    final float radius = Math.max(0.5f, context.number("radius"));
                    final float inset = context.number("inset");
                    final Plane mask = context.plane(1);
                    final Plane height = context.plane(1);
                    for (int y = 0; y < context.getHeight(); ++y) {
                        for (int x = 0; x < context.getWidth(); ++x) {
                            final float dx = wrapped(x + 0.5f - inset - 0.5f, spacing);
                            final float dy = wrapped(y + 0.5f - inset - 0.5f, spacing);
                            final float distance = (float) Math.sqrt(dx * dx + dy * dy);
                            final float dome =
                                    distance > radius
                                            ? 0
                                            : (float)
                                                    Math.sqrt(
                                                            1
                                                                    - distance
                                                                            * distance
                                                                            / (radius * radius));
                            mask.set(x, y, 0, distance <= radius ? 1 : 0);
                            height.set(x, y, 0, dome);
                        }
                    }
                    context.output(MASK_OUT, mask);
                    context.output(HEIGHT_OUT, height);
                });
        library.register(
                type(
                        STRIPES_TYPE,
                        "Stripes",
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK)),
                        List.of(
                                param("period", "4"),
                                param(WIDTH, "2"),
                                param("direction", "horizontal"))),
                context -> {
                    final int period = Math.max(1, Math.round(context.number("period")));
                    final int width = Math.round(context.number(WIDTH));
                    final String direction =
                            context.text("direction").trim().toLowerCase(Locale.ROOT);
                    final Plane mask = context.plane(1);
                    for (int y = 0; y < context.getHeight(); ++y) {
                        for (int x = 0; x < context.getWidth(); ++x) {
                            final int along =
                                    switch (direction) {
                                        case "horizontal" -> y;
                                        case "vertical" -> x;
                                        case "diagonal" -> x + y;
                                        default ->
                                                throw new TextureNode.NodeException(
                                                        "Stripes run horizontal, vertical or"
                                                                + " diagonal, not "
                                                                + direction);
                                    };
                            mask.set(x, y, 0, Math.floorMod(along, period) < width ? 1 : 0);
                        }
                    }
                    context.output(MASK_OUT, mask);
                });
        library.register(
                type(
                        "pattern/checker",
                        "Checker",
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK)),
                        List.of(param("size", "4"))),
                context -> {
                    final int size = Math.max(1, Math.round(context.number("size")));
                    final Plane mask = context.plane(1);
                    for (int y = 0; y < context.getHeight(); ++y) {
                        for (int x = 0; x < context.getWidth(); ++x) {
                            mask.set(x, y, 0, (x / size + y / size) % 2 == 0 ? 1 : 0);
                        }
                    }
                    context.output(MASK_OUT, mask);
                });
        library.register(
                type(
                        "pattern/gradient",
                        "Gradient",
                        PATTERNS,
                        List.of(),
                        List.of(pin(VALUE, SCALAR)),
                        List.of(param("kind", "down"))),
                context -> {
                    final String kind = context.text("kind").trim().toLowerCase(Locale.ROOT);
                    final int width = context.getWidth();
                    final int height = context.getHeight();
                    final Plane out = context.plane(1);
                    for (int y = 0; y < height; ++y) {
                        for (int x = 0; x < width; ++x) {
                            final float u = (x + 0.5f) / width;
                            final float v = (y + 0.5f) / height;
                            final float value =
                                    switch (kind) {
                                        case "down" -> v;
                                        case "across" -> u;
                                        case "radial" ->
                                                Math.min(
                                                        1,
                                                        (float) Math.hypot(u - 0.5f, v - 0.5f) * 2);
                                        case "ridge" -> 1 - Math.abs(v * 2 - 1);
                                        default ->
                                                throw new TextureNode.NodeException(
                                                        "A gradient runs down, across, radial or"
                                                                + " ridge, not "
                                                                + kind);
                                    };
                            out.set(x, y, 0, value);
                        }
                    }
                    context.output(VALUE, out);
                });
        library.register(
                type(
                        WOOD_GRAIN_TYPE,
                        "Wood Grain",
                        PATTERNS,
                        List.of(),
                        List.of(pin(VALUE, SCALAR)),
                        List.of(
                                param("lines", "4"),
                                param("wobble", "0.3"),
                                param("size", "8"),
                                CoreNodes.seedParam())),
                context -> {
                    final float lines = Math.max(1, Math.round(context.number("lines")));
                    final float wobble = context.number("wobble");
                    final Plane bend =
                            Noise.make(
                                    Kind.GRADIENT,
                                    context.getWidth(),
                                    context.getHeight(),
                                    context.number("size"),
                                    2,
                                    0.5f,
                                    context.getSeed());
                    final Plane out = context.plane(1);
                    for (int y = 0; y < context.getHeight(); ++y) {
                        for (int x = 0; x < context.getWidth(); ++x) {
                            final float across = (x + 0.5f) / context.getWidth() * lines;
                            final double phase = across + wobble * (bend.get(x, y, 0) - 0.5f) * 2;
                            out.set(x, y, 0, (float) (0.5 + 0.5 * Math.cos(2 * Math.PI * phase)));
                        }
                    }
                    context.output(VALUE, out);
                });
        library.register(
                type(
                        SCRATCHES_TYPE,
                        "Scratches",
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK)),
                        List.of(param("count", "6"), param(LENGTH, "6"), CoreNodes.seedParam())),
                context -> {
                    final int count = Math.clamp(context.integer("count"), 0, 4096);
                    final float length = Math.max(1, context.number(LENGTH));
                    final int width = context.getWidth();
                    final int height = context.getHeight();
                    final Plane mask = context.plane(1);
                    long bits = context.getSeed();
                    for (int i = 0; i < count; ++i) {
                        bits = Evaluator.mix(bits + i);
                        final float startX = CoreNodes.unit(bits) * width;
                        final float startY = CoreNodes.unit(Evaluator.mix(bits)) * height;
                        final double angle =
                                CoreNodes.unit(Evaluator.mix(bits ^ 0xA5A5L)) * Math.PI;
                        final int steps = Math.max(1, Math.round(length * 2));
                        for (int s = 0; s <= steps; ++s) {
                            final float t = length * s / steps;
                            final int px =
                                    Math.floorMod(
                                            (int) Math.floor(startX + Math.cos(angle) * t), width);
                            final int py =
                                    Math.floorMod(
                                            (int) Math.floor(startY + Math.sin(angle) * t), height);
                            mask.set(px, py, 0, 1);
                        }
                    }
                    context.output(MASK_OUT, mask);
                });
        return library;
    }

    /**
     * The type of a pattern of pieces: a mask, an id per piece and a height.
     *
     * @param id The type's ID.
     * @param title Its title.
     * @return The type, without parameters yet.
     */
    private static PieceType pieces(String id, String title) {
        return new PieceType(id, title);
    }

    /**
     * A pieces pattern's ID and title, given its parameters when registered.
     *
     * @param id The type's ID.
     * @param title Its title.
     */
    private record PieceType(String id, String title) {}

    /**
     * A pieces pattern's parameters and its seed, which shifts and shades its pieces.
     *
     * @param params The parameters.
     * @return Them and the seed.
     */
    private static List<NodeTypes.Param> withSeed(List<NodeTypes.Param> params) {
        final List<NodeTypes.Param> all = new java.util.ArrayList<>(params);
        all.add(CoreNodes.seedParam());
        return List.copyOf(all);
    }

    /**
     * Register a pieces pattern.
     *
     * @param library The library.
     * @param pieces Its ID and title.
     * @param params Its parameters.
     * @param node What it does.
     */
    private static void register(
            TextureLibrary library,
            PieceType pieces,
            List<NodeTypes.Param> params,
            TextureNode node) {
        library.register(
                type(
                        pieces.id(),
                        pieces.title(),
                        PATTERNS,
                        List.of(),
                        List.of(pin(MASK_OUT, MASK), pin(ID, SCALAR), pin(HEIGHT_OUT, HEIGHT)),
                        withSeed(params)),
                node);
    }

    /**
     * Rows of pieces, each row shifted along from the one above: bricks, tiles, or planks when
     * turned to run down.
     *
     * @param context The node's context.
     * @param pieceLength A piece's length along its row, in pixels.
     * @param across A row's thickness, in pixels.
     * @param gap The gap between pieces, in pixels.
     * @param shift How far each row moves along, as a part of a piece; planks shift by random.
     * @param down Whether rows run down the tile rather than across.
     */
    private static void courses(
            NodeContext context,
            float pieceLength,
            float across,
            float gap,
            float shift,
            boolean down) {
        if (isIrregular(context)) {
            irregularCourses(context, pieceLength, across, gap, shift, down);
            return;
        }
        final int width = context.getWidth();
        final int height = context.getHeight();
        final int length = Math.max(1, Math.round(pieceLength));
        final int thick = Math.max(1, Math.round(across));
        final int gapPixels = Math.max(0, Math.round(gap));
        final float bevel = Math.max(0, context.number(BEVEL));
        final int alongSize = down ? height : width;
        final int acrossSize = down ? width : height;
        final int rows = Math.max(1, Math.round((float) acrossSize / thick));
        final int perRow = Math.max(1, Math.round((float) alongSize / length));
        final Plane mask = context.plane(1);
        final Plane id = context.plane(1);
        final Plane bump = context.plane(1);
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                final int along = down ? y : x;
                final int side = down ? x : y;
                final int row = Math.min(rows - 1, side * rows / acrossSize);
                final int rowStart = row * acrossSize / rows;
                final int rowEnd = (row + 1) * acrossSize / rows;
                final float rowShift =
                        down
                                ? CoreNodes.unit(Evaluator.mix(context.getSeed() ^ row)) * shift
                                : row * shift;
                final int offset = Math.round(rowShift * alongSize / perRow);
                final int shifted = Math.floorMod(along + offset, alongSize);
                final int piece = Math.min(perRow - 1, shifted * perRow / alongSize);
                final int pieceStart = piece * alongSize / perRow;
                final int pieceEnd = (piece + 1) * alongSize / perRow;
                // Distance to the piece's edges, with the gap on its far sides
                final int toEnd =
                        Math.min(shifted - pieceStart, pieceEnd - gapPixels - 1 - shifted);
                final int toSide = Math.min(side - rowStart, rowEnd - gapPixels - 1 - side);
                final int edge = Math.min(toEnd, toSide);
                final boolean inGap = edge < 0;
                mask.set(x, y, 0, inGap ? 0 : 1);
                id.set(
                        x,
                        y,
                        0,
                        CoreNodes.unit(Evaluator.mix(context.getSeed() ^ (row * 7919L + piece))));
                bump.set(
                        x,
                        y,
                        0,
                        inGap ? 0 : bevel == 0 ? 1 : Math.min(1, (edge + 1) / (bevel + 1)));
            }
        }
        context.output(MASK_OUT, mask);
        context.output(ID, id);
        context.output(HEIGHT_OUT, bump);
    }

    /**
     * Voronoi cells: F1, F2 and their difference, normalized so a cell is 1 across; a random value
     * per cell; and stones with gaps between them, as a mask and a height beveled toward the gaps,
     * measured as the true distance to the cell's border.
     *
     * @param context The node's context.
     */
    private static void voronoi(NodeContext context) {
        final int width = context.getWidth();
        final int height = context.getHeight();
        final float feature = Math.max(1, context.number("size"));
        final int cellsX = Math.max(1, Math.round(width / feature));
        final int cellsY = Math.max(1, Math.round(height / feature));
        final float pixelsPerCell = (float) width / cellsX;
        final float jitter = context.number(JITTER);
        final float gap = Math.max(0, context.number("gap"));
        final float bevel = Math.max(0, context.number(BEVEL));
        final Plane f1 = context.plane(1);
        final Plane f2 = context.plane(1);
        final Plane edge = context.plane(1);
        final Plane id = context.plane(1);
        final Plane mask = context.plane(1);
        final Plane bump = context.plane(1);
        final float[] cell = new float[4];
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                com.ikalagaming.converter.noise.Noise.voronoi(
                        (x + 0.5f) / width * cellsX,
                        (y + 0.5f) / height * cellsY,
                        cellsX,
                        cellsY,
                        context.getSeed(),
                        jitter,
                        cell);
                final float first = cell[com.ikalagaming.converter.noise.Noise.F1];
                final float second = cell[com.ikalagaming.converter.noise.Noise.F2];
                f1.set(x, y, 0, Math.min(1, first));
                f2.set(x, y, 0, Math.min(1, second));
                edge.set(x, y, 0, Math.min(1, second - first));
                id.set(x, y, 0, cell[com.ikalagaming.converter.noise.Noise.CELL_ID]);
                // Pixels from this pixel's middle to the stone's edge, the gap split between cells
                final float inside =
                        cell[com.ikalagaming.converter.noise.Noise.BORDER] * pixelsPerCell
                                - gap / 2;
                final boolean inGap = gap > 0 && inside < 0;
                mask.set(x, y, 0, inGap ? 0 : 1);
                bump.set(
                        x,
                        y,
                        0,
                        inGap
                                ? 0
                                : bevel == 0
                                        ? 1
                                        : Math.min(
                                                1, (Math.max(0, inside) + 0.5f) / (bevel + 0.5f)));
            }
        }
        context.output(F1, f1);
        context.output(F2, f2);
        context.output(EDGE, edge);
        context.output(ID, id);
        context.output(MASK_OUT, mask);
        context.output(HEIGHT_OUT, bump);
    }

    /**
     * A pieces pattern's parameters with the ones that break up its rows: random piece lengths,
     * double rows and jitter, all off unless set.
     *
     * @param params Its own parameters.
     * @return Them and the irregular ones.
     */
    private static List<NodeTypes.Param> irregular(NodeTypes.Param... params) {
        final List<NodeTypes.Param> all = new java.util.ArrayList<>(List.of(params));
        all.add(param(MIN_LENGTH, "0"));
        all.add(param(MAX_LENGTH, "0"));
        all.add(param(DOUBLE, "0"));
        all.add(param(JITTER, "0"));
        return all;
    }

    /**
     * Whether a pieces pattern breaks up its rows.
     *
     * @param context The node's context.
     * @return True if random lengths, double rows or jitter are set.
     */
    private static boolean isIrregular(NodeContext context) {
        return context.number(MAX_LENGTH) > 0
                || context.number(DOUBLE) > 0
                || context.number(JITTER) > 0;
    }

    /**
     * Rows of pieces broken up: each row's pieces of random lengths between a shortest and a
     * longest, some rows twice as thick, and each piece's far end and far side moved in at random
     * by up to the jitter, widening the gap there. Rows still wrap at the tile's edges.
     *
     * @param context The node's context.
     * @param pieceLength A piece's length along its row, in pixels, unless lengths are random.
     * @param across A row's thickness, in pixels.
     * @param gap The gap between pieces, in pixels.
     * @param shift How far each row moves along, as a part of a piece; planks shift by random.
     * @param down Whether rows run down the tile rather than across.
     */
    private static void irregularCourses(
            NodeContext context,
            float pieceLength,
            float across,
            float gap,
            float shift,
            boolean down) {
        final int width = context.getWidth();
        final int height = context.getHeight();
        final long seed = context.getSeed();
        final int length = Math.max(1, Math.round(pieceLength));
        final int thick = Math.max(1, Math.round(across));
        final int gapPixels = Math.max(0, Math.round(gap));
        final float bevel = Math.max(0, context.number(BEVEL));
        final int alongSize = down ? height : width;
        final int acrossSize = down ? width : height;
        final int rows = Math.max(1, Math.round((float) acrossSize / thick));
        final int perRow = Math.max(1, Math.round((float) alongSize / length));
        final int maxLength = Math.round(context.number(MAX_LENGTH));
        final int minLength =
                Math.clamp(Math.round(context.number(MIN_LENGTH)), 1, Math.max(1, maxLength));
        final float doubles = Math.clamp(context.number(DOUBLE), 0, 1);
        final float jitter = Math.max(0, context.number(JITTER));
        // Rows, some joined with the next into a double row: each one's start, the last's end
        final List<Integer> rowStarts = new java.util.ArrayList<>();
        for (int row = 0; row < rows; ++row) {
            rowStarts.add(row * acrossSize / rows);
            if (row + 1 < rows
                    && CoreNodes.unit(Evaluator.mix(seed ^ (row * 104_729L + 0xD0B1EL)))
                            < doubles) {
                ++row;
            }
        }
        rowStarts.add(acrossSize);
        final int courses = rowStarts.size() - 1;
        // Each row's piece boundaries along it, from 0 to the tile's size, and its shift
        final int[][] bounds = new int[courses][];
        final int[] offsets = new int[courses];
        for (int row = 0; row < courses; ++row) {
            final List<Integer> ends = new java.util.ArrayList<>();
            ends.add(0);
            if (maxLength > 0) {
                long bits = Evaluator.mix(seed ^ (row * 15_485_863L + 0x1E46L));
                int at = 0;
                while (at < alongSize) {
                    bits = Evaluator.mix(bits);
                    final int next =
                            minLength
                                    + Math.min(
                                            maxLength - minLength,
                                            (int)
                                                    (CoreNodes.unit(bits)
                                                            * (maxLength - minLength + 1)));
                    at = Math.min(alongSize, at + next);
                    ends.add(at);
                }
                // A last piece shorter than the shortest joins the one before
                if (ends.size() > 2 && ends.getLast() - ends.get(ends.size() - 2) < minLength) {
                    ends.remove(ends.size() - 2);
                }
                offsets[row] =
                        Math.round(
                                CoreNodes.unit(Evaluator.mix(seed ^ (row * 7_919L + 0x0FF5L)))
                                        * alongSize);
            } else {
                for (int piece = 1; piece <= perRow; ++piece) {
                    ends.add(piece * alongSize / perRow);
                }
                final float rowShift =
                        down ? CoreNodes.unit(Evaluator.mix(seed ^ row)) * shift : row * shift;
                offsets[row] = Math.round(rowShift * alongSize / perRow);
            }
            bounds[row] = ends.stream().mapToInt(Integer::intValue).toArray();
        }
        final Plane mask = context.plane(1);
        final Plane id = context.plane(1);
        final Plane bump = context.plane(1);
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                final int along = down ? y : x;
                final int side = down ? x : y;
                int row = 0;
                while (row + 1 < courses && rowStarts.get(row + 1) <= side) {
                    ++row;
                }
                final int rowStart = rowStarts.get(row);
                final int rowEnd = rowStarts.get(row + 1);
                final int shifted = Math.floorMod(along + offsets[row], alongSize);
                final int[] ends = bounds[row];
                int piece = 0;
                while (piece + 2 < ends.length && ends[piece + 1] <= shifted) {
                    ++piece;
                }
                final long pieceBits = Evaluator.mix(seed ^ (row * 7919L + piece));
                // The far end and far side move in by their own random whole pixels, up to the
                // jitter; a fraction makes the last pixel less likely
                final int[] inset = new int[2];
                long jitterBits = Evaluator.mix(pieceBits ^ 0x7177E4L);
                for (int i = 0; i < 2; ++i) {
                    jitterBits = Evaluator.mix(jitterBits);
                    inset[i] =
                            Math.min(
                                    (int) Math.ceil(jitter),
                                    (int) (CoreNodes.unit(jitterBits) * (jitter + 1)));
                }
                final int toEnd =
                        Math.min(
                                shifted - ends[piece],
                                ends[piece + 1] - gapPixels - 1 - shifted - inset[0]);
                final int toSide =
                        Math.min(side - rowStart, rowEnd - gapPixels - 1 - side - inset[1]);
                final int edge = Math.min(toEnd, toSide);
                final boolean inGap = edge < 0;
                mask.set(x, y, 0, inGap ? 0 : 1);
                id.set(x, y, 0, CoreNodes.unit(pieceBits));
                bump.set(
                        x,
                        y,
                        0,
                        inGap ? 0 : bevel == 0 ? 1 : Math.min(1, (edge + 1) / (bevel + 1)));
            }
        }
        context.output(MASK_OUT, mask);
        context.output(ID, id);
        context.output(HEIGHT_OUT, bump);
    }

    /**
     * A distance folded into a repeating span, to the nearest repeat.
     *
     * @param value The distance.
     * @param span The span.
     * @return From -span/2 to span/2.
     */
    private static float wrapped(float value, float span) {
        final float folded = value - span * (float) Math.floor(value / span);
        return folded > span / 2 ? folded - span : folded;
    }
}
