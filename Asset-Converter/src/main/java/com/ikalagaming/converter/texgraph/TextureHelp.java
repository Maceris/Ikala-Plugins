package com.ikalagaming.converter.texgraph;

import lombok.NonNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * What each texture node type and each of its settings does, in a sentence or two, for the editor's
 * tooltips and properties panel. Sizes are in pixels of the tile, and every node wraps at the
 * tile's edges.
 */
public final class TextureHelp {
    /** What each node type does, by type ID. */
    private static final Map<String, String> NODES = new HashMap<>();

    /** What each setting does, by its name, where it means the same on every node. */
    private static final Map<String, String> PARAMS = new HashMap<>();

    /** What a setting does on one node type, by {@code type/setting}, where it differs. */
    private static final Map<String, String> OVERRIDES = new HashMap<>();

    /** The start of a subgraph Input node's type ID, followed by its pin type. */
    private static final String SUBGRAPH_INPUT = "subgraph/input/";

    /** The start of a subgraph Output node's type ID, followed by its pin type. */
    private static final String SUBGRAPH_OUTPUT = "subgraph/output/";

    /** The White noise node type, whose settings differ from the other noises'. */
    public static final String WHITE_NOISE = "noise/white";

    /** The noise node types, which share their settings. */
    private static final String[] NOISES = {
        "noise/value", "noise/gradient", "noise/cells", "noise/simplex", "noise/ridged", WHITE_NOISE
    };

    /** The Output node types, which share their settings. */
    private static final String[] OUTPUTS = {
        OutputNodes.ALL, OutputNodes.COLUMN, OutputNodes.BOTTOM_TOP
    };

    static {
        graph();
        inputs();
        math();
        channels();
        noise();
        surface();
        outputs();
        parameters();
        patterns();
        operations();
        coordinates();
        color();
        settings();
    }

    /** Not made. */
    private TextureHelp() {}

    /** The editor's own nodes: reroute, send and receive. */
    private static void graph() {
        describe("graph/reroute", "A bend in a link, passing on what comes in, to tidy the graph.");
        describe(
                "graph/send",
                "Sends what comes in under a name, to Receive nodes elsewhere in the graph, so a"
                        + " long link needn't cross it.");
        describe("graph/receive", "Gives what the Send node of the same name sends.");
        describeOn("graph/send", "name", "The name Receive nodes pick it up by.");
        describeOn("graph/receive", "name", "The name of the Send node to read.");
    }

    /** Constants, colors, seeds, images, tile coordinates and sampling. */
    private static void inputs() {
        describe("input/constant", "One number on every pixel.");
        describe(CoreNodes.COLOR_INPUT, "One color on every pixel.");
        describe(
                "input/seed",
                "A random number from 0 up to 1, the same on every pixel, from the node's seed.");
        describe(
                CoreNodes.IMAGE,
                "A PNG, read at the tile's size from an offset and wrapping: its color, its"
                        + " brightness as the eye sees it, its alpha, and the whole image as a"
                        + " texture to sample.");
        describe(
                "coords/tile",
                "Each pixel's middle as a part of the tile, 0 to 1 across and down, for Sample and"
                        + " the coordinate nodes.");
        describe(
                "texture/sample",
                "Reads a texture at the coordinates linked in, blending the nearest pixels.");
        describeOn("input/constant", "value", "The number.");
        describeOn(
                CoreNodes.COLOR_INPUT,
                "color",
                "The color as #RRGGBB, as a paint program shows it.");
        describeOn(CoreNodes.COLOR_INPUT, "alpha", "Its alpha, 0 for a hole up to 1 for solid.");
        describeOn(CoreNodes.IMAGE, "file", "The PNG, relative to the graph's file.");
        describeOn(CoreNodes.IMAGE, "x", "The image pixel the tile's left edge starts at.");
        describeOn(CoreNodes.IMAGE, "y", "The image pixel the tile's top edge starts at.");
    }

    /** Math nodes on scalars. */
    private static void math() {
        describe("math/add", "a plus b, pixel by pixel.");
        describe("math/subtract", "a minus b, pixel by pixel.");
        describe(
                "math/multiply",
                "a times b, pixel by pixel; a mask multiplied in cuts a shape out.");
        describe("math/divide", "a divided by b, pixel by pixel.");
        describe("math/min", "The smaller of a and b on each pixel.");
        describe("math/max", "The larger of a and b on each pixel.");
        describe("math/power", "a to the power of b; above 1 darkens the middle tones.");
        describe("math/abs", "The value without its sign.");
        describe("math/fraction", "The part after the point, so values repeat from 0 to 1.");
        describe("math/one_minus", "1 minus the value, turning a mask or a ramp around.");
        describe("math/sine", "The sine of the value, in radians.");
        describe("math/lerp", "Goes from a to b as t goes from 0 to 1.");
        describe(CoreNodes.CLAMP_TYPE, "Keeps the value between a lowest and a highest.");
        describe("math/step", "1 where the value reaches the edge, 0 below it.");
        describe(
                CoreNodes.SMOOTHSTEP_TYPE,
                "0 below low, 1 above high, and a smooth S-shaped ramp between.");
        describe(
                "math/expression",
                "A one-line formula per pixel for anything the library lacks. It reads a, b, c and"
                        + " d; x and y, the pixel's middle as a part of the tile; px, py, w and h in"
                        + " pixels; and pi.");
        describeOn(CoreNodes.CLAMP_TYPE, "min", "The lowest value let through.");
        describeOn(CoreNodes.CLAMP_TYPE, "max", "The highest value let through.");
        describeOn("math/step", "edge", "The value the result turns to 1 at.");
        describeOn(CoreNodes.SMOOTHSTEP_TYPE, "low", "Where the ramp starts, and below it is 0.");
        describeOn(CoreNodes.SMOOTHSTEP_TYPE, "high", "Where the ramp ends, and above it is 1.");
        describeOn(
                "math/expression",
                "formula",
                "The formula, like 'a * 0.5 + sin(px)'. It has + - * / % ^, comparisons giving 1"
                        + " or 0, cond ? a : b, and sin, cos, tan, asin, acos, atan, atan2, abs,"
                        + " sign, floor, ceil, round, fract, sqrt, exp, log, pow, min, max, clamp,"
                        + " lerp, step and smoothstep.");
    }

    /** Splitting and putting together colors. */
    private static void channels() {
        describe("channels/split", "A color's red, green, blue and alpha, each on its own.");
        describe("channels/combine", "A color from red, green, blue and alpha values.");
        describe("channels/luminance", "How bright a color is to the eye, as one value, linear.");
        describe(
                OperationNodes.COMPONENT_MASK_TYPE,
                "Keeps the channels switched on and sets the others to 0.");
        describe("channels/swizzle", "Reorders or repeats a color's channels.");
        describe(
                CoreNodes.SET_ALPHA,
                "The color with its alpha replaced, for cutouts: by the linked value, else by the"
                        + " alpha setting.");
        describeOn(
                CoreNodes.SET_ALPHA,
                "alpha",
                "The alpha when nothing is linked into it, 0 (clear) to 1 (opaque).");
        describeOn(
                CoreNodes.SET_ALPHA,
                "threshold",
                "If set, alpha becomes 1 where the value reaches it and 0 below, a hard cutout;"
                        + " empty keeps the value as it is.");
        describe(
                "channels/append",
                "Puts two or three values together as coordinates, or as a vector.");
        describeOn(OperationNodes.COMPONENT_MASK_TYPE, "r", "Whether to keep red.");
        describeOn(OperationNodes.COMPONENT_MASK_TYPE, "g", "Whether to keep green.");
        describeOn(OperationNodes.COMPONENT_MASK_TYPE, "b", "Whether to keep blue.");
        describeOn(OperationNodes.COMPONENT_MASK_TYPE, "a", "Whether to keep alpha.");
        describeOn(
                "channels/swizzle",
                "order",
                "Where each channel comes from, four of r, g, b and a, like 'bgra' or 'rrra'.");
    }

    /** The noises. */
    private static void noise() {
        describe(
                "noise/value",
                "Smooth blobs from random values on a grid, blended; soft and a little boxy.");
        describe(
                "noise/gradient",
                "Perlin-style noise from random slopes on a grid: smooth, rolling and even.");
        describe(
                "noise/cells",
                "Cellular (Worley) noise, the distance to scattered points, like cobbles, scales"
                        + " or cracked mud.");
        describe(
                PatternNodes.VORONOI,
                "Voronoi (Worley) cells, tiling: the distance to the nearest point (f1) and the"
                        + " second (f2), edge (f2 - f1, 0 on the borders), a random value per cell,"
                        + " and stones with gaps: a mask and a height beveled toward the borders."
                        + " For cobbles, flagstones and cracked earth.");
        describeOn(
                PatternNodes.VORONOI,
                "size",
                "How big a cell is, in pixels; it divides into the tile, so it tiles.");
        describeOn(
                PatternNodes.VORONOI,
                "jitter",
                "How far points stray from a grid, 0 (square cells) to 1 (anywhere in their"
                        + " cell).");
        describeOn(
                PatternNodes.VORONOI,
                "gap",
                "The gap between stones, in pixels, centered on the cell borders; 0 for none.");
        describeOn(
                PatternNodes.VORONOI,
                "bevel",
                "How many pixels the height takes to rise from a border to a stone's top.");
        describe(
                "noise/simplex",
                "Simplex noise: smooth like gradient noise, with less grid in it.");
        describe(
                "noise/ridged",
                "Noise folded at its middle into sharp ridges, like veins, cracks or rock.");
        describe(
                WHITE_NOISE,
                "One random value per cell, a pixel at size 1: the speckle pixel art is shaded"
                        + " with.");
        for (String noise : NOISES) {
            describeOn(
                    noise,
                    "size",
                    "How big its features are, in pixels; it divides into the tile, so it tiles.");
        }
        describeOn(
                WHITE_NOISE,
                "size",
                "How big each random cell is, in pixels; 1 gives a different value per pixel.");
        describeParam(
                "octaves",
                "How many layers of finer noise are added, each half the size of the one before;"
                        + " 1 for one.");
        describeParam(
                "persistence",
                "How strong each finer layer is next to the one before; lower is smoother.");
        describeParam(
                "warp",
                "How far, in pixels, the noise is pushed around by another noise, swirling it;"
                        + " 0 for none.");
    }

    /** Height to normal and mask to ORM. */
    private static void surface() {
        describe(
                CoreNodes.HEIGHT_TO_NORMAL,
                "A normal map from a height, as the bake makes them, to see or blend; the Output"
                        + " makes its own from its height.");
        describe(
                "surface/mask_to_orm",
                "Turns a mask painted with a few colors into roughness and metallic: each pixel"
                        + " takes the nearest listed color's values.");
        describeOn(
                CoreNodes.HEIGHT_TO_NORMAL,
                OutputNodes.STRENGTH,
                "How steep the bumps are; higher makes small height changes stand out.");
        describeOn(
                CoreNodes.HEIGHT_TO_NORMAL,
                "normalize",
                "Whether heights are spread from the tile's lowest to its highest point first, as"
                        + " the bake does.");
        describeOn(
                "surface/mask_to_orm",
                "materials",
                "Each mask color with its roughness and metallic, like '#808080:0.9:0"
                        + " #c0c0c0:0.3:1'.");
    }

    /** The Outputs. */
    private static void outputs() {
        describe(
                OutputNodes.ALL,
                "What the graph bakes: the same tile on every face. Link the maps it should"
                        + " write; a map with nothing linked isn't written.");
        describe(
                OutputNodes.COLUMN,
                "What the graph bakes for a column, like a log: one tile on the sides and one on"
                        + " both ends.");
        describe(
                OutputNodes.BOTTOM_TOP,
                "What the graph bakes for a block with a different top and bottom, like grass:"
                        + " sides, top and bottom tiles.");
        for (String output : OUTPUTS) {
            describeOn(
                    output,
                    OutputNodes.STRENGTH,
                    "How steep the normal map's bumps are; higher makes small height changes"
                            + " stand out.");
            describeOn(
                    output,
                    OutputNodes.NORMALS,
                    "Whether to write a normal map made from the height.");
            describeOn(
                    output,
                    OutputNodes.HEIGHT_FILE,
                    "Whether to write the height as a file of its own, besides the normal map.");
        }
    }

    /** Parameter nodes and switches. */
    private static void parameters() {
        describe(
                "parameter/scalar",
                "Reads one of the graph's number parameters, which instances can change.");
        describe(
                "parameter/color",
                "Reads one of the graph's color parameters, which instances can change.");
        describe("parameter/switch", "Reads one of the graph's on and off parameters, as 1 or 0.");
        describe(
                "parameter/choice",
                "Reads one of the graph's choice parameters, as the number of the option picked,"
                        + " from 0.");
        describe(
                "parameter/seed",
                "Reads one of the graph's seed parameters, as a random number from 0 up to 1.");
        describe(
                "parameter/texture",
                "Reads one of the graph's texture parameters: its color at the tile's size, and"
                        + " the whole texture to sample.");
        describe(
                "switch/scalar",
                "Passes on 'on' or 'off' by a switch parameter; the one not passed on isn't"
                        + " worked out at all.");
        describe(
                "switch/color",
                "Passes on the 'on' or 'off' color by a switch parameter; the one not passed on"
                        + " isn't worked out at all.");
        for (String kind :
                new String[] {"scalar", "color", "switch", "choice", "seed", "texture"}) {
            describeOn(
                    "parameter/" + kind,
                    "name",
                    "The parameter's name, as listed in the graph's settings with no node"
                            + " selected.");
        }
        describeOn("switch/scalar", "name", "The switch parameter that picks.");
        describeOn("switch/color", "name", "The switch parameter that picks.");
    }

    /** The patterns. */
    private static void patterns() {
        describe(
                PatternNodes.BRICKS_TYPE,
                "Rows of bricks, each row shifted along: a mask of the bricks, a random value per"
                        + " brick to shade them one by one, and a height beveled toward the gaps.");
        describe(
                PatternNodes.PLANKS_TYPE,
                "Boards running up and down the tile, each column's joints shifted at random: a"
                        + " mask, a random value per board, and a height beveled toward the gaps."
                        + " Turn it with Transform for boards running across.");
        describe(
                "pattern/tiles",
                "A grid of square tiles: a mask, a random value per tile, and a height beveled"
                        + " toward the gaps.");
        describe(
                PatternNodes.PANEL_SEAMS_TYPE,
                "Seam lines on a square grid, like metal panels: a mask, 0 on the seams, and a"
                        + " height sunk along them.");
        describe(
                PatternNodes.RIVETS_TYPE,
                "Round rivets on a square grid: a mask, 1 on each rivet, and a domed height.");
        describe(PatternNodes.STRIPES_TYPE, "Parallel stripes: 1 on the stripes, 0 between.");
        describe("pattern/checker", "A checkerboard of 1 and 0 squares.");
        describe("pattern/gradient", "A ramp from 0 to 1 across the tile.");
        describe(
                PatternNodes.WOOD_GRAIN_TYPE,
                "Wavy grain lines running down the tile, bent by noise, from 0 between them to 1"
                        + " on them.");
        describe(
                PatternNodes.SCRATCHES_TYPE,
                "Thin straight lines at random angles, 1 on a scratch.");
        describeOn(
                PatternNodes.BRICKS_TYPE,
                PatternNodes.WIDTH,
                "A brick's length along its row, in pixels.");
        describeOn(PatternNodes.BRICKS_TYPE, "height", "A row's height, in pixels.");
        describeOn(
                PatternNodes.BRICKS_TYPE,
                "shift",
                "How far each row moves along from the one above, as a part of a brick; 0.5 is a"
                        + " running bond.");
        describeOn(PatternNodes.PLANKS_TYPE, PatternNodes.WIDTH, "A board's width, in pixels.");
        describeOn(
                PatternNodes.PLANKS_TYPE,
                "length",
                "How long a board is between joints, in pixels.");
        describeOn(
                PatternNodes.PLANKS_TYPE,
                "shift",
                "How far the joints may move from one column to the next, as a part of a board.");
        describeOn("pattern/tiles", "size", "A tile's size, in pixels.");
        describeParam(
                PatternNodes.MIN_LENGTH,
                "With max_length set, the shortest a piece may be along its row, in pixels.");
        describeParam(
                PatternNodes.MAX_LENGTH,
                "Random piece lengths: the longest a piece may be along its row, in pixels; each"
                        + " row is cut anew and shifted at random. 0 keeps every piece one length.");
        describeParam(
                PatternNodes.DOUBLE,
                "How often a row joins the next into one double-height row, 0 to 1; 0 for"
                        + " never.");
        describeParam(
                PatternNodes.JITTER,
                "How many pixels a piece's far end and far side may move in at random, so pieces"
                        + " differ in size; a fraction like 0.5 moves fewer of them; 0 for none.");
        describeParam("gap", "The gap between pieces, in pixels, on each piece's far side.");
        describeParam(
                "bevel", "How many pixels the height takes to rise from a gap to a piece's top.");
        describeOn(PatternNodes.PANEL_SEAMS_TYPE, "size", "A panel's size, in pixels.");
        describeOn(PatternNodes.PANEL_SEAMS_TYPE, PatternNodes.WIDTH, "A seam's width, in pixels.");
        describeOn(
                PatternNodes.PANEL_SEAMS_TYPE,
                "depth",
                "How far the seams sink, as a part of the height.");
        describeOn(PatternNodes.RIVETS_TYPE, "spacing", "The distance between rivets, in pixels.");
        describeOn(PatternNodes.RIVETS_TYPE, "radius", "A rivet's radius, in pixels.");
        describeOn(
                PatternNodes.RIVETS_TYPE,
                "inset",
                "How far the first rivet is from the corner, in pixels.");
        describeOn(
                PatternNodes.STRIPES_TYPE,
                "period",
                "The distance from one stripe to the next, in pixels.");
        describeOn(PatternNodes.STRIPES_TYPE, PatternNodes.WIDTH, "A stripe's width, in pixels.");
        describeOn(
                PatternNodes.STRIPES_TYPE,
                "direction",
                "Which way the stripes run: horizontal, vertical or diagonal.");
        describeOn("pattern/checker", "size", "A square's size, in pixels.");
        describeOn(
                "pattern/gradient",
                "kind",
                "down (0 at the top), across (0 at the left), radial (from the middle) or ridge"
                        + " (1 along the middle row).");
        describeOn(PatternNodes.WOOD_GRAIN_TYPE, "lines", "How many grain lines across the tile.");
        describeOn(
                PatternNodes.WOOD_GRAIN_TYPE,
                "wobble",
                "How far the noise bends the lines, as a part of the space between them.");
        describeOn(
                PatternNodes.WOOD_GRAIN_TYPE,
                "size",
                "How big the bending noise's features are, in pixels.");
        describeOn(PatternNodes.SCRATCHES_TYPE, "count", "How many scratches.");
        describeOn(PatternNodes.SCRATCHES_TYPE, "length", "A scratch's length, in pixels.");
    }

    /** Levels, blending and the operations. */
    private static void operations() {
        describe(
                CoreNodes.LEVELS_TYPE,
                "Stretches a range of values to another, with a gamma to move the middle tones, as"
                        + " a paint program's Levels does.");
        describe(
                CoreNodes.BLEND_TYPE,
                "Lays the top color over the base where the mask is 1, by a blend mode.");
        describe(
                "ops/curves",
                "Remaps values along a smooth curve through points, which never overshoots"
                        + " between them.");
        describe(
                OperationNodes.REMAP_TYPE,
                "Maps values from one range to another, in a straight line.");
        describe(
                OperationNodes.THRESHOLD_TYPE,
                "1 where the value reaches a level, 0 below, with a soft edge if wanted.");
        describe(
                "ops/edge_detect",
                "How sharply the value changes around each pixel: bright on edges, dark on flat"
                        + " areas.");
        describe(
                "ops/distance",
                "Each pixel's distance to the nearest gap in a mask: 0 in the gaps rising to 1 at"
                        + " the reach, for bevels and worn edges.");
        describe("ops/blur", "Softens the value, close to a Gaussian blur.");
        describe("ops/blur_color", "Softens the color, close to a Gaussian blur.");
        describe(
                "ops/slope_blur",
                "Smears the value along the slope of another value, downhill, like runs of rust"
                        + " or melting.");
        describe(
                "ops/slope_blur_color",
                "Smears the color along the slope of a value, downhill, like runs of rust or"
                        + " melting.");
        describe(
                "ops/warp",
                "Pushes the value's pixels around by two other values, x and y, for wobbly or"
                        + " swirled shapes.");
        describe(
                "ops/warp_color",
                "Pushes the color's pixels around by two values, x and y, for wobbly or swirled"
                        + " shapes.");
        describe("ops/offset", "Slides the value along, wrapping at the edges.");
        describe("ops/offset_color", "Slides the color along, wrapping at the edges.");
        describe("ops/transform", "Turns, scales and moves the value about the tile's middle.");
        describe(
                "ops/transform_color",
                "Turns, scales and moves the color about the tile's middle.");
        describeOn(
                CoreNodes.LEVELS_TYPE, "in low", "The input value that becomes the output's low.");
        describeOn(
                CoreNodes.LEVELS_TYPE,
                "in high",
                "The input value that becomes the output's high.");
        describeOn(
                CoreNodes.LEVELS_TYPE,
                "gamma",
                "Bends the middle tones: above 1 brightens them, below 1 darkens them.");
        describeOn(CoreNodes.LEVELS_TYPE, "out low", "The output's lowest value.");
        describeOn(CoreNodes.LEVELS_TYPE, "out high", "The output's highest value.");
        describeOn(
                CoreNodes.BLEND_TYPE,
                "mode",
                "mix (the top replaces the base), multiply, add, screen or overlay.");
        describeOn(
                CoreNodes.BLEND_TYPE,
                "opacity",
                "How much of the blend shows, 0 for none to 1 for all.");
        describeOn(
                "ops/curves",
                "points",
                "The curve's points as input:output, like '0:0 0.5:0.7 1:1'.");
        describeOn(OperationNodes.REMAP_TYPE, "from low", "The input value that becomes 'to low'.");
        describeOn(
                OperationNodes.REMAP_TYPE, "from high", "The input value that becomes 'to high'.");
        describeOn(OperationNodes.REMAP_TYPE, "to low", "What 'from low' becomes.");
        describeOn(OperationNodes.REMAP_TYPE, "to high", "What 'from high' becomes.");
        describeOn(
                OperationNodes.REMAP_TYPE,
                "clamp",
                "Whether to keep results between 'to low' and 'to high'.");
        describeOn(OperationNodes.THRESHOLD_TYPE, "level", "The value the result turns to 1 at.");
        describeOn(
                OperationNodes.THRESHOLD_TYPE,
                "softness",
                "How wide the ramp from 0 to 1 around the level is; 0 for a hard edge.");
        describeOn("ops/edge_detect", OutputNodes.STRENGTH, "How bright the edges get.");
        describeOn(
                "ops/distance", "reach", "The distance, in pixels, at which the result reaches 1.");
        describeParam("radius", "How far the blur reaches, in pixels.");
        describeParam("intensity", "How far, in pixels, pixels are moved at most.");
        describeParam(
                "samples", "How many steps along the smear are read; more is smoother and slower.");
        for (String op : new String[] {"ops/offset", "ops/offset_color"}) {
            describeOn(op, "x", "How many pixels to slide right.");
            describeOn(op, "y", "How many pixels to slide down.");
        }
        for (String op : new String[] {"ops/transform", "ops/transform_color"}) {
            describeOn(op, "rotate", "How far to turn, in degrees.");
            describeOn(op, "scale", "How much bigger to make it; 2 is twice as big.");
            describeOn(op, "x", "How many pixels to move right.");
            describeOn(op, "y", "How many pixels to move down.");
            describeOn(
                    op,
                    "smooth",
                    "Whether to blend between pixels; off keeps hard pixel art edges.");
        }
    }

    /** The coordinate nodes. */
    private static void coordinates() {
        describe(
                OperationNodes.OFFSET_TYPE,
                "Moves coordinates, so what samples them slides along.");
        describe(
                "coords/rotate",
                "Turns coordinates about the tile's middle, so what samples them turns.");
        describe(
                OperationNodes.SCALE_TYPE,
                "Scales coordinates about the tile's middle; above 1 repeats what samples them.");
        describe(
                "coords/polar",
                "Turns coordinates into an angle around the middle and a distance from it, for"
                        + " rings and rays.");
        describe(
                OperationNodes.CELLS_TYPE,
                "Cuts coordinates into a grid of cells: a random value per cell, and coordinates"
                        + " from 0 to 1 within each cell.");
        describeOn(
                OperationNodes.OFFSET_TYPE, "x", "How far to move across, as a part of the tile.");
        describeOn(OperationNodes.OFFSET_TYPE, "y", "How far to move down, as a part of the tile.");
        describeOn("coords/rotate", "degrees", "How far to turn, in degrees.");
        describeOn(OperationNodes.SCALE_TYPE, "x", "How much to scale across.");
        describeOn(OperationNodes.SCALE_TYPE, "y", "How much to scale down.");
        describeOn(OperationNodes.CELLS_TYPE, "across", "How many cells across.");
        describeOn(OperationNodes.CELLS_TYPE, "down", "How many cells down.");
    }

    /** The color nodes. */
    private static void color() {
        describe(
                "color/gradient_map",
                "Colors a value by a gradient: 0 takes the first stop's color, 1 the last's.");
        describe(ColorNodes.HSV_TYPE, "Shifts hue and scales saturation and brightness.");
        describe(
                ColorNodes.QUANTIZE_TYPE,
                "Snaps each pixel to the nearest color of a palette, with dithering if wanted.");
        describe(
                "color/palette",
                "Cuts the image down to a few of its own colors, darkest first, with dithering if"
                        + " wanted.");
        describeOn(
                "color/gradient_map",
                "stops",
                "Each stop as position:#RRGGBB, like '0:#6e4e2c 0.5:#9a7347 1:#b98f5c'.");
        describeOn(
                ColorNodes.HSV_TYPE,
                "hue",
                "How far to turn the hue around the color wheel, in degrees.");
        describeOn(ColorNodes.HSV_TYPE, "saturation", "What to multiply saturation by; 0 is gray.");
        describeOn(ColorNodes.HSV_TYPE, "value", "What to multiply brightness by.");
        describeOn(
                ColorNodes.QUANTIZE_TYPE, "palette", "The colors, as #RRGGBB separated by spaces.");
        describeOn(
                ColorNodes.QUANTIZE_TYPE,
                OutputNodes.STRENGTH,
                "How strong ordered dithering is, as a part of the palette's spacing.");
        describeOn("color/palette", "colors", "How many colors to keep.");
        describeParam(
                "dither",
                "none, ordered (a 4x4 Bayer pattern) or diffusion (Floyd and Steinberg).");
    }

    /** Settings that mean the same wherever they appear. */
    private static void settings() {
        describeParam(
                Evaluator.SEED,
                "A seed of the node's own, to re-roll it alone. Empty uses the graph's seed mixed"
                        + " with the node's ID; $name reads a seed parameter, so instances can"
                        + " set it.");
    }

    /**
     * Say what a node type does.
     *
     * @param type The type ID.
     * @param text What it does.
     */
    private static void describe(String type, String text) {
        NODES.put(type, text);
    }

    /**
     * Say what a setting does wherever it appears.
     *
     * @param param The setting.
     * @param text What it does.
     */
    private static void describeParam(String param, String text) {
        PARAMS.put(param, text);
    }

    /**
     * Say what a setting does on one node type.
     *
     * @param type The type ID.
     * @param param The setting.
     * @param text What it does there.
     */
    private static void describeOn(String type, String param, String text) {
        OVERRIDES.put(type + "/" + param, text);
    }

    /**
     * What a node type does.
     *
     * @param type The type ID.
     * @return A sentence or two, or null if it isn't a known texture node.
     */
    public static @Nullable String node(@NonNull String type) {
        final String own = NODES.get(type);
        if (own != null) {
            return own;
        }
        if (type.startsWith(SUBGRAPH_INPUT)) {
            return "One of a subgraph's inputs: where the graph it is placed in links a "
                    + type.substring(SUBGRAPH_INPUT.length())
                    + " in.";
        }
        if (type.startsWith(SUBGRAPH_OUTPUT)) {
            return "One of a subgraph's outputs: what the graph it is placed in gets from it, a "
                    + type.substring(SUBGRAPH_OUTPUT.length())
                    + ".";
        }
        return null;
    }

    /**
     * What a node type's setting does.
     *
     * @param type The type ID.
     * @param param The setting.
     * @return A sentence or two, or null if there is none.
     */
    public static @Nullable String param(@NonNull String type, @NonNull String param) {
        final String own = OVERRIDES.get(type + "/" + param);
        if (own != null) {
            return own;
        }
        if (type.startsWith(SUBGRAPH_INPUT) && "name".equals(param)) {
            return "The input's name: the pin it is on the placed subgraph's node.";
        }
        if (type.startsWith(SUBGRAPH_OUTPUT) && "name".equals(param)) {
            return "The output's name: the pin it is on the placed subgraph's node.";
        }
        return PARAMS.get(param);
    }
}
