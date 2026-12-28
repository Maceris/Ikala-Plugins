package com.ikalagaming.factory.world.gen.data;

import com.ikalagaming.factory.world.gen.BuildingPlan;
import com.ikalagaming.factory.world.gen.LaneWorks;
import com.ikalagaming.factory.world.gen.Settlements;
import com.ikalagaming.factory.world.gen.StructureGroup;
import com.ikalagaming.factory.world.gen.StructureVillage;
import com.ikalagaming.factory.world.gen.Template;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;
import com.ikalagaming.util.schema.Variants;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The schemas of the world generation kinds {@link WorldgenCompiler} builds itself, and of the
 * objects inside them, beside the registered types' in {@link WorldgenTypes}: what its builders
 * warn unknown fields against, with the defaults they use. Each kind's file is one {@link #root}
 * field, for editors.
 */
public final class WorldgenSchemas {

    /** The field named {@code weight}. */
    public static final String FIELD_WEIGHT = "weight";

    /** The field named {@code block}. */
    public static final String FIELD_BLOCK = "block";

    /** The field named {@code priority}. */
    public static final String FIELD_PRIORITY = "priority";

    /** The field named {@code anchor}. */
    public static final String FIELD_ANCHOR = "anchor";

    /** The field named {@code density}. */
    public static final String FIELD_DENSITY = "density";

    /** The field named {@code carve}. */
    public static final String FIELD_CARVE = "carve";

    /** The field named {@code chance}. */
    public static final String FIELD_CHANCE = "chance";

    /** The field named {@code spacing}. */
    public static final String FIELD_SPACING = "spacing";

    /** The field named {@code biomes}. */
    public static final String FIELD_BIOMES = "biomes";

    /** The field named {@code template}. */
    public static final String FIELD_TEMPLATE = "template";

    /** The field named {@code count}. */
    public static final String FIELD_COUNT = "count";

    /** The field named {@code object}. */
    public static final String FIELD_OBJECT = "object";

    /** The field named {@code interpolation}. */
    public static final String FIELD_INTERPOLATION = "interpolation";

    /** The field named {@code y_range}. */
    public static final String FIELD_Y_RANGE = "y_range";

    /** The field named {@code rules}. */
    public static final String FIELD_RULES = "rules";

    /** The field named {@code feature}. */
    public static final String FIELD_FEATURE = "feature";

    /** The field named {@code placement}. */
    public static final String FIELD_PLACEMENT = "placement";

    /** The field named {@code min_air}. */
    public static final String FIELD_MIN_AIR = "min_air";

    /** The field named {@code center}. */
    public static final String FIELD_CENTER = "center";

    /** How far the ground under a structure spans when it doesn't say: any distance. */
    public static final List<Double> DEFAULT_HEIGHT_SPAN = List.of(0.0, (double) Integer.MAX_VALUE);

    /** How far the ground under a structure must span. */
    public static final String FIELD_HEIGHT_SPAN = "height_span";

    /** The field named {@code radius}. */
    public static final String FIELD_RADIUS = "radius";

    /** The overlay op that carves its terrain from what is under it. */
    public static final String OP_CARVE = "carve";

    /** The description of a field naming a file. */
    private static final String DESC_FILE = "A file";

    /** The description of a field naming a biome. */
    private static final String DESC_BIOME = "A biome";

    /** The description of a weight among choices. */
    private static final String DESC_WEIGHT = "How likely it is among the others; above 0";

    /**
     * Types fixed in code, each with its schema.
     *
     * @param name What the types are.
     * @param types The schemas by type name.
     */
    record Fixed(String name, Map<String, Schema> types) implements Variants {
        @Override
        public SortedSet<String> names() {
            return new TreeSet<>(types.keySet());
        }

        @Override
        public Optional<Schema> schemaOf(@NonNull String type) {
            return Optional.ofNullable(types.get(type));
        }
    }

    /** A parameter file: a named density, shown over a range. */
    public static final Schema PARAMETER =
            Schema.of(
                    "parameter",
                    WorldgenFields.density(FIELD_DENSITY, "Its value everywhere"),
                    Field.numbers(
                            "display_range", 2, "The range to show it over; 0 to 1 by default"));

    /** A terrain style: a shape, or an overlay unioned with or carved from shapes. */
    public static final Schema TERRAIN_STYLE =
            Schema.of(
                    "terrain style",
                    Field.choice(
                                    "kind",
                                    "shape",
                                    "A shape, blended with the others by weight, or an overlay",
                                    "shape",
                                    "overlay")
                            .asRequired(),
                    WorldgenFields.density(FIELD_WEIGHT, "How much of it there is where, 0 to 1"),
                    WorldgenFields.density(FIELD_DENSITY, "Its terrain"),
                    Field.choice(
                            "op",
                            "union",
                            "An overlay's: added to, or carved from",
                            "union",
                            OP_CARVE),
                    Field.integer(
                            FIELD_PRIORITY,
                            0,
                            Integer.MIN_VALUE,
                            Integer.MAX_VALUE,
                            "An overlay's order among overlays"),
                    Field.numbers(
                            FIELD_INTERPOLATION,
                            3,
                            "An overlay's sampling cells, in blocks, at least 1; 4, 8, 4 by default"),
                    Field.textList("tags", null, "Its tags"));

    /** A block rule's outcome: a block, or more rules. */
    static final Schema THEN =
            Schema.of(
                    "then",
                    WorldgenFields.optional(WorldgenFields.block(FIELD_BLOCK, "The block placed")),
                    Field.union(
                            FIELD_RULES,
                            "Rules tried in its place: a list, a block rules file, or an object",
                            Field.list(
                                    "list",
                                    Field.object("rule", WorldgenSchemas::rule, "A rule"),
                                    "The rules"),
                            Field.reference(
                                    "id", WorldgenFields.folder(Kind.BLOCK_RULES), null, DESC_FILE),
                            Field.object(FIELD_OBJECT, WorldgenSchemas::rules, "Rules")));

    /** A block rule: a condition and what follows from it. */
    static final Schema RULE =
            Schema.of(
                    "rule",
                    WorldgenFields.optional(
                            WorldgenFields.condition("if", "When it applies; always if left out")),
                    Field.object("then", THEN, "A block, or more rules").asRequired());

    /** Block rules: the first rule that applies decides a block. */
    public static final Schema BLOCK_RULES =
            Schema.of(
                    "block rules",
                    Field.list(
                                    FIELD_RULES,
                                    Field.object("rule", RULE, "A rule"),
                                    "The rules, in order")
                            .asRequired());

    /** A biome: where its climate is, and its block rules. */
    public static final Schema BIOME =
            Schema.of(
                    "biome",
                    Field.map(
                            "climate",
                            Field.numbers("range", 2, "The range of the parameter, lowest first"),
                            "Each climate parameter's range, by name"),
                    Field.number(
                            FIELD_WEIGHT,
                            1,
                            Double.MIN_VALUE,
                            Double.MAX_VALUE,
                            "How likely it is where climates overlap; above 0"),
                    Field.union(
                            "block_rules",
                            "Its block rules: a file, or an object",
                            Field.reference(
                                    "id", WorldgenFields.folder(Kind.BLOCK_RULES), null, DESC_FILE),
                            Field.object(FIELD_OBJECT, BLOCK_RULES, "Rules")),
                    Field.object("visual", Schema.of("visual"), "How it looks; not read yet"),
                    Field.textList("tags", null, "Its tags, for #tag biome sets"));

    /** What hangs from under a tree's crown. */
    public static final Schema TREE_HANG =
            Schema.of(
                    "tree hang",
                    WorldgenFields.block(FIELD_BLOCK, "The hanging block, such as vines"),
                    Field.number(
                            FIELD_CHANCE,
                            0.2,
                            0,
                            1,
                            "The chance each leaf on the crown's underside has some, 0 to 1"),
                    Field.numbers("length", 2, "How long they hang, in blocks: 1 to 32"));

    /** A tree species. */
    public static final Schema TREE_SPECIES =
            Schema.of(
                    "tree species",
                    Field.choice(
                                    "type",
                                    "broadleaf",
                                    "Its shape: a spreading crown, a cone of whorls, or a clump"
                                            + " of stalks",
                                    "broadleaf",
                                    "conifer",
                                    "stalks")
                            .asRequired(),
                    WorldgenFields.block("trunk", "Its trunk's block"),
                    WorldgenFields.block("leaves", "Its leaves' block"),
                    WorldgenFields.range("height", "How tall, in blocks: 1 to 512"),
                    WorldgenFields.range(
                            "crown_start", "Where its crown starts, 0 to 1 up the trunk"),
                    WorldgenFields.range("crown_radius", "Its crown's radius, 0.5 to 64 blocks"),
                    WorldgenFields.range(
                            "leaf_radius", "Each leaf cluster's radius, 0 to 32 blocks"),
                    Field.choice(
                            "crown",
                            "round",
                            "A broadleaf crown's envelope: round, a flat disc at the top, or a"
                                    + " vase widening upward",
                            "round",
                            "flat",
                            "vase"),
                    Field.integer("trunk_width", 1, 1, 2, "1 for a thin trunk, 2 for a 2 x 2 one"),
                    Field.numbers(
                            "forks",
                            2,
                            "How many stems a broadleaf trunk splits into, 0 to 6; 0 or 1 for"
                                    + " none"),
                    Field.numbers(
                            "roots", 2, "How far buttress roots reach from the trunk; 0 for none"),
                    Field.object("hang", TREE_HANG, "Vines or leaves hanging from the crown"),
                    Field.numbers(
                            "tiers",
                            2,
                            "How far apart a conifer's whorls of branches are, in blocks"),
                    Field.flag(
                            "flat_tiers",
                            false,
                            "Whether a conifer's whorls are flat plates, like a cedar's"),
                    Field.numbers("stalks", 2, "How many stalks a clump has: 1 to 64"));

    /** A block feature's choice of block. */
    static final Schema BLOCK_ENTRY =
            Schema.of(
                    "block entry",
                    WorldgenFields.block(FIELD_BLOCK, "The block"),
                    Field.number(FIELD_WEIGHT, 1, Double.MIN_VALUE, Double.MAX_VALUE, DESC_WEIGHT));

    /** The feature types: a tree, or one of some blocks. */
    public static final Variants FEATURE_TYPES =
            new Fixed(
                    "feature",
                    Map.of(
                            WorldgenCompiler.FEATURE_TREE,
                            Schema.of(
                                    "tree feature",
                                    WorldgenFields.id(
                                            "species", Kind.TREE_SPECIES, "The tree species")),
                            WorldgenCompiler.FEATURE_BLOCK,
                            Schema.of(
                                    "block feature",
                                    WorldgenFields.objects(
                                            "blocks",
                                            BLOCK_ENTRY,
                                            "The blocks, chosen by weight"))));

    /** How far apart a cell placement's features are. */
    static final Schema SPACING =
            Schema.of(
                    "spacing",
                    Field.number("min", 0, 0, Double.MAX_VALUE, "The least distance, in blocks"),
                    Field.number(
                            "max", 0, 0, Double.MAX_VALUE, "The most distance; min by default"),
                    WorldgenFields.optional(
                            WorldgenFields.density("by", "Where between min and max, 0 to 1")));

    /** The placement step types. */
    public static final Variants PLACEMENT_TYPES =
            new Fixed(
                    "placement",
                    Map.of(
                            "each_floor",
                            Schema.of(
                                    "each floor",
                                    Field.number(
                                            FIELD_CHANCE,
                                            1,
                                            0,
                                            1,
                                            "How likely on each floor block")),
                            "cells",
                            Schema.of(
                                    "cells",
                                    Field.union(
                                                    "size",
                                                    "The cells' size: n for n by 32 by n, or three"
                                                            + " numbers",
                                                    Field.integer(
                                                            "n",
                                                            1,
                                                            1,
                                                            Integer.MAX_VALUE,
                                                            "Across and deep"),
                                                    Field.numbers("each", 3, "x, y and z"))
                                            .asRequired(),
                                    Field.integer(
                                            "candidates",
                                            1,
                                            1,
                                            Integer.MAX_VALUE,
                                            "Places tried in each cell"),
                                    Field.object(FIELD_SPACING, SPACING, "How far apart they are")),
                            "attach",
                            Schema.of(
                                    "attach",
                                    Field.choice(
                                            "to",
                                            WorldgenCompiler.ATTACH_FLOOR,
                                            "What it stands on",
                                            WorldgenCompiler.ATTACH_FLOOR)),
                            "condition",
                            Schema.of(
                                    "condition",
                                    WorldgenFields.condition("if", "Where it may be placed"))));

    /** A placed feature: a feature, where, and how often. */
    public static final Schema PLACED_FEATURE =
            Schema.of(
                    "placed feature",
                    Field.union(
                                    FIELD_FEATURE,
                                    "The feature: a file, or an object",
                                    Field.reference(
                                            "id",
                                            WorldgenFields.folder(Kind.FEATURE),
                                            null,
                                            DESC_FILE),
                                    Field.typed(FIELD_OBJECT, FEATURE_TYPES, "A feature"))
                            .asRequired(),
                    Field.union(
                                    FIELD_BIOMES,
                                    "The biomes it is in: an ID or #tag, or a list of them",
                                    Field.reference(
                                            "id",
                                            WorldgenFields.folder(Kind.BIOME),
                                            null,
                                            DESC_BIOME),
                                    Field.textList(
                                            "list", WorldgenFields.folder(Kind.BIOME), "Biomes"))
                            .asRequired(),
                    Field.choice(
                            "layer",
                            "small",
                            "Small features each floor, or large ones in cells",
                            "small",
                            "large"),
                    Field.integer(
                            FIELD_PRIORITY,
                            0,
                            Integer.MIN_VALUE,
                            Integer.MAX_VALUE,
                            "Its order among features"),
                    Field.list(
                                    FIELD_PLACEMENT,
                                    Field.typed("step", PLACEMENT_TYPES, "A step"),
                                    "How it is placed, step by step")
                            .asRequired());

    /** A world's edges. */
    static final Schema BORDER =
            Schema.of(
                    "border",
                    WorldgenFields.point("min", "Its least corner"),
                    WorldgenFields.point("max", "Its greatest corner"),
                    Field.integer(
                            "kill_distance",
                            1024,
                            0,
                            Integer.MAX_VALUE,
                            "How far past it things are removed"));

    /** Where players appear. */
    static final Schema ANCHOR =
            Schema.of(
                    FIELD_ANCHOR,
                    Field.choice("type", "floor", "What they stand on", "floor"),
                    Field.integer(FIELD_MIN_AIR, 3, 1, Integer.MAX_VALUE, "Open blocks above it"));

    /** Where players appear. */
    static final Schema SPAWN =
            Schema.of(
                    "spawn",
                    Field.object(FIELD_ANCHOR, ANCHOR, "What they stand on"),
                    Field.numbers("origin", List.of(0.0, 0.0, 0.0), "Where the search starts"),
                    Field.integer(FIELD_RADIUS, 4096, 0, Integer.MAX_VALUE, "How far it searches"),
                    Field.numbers(
                            FIELD_Y_RANGE,
                            List.of(-64.0, 320.0),
                            "The heights it searches, lowest first"));

    /** A world type: its terrain, biomes, fluids and edges. */
    public static final Schema WORLD_TYPE =
            Schema.of(
                    "world type",
                    Field.object("border", BORDER, "Its edges; none by default"),
                    WorldgenFields.optional(
                            WorldgenFields.density(FIELD_DENSITY, "Its terrain, without styles")),
                    Field.numbers(
                            FIELD_INTERPOLATION,
                            3,
                            "Its sampling cells, in blocks, at least 1; 4, 8, 4 by default"),
                    WorldgenFields.block("default_block", "What solid ground is"),
                    Field.textList(
                            "parameters", WorldgenFields.folder(Kind.PARAMETER), "Its parameters"),
                    Field.textList(FIELD_BIOMES, WorldgenFields.folder(Kind.BIOME), "Its biomes"),
                    WorldgenFields.id("fallback_biome", Kind.BIOME, "Where no biome fits"),
                    Field.textList(
                            "styles",
                            WorldgenFields.folder(Kind.TERRAIN_STYLE),
                            "Its terrain styles, in place of density"),
                    Field.reference(
                            "fallback_style",
                            WorldgenFields.folder(Kind.TERRAIN_STYLE),
                            null,
                            "A shape where no style fits; needed with styles"),
                    Field.number(
                            "style_fade",
                            64,
                            Double.MIN_VALUE,
                            Double.MAX_VALUE,
                            "How far styles blend, in blocks"),
                    WorldgenFields.fluids(
                            "fluids", "Where fluid fills open space; none by default"),
                    Field.object("spawn", SPAWN, "Where players appear"));

    /** The open blocks a structure needs above its anchor, when it doesn't say. */
    public static final int DEFAULT_MIN_AIR = 4;

    /** How far the ground under a structure may step, when it doesn't say. */
    public static final int DEFAULT_MAX_STEP = 3;

    /** How deep a foundation may go, when the structure doesn't say. */
    public static final int DEFAULT_FOUNDATION_DEPTH = 4;

    /** How far above a structure the ground is cleared, when it doesn't say. */
    public static final int DEFAULT_CARVE_HEIGHT = 4;

    /** How far trees and plants keep from a structure, when it doesn't say. */
    public static final int DEFAULT_CLEARANCE = 2;

    /** The lowest a structure set's anchors go, when it doesn't say. */
    public static final int DEFAULT_STRUCTURE_MIN_Y = -64;

    /** The highest a structure set's anchors go, when it doesn't say. */
    public static final int DEFAULT_STRUCTURE_MAX_Y = 320;

    /** A named point in a template. */
    static final Schema TEMPLATE_ANCHOR =
            Schema.of(
                    FIELD_ANCHOR,
                    Field.text("name", null, "What it is for, such as sleep or work").asRequired(),
                    Field.numbers("at", 3, "Its cell: x, y and z from the template's corner")
                            .asRequired());

    /** How many storeys a building has, when it doesn't say. */
    public static final List<Double> DEFAULT_STOREYS = List.of(1.0, 1.0);

    /** A storey's height, when a building doesn't say. */
    public static final int DEFAULT_STOREY_HEIGHT = 4;

    /** How far apart windows are, when a building doesn't say. */
    public static final int DEFAULT_WINDOW_SPACING = 3;

    /** The chance a room splits, when a building doesn't say. */
    public static final double DEFAULT_SPLIT_CHANCE = 0.6;

    /** A material set: a block for each role. */
    public static final Schema MATERIAL_SET = materialSet();

    /** One piece of furniture in a room kind. */
    static final Schema FURNISHING =
            Schema.of(
                    "furnishing",
                    WorldgenFields.id(
                            FIELD_TEMPLATE, Kind.TEMPLATE, "What it is, its back to the north"),
                    Field.choice(
                            "place",
                            StructureCompiler.PLACE_WALL,
                            "Where in the room it goes",
                            StructureCompiler.PLACE_WALL,
                            StructureCompiler.PLACE_CORNER,
                            StructureCompiler.PLACE_MIDDLE),
                    Field.numbers(
                            FIELD_COUNT, List.of(1.0, 1.0), "How many of it, fewest and most"));

    /** Whether a room is open to the sky. */
    public static final String FIELD_OPEN = "open";

    /** The shape of a building's roof. */
    public static final String FIELD_ROOF = "roof";

    /** How high a building stands on posts. */
    public static final String FIELD_RAISE = "raise";

    /** A room kind. */
    public static final Schema ROOM =
            Schema.of(
                    "room",
                    Field.numbers(
                            "area",
                            List.of(0.0, (double) Integer.MAX_VALUE),
                            "The floor it may have, in blocks, least and most"),
                    WorldgenFields.objects(
                            "items", FURNISHING, "What goes in it; earlier items pick first"),
                    Field.flag(
                            FIELD_OPEN,
                            false,
                            "Whether it is a courtyard, open to the sky but for beams: only the"
                                    + " top storey under a flat roof has such rooms"));

    /** How likely a room kind is above the ground storey. */
    public static final String FIELD_UPPER_WEIGHT = "upper_weight";

    /** One of a building's room kinds. */
    static final Schema ROOM_ENTRY =
            Schema.of(
                    "room entry",
                    WorldgenFields.id("id", Kind.ROOM, "The room kind"),
                    Field.number(
                            FIELD_WEIGHT,
                            1,
                            0,
                            Double.MAX_VALUE,
                            "How likely it is on the ground storey; 0 for never"),
                    Field.number(
                            FIELD_UPPER_WEIGHT,
                            1,
                            0,
                            Double.MAX_VALUE,
                            "How likely it is on the storeys above; the weight when not given"));

    /** One of a style's room kinds. */
    static final Schema STYLE_ROOM =
            Schema.of(
                    "style room",
                    WorldgenFields.id("id", Kind.ROOM, "The room kind"),
                    Field.number(FIELD_WEIGHT, 1, Double.MIN_VALUE, Double.MAX_VALUE, DESC_WEIGHT));

    /** How a building's storeys split into rooms. */
    static final Schema ROOMS =
            Schema.of(
                    "rooms",
                    Field.integer(
                            "min_size",
                            BuildingPlan.MIN_ROOM,
                            BuildingPlan.MIN_ROOM,
                            BuildingPlan.MAX_ACROSS,
                            "The least a room is across, its wall on one side included"),
                    Field.integer(
                            "max_size",
                            BuildingPlan.MAX_ACROSS,
                            BuildingPlan.MIN_ROOM,
                            BuildingPlan.MAX_ACROSS,
                            "The most a room is across before it must split"),
                    Field.number(
                            "split_chance",
                            DEFAULT_SPLIT_CHANCE,
                            0,
                            1,
                            "The chance a room that may split does"),
                    WorldgenFields.id("first", Kind.ROOM, "The room the door opens into"),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "kinds",
                                    ROOM_ENTRY,
                                    "The other rooms' kinds, chosen by weight")));

    /** A building. */
    public static final Schema BUILDING =
            Schema.of(
                    "building",
                    WorldgenFields.range("width", "Its width west to east, across the roof"),
                    WorldgenFields.range("depth", "Its depth north to south, along the ridge"),
                    Field.numbers("storeys", DEFAULT_STOREYS, "How many storeys, fewest and most"),
                    Field.integer(
                            "storey_height",
                            DEFAULT_STOREY_HEIGHT,
                            BuildingPlan.MIN_STOREY_HEIGHT,
                            Template.MAX_SIZE,
                            "Each storey's height, its floor included"),
                    WorldgenFields.id("materials", Kind.MATERIAL_SET, "What it is built of"),
                    Field.object("rooms", ROOMS, "How its storeys split into rooms").asRequired(),
                    Field.integer(
                            "window_spacing",
                            DEFAULT_WINDOW_SPACING,
                            0,
                            BuildingPlan.MAX_ACROSS,
                            "How far apart windows are; 0 for none"),
                    roof(BuildingPlan.Roof.GABLE.getId(), "Its roof's shape"),
                    Field.integer(
                            FIELD_RAISE,
                            0,
                            0,
                            BuildingPlan.MAX_RAISE,
                            "How high it stands on posts, in blocks; its materials then need"
                                    + " steps"),
                    Field.integer(
                            "households",
                            0,
                            0,
                            Integer.MAX_VALUE,
                            "How many households live in the whole building; 0 when nobody does"),
                    Field.integer(
                            "households_per_storey",
                            0,
                            0,
                            Integer.MAX_VALUE,
                            "How many more households live on each storey"));

    /** One of a template's palette keys. */
    static final Schema PALETTE_ENTRY =
            Schema.of(
                    "palette entry",
                    Field.text("key", null, "One character, not a space").asRequired(),
                    Field.text(
                                    FIELD_BLOCK,
                                    null,
                                    "Its block, maybe with states: mod:name[key=value,...], or"
                                            + " air")
                            .asRequired());

    /** One of a template's layers. */
    static final Schema TEMPLATE_LAYER =
            Schema.of(
                    "template layer",
                    Field.textList(
                                    "rows",
                                    null,
                                    "Its rows, north to south, each west to east; a space keeps"
                                            + " what is there")
                            .asRequired());

    /** A template: a box of blocks. */
    public static final Schema TEMPLATE =
            Schema.of(
                    "template",
                    WorldgenFields.objects("palette", PALETTE_ENTRY, "What each character is"),
                    WorldgenFields.objects("layers", TEMPLATE_LAYER, "Its layers, bottom first"),
                    Field.integer(
                            "ground",
                            0,
                            0,
                            Template.MAX_SIZE,
                            "How many layers go below the ground it stands on"),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "anchors",
                                    TEMPLATE_ANCHOR,
                                    "Named points people aim at, such as where they sleep")));

    /** The ground a structure needs. */
    static final Schema STRUCTURE_ANCHOR =
            Schema.of(
                    "structure anchor",
                    Field.integer(
                            FIELD_MIN_AIR,
                            DEFAULT_MIN_AIR,
                            0,
                            Integer.MAX_VALUE,
                            "Open blocks it needs above its anchor"),
                    Field.integer(
                            "max_step",
                            DEFAULT_MAX_STEP,
                            0,
                            Integer.MAX_VALUE,
                            "The most the ground under it may rise or fall, in blocks"),
                    Field.numbers(
                            FIELD_HEIGHT_SPAN,
                            DEFAULT_HEIGHT_SPAN,
                            "How far the ground under it must span from lowest to highest, least"
                                    + " and most: a high least asks for steep ground, a low most"
                                    + " for flat ground"));

    /** What fills under a structure. */
    static final Schema FOUNDATION =
            Schema.of(
                    "foundation",
                    Field.text(FIELD_BLOCK, null, "What it is made of; none leaves gaps open"),
                    Field.integer(
                            "max_depth",
                            DEFAULT_FOUNDATION_DEPTH,
                            0,
                            Integer.MAX_VALUE,
                            "The deepest it goes, in blocks"));

    /** How far above a structure the ground is cleared. */
    static final Schema CARVE =
            Schema.of(
                    FIELD_CARVE,
                    Field.integer(
                            "max_height",
                            DEFAULT_CARVE_HEIGHT,
                            0,
                            Integer.MAX_VALUE,
                            "The most ground cleared above it, in blocks"));

    /** How much ground a structure may change. */
    static final Schema BUDGET =
            Schema.of(
                    "budget",
                    Field.integer(
                            "cut",
                            Integer.MAX_VALUE,
                            0,
                            Integer.MAX_VALUE,
                            "The most ground it clears, in blocks"),
                    Field.integer(
                            "fill",
                            Integer.MAX_VALUE,
                            0,
                            Integer.MAX_VALUE,
                            "The most foundation it adds, in blocks"));

    /** How a structure fits itself to the ground. */
    static final Schema ADAPT =
            Schema.of(
                    "adapt",
                    Field.object("foundation", FOUNDATION, "What fills under it"),
                    Field.object(FIELD_CARVE, CARVE, "How far above it is cleared"),
                    Field.object("budget", BUDGET, "How much ground it may change"));

    /** One of a structure set's structures. */
    static final Schema STRUCTURE_ENTRY =
            Schema.of(
                    "structure entry",
                    WorldgenFields.id("id", Kind.STRUCTURE, "The structure"),
                    Field.number(FIELD_WEIGHT, 1, Double.MIN_VALUE, Double.MAX_VALUE, DESC_WEIGHT));

    /** The stairs where paths or lanes climb. */
    public static final String FIELD_STEPS = "steps";

    /** How a village's lanes get over rough ground. */
    public static final String FIELD_WORKS = "works";

    /** A group's pieces around its middle, fewest and most, when it doesn't say. */
    public static final List<Double> DEFAULT_GROUP_COUNT = List.of(3.0, 6.0);

    /** How far a group's pieces are from its middle, when it doesn't say. */
    public static final List<Double> DEFAULT_GROUP_RADIUS = List.of(10.0, 30.0);

    /** How far apart a group's pieces keep, when it doesn't say. */
    public static final int DEFAULT_GROUP_GAP = 3;

    /** How wide a group's paths are, when it doesn't say. */
    public static final int DEFAULT_PATH_WIDTH = 2;

    /** Several structures placed together. */
    static final Schema GROUP =
            Schema.of(
                    "group",
                    WorldgenFields.optional(
                            WorldgenFields.id(
                                    FIELD_CENTER, Kind.STRUCTURE, "What stands in the middle")),
                    Field.textList(
                            "always",
                            WorldgenFields.folder(Kind.STRUCTURE),
                            "Pieces placed once each before the others"),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "pieces",
                                    STRUCTURE_ENTRY,
                                    "The pieces chosen by weight for the rest")),
                    Field.numbers(
                            FIELD_COUNT,
                            DEFAULT_GROUP_COUNT,
                            "How many pieces around the middle, fewest and most, counting the"
                                    + " ones always placed"),
                    Field.numbers(
                            FIELD_RADIUS,
                            DEFAULT_GROUP_RADIUS,
                            "How far the pieces' middles are from the group's, nearest and"
                                    + " farthest, in blocks"),
                    Field.integer(
                            "gap",
                            DEFAULT_GROUP_GAP,
                            0,
                            Integer.MAX_VALUE,
                            "How far apart the pieces keep, in blocks"),
                    Field.text(
                            "path",
                            null,
                            "What the paths from each door to the middle are made of; none for"
                                    + " no paths"),
                    Field.integer(
                            "path_width",
                            DEFAULT_PATH_WIDTH,
                            1,
                            StructureGroup.MAX_PATH_WIDTH,
                            "How wide the paths are, in blocks"),
                    Field.text(
                            FIELD_STEPS,
                            null,
                            "The stairs where the paths climb, written rising to the north; none"
                                    + " leaves steps of the ground"));

    /** The longest a lane's bridge is, when a village doesn't say. */
    public static final int DEFAULT_MAX_BRIDGE = 24;

    /** The deepest a lane's cutting is, when a village doesn't say. */
    public static final int DEFAULT_MAX_CUT = 3;

    /** How a village's lanes get over rough ground and water. */
    static final Schema LANE_WORKS =
            Schema.of(
                    "lane works",
                    Field.text(
                            FIELD_STEPS,
                            null,
                            "The stairs where lanes and paths climb, written rising to the north;"
                                    + " none leaves steps of the ground"),
                    Field.text("fill", null, "What banks under lanes are made of").asRequired(),
                    Field.text("deck", null, "What footbridges are made of; none for no bridges"),
                    Field.text("railing", null, "What runs along bridges' edges"),
                    Field.integer(
                            "max_bridge",
                            DEFAULT_MAX_BRIDGE,
                            0,
                            LaneWorks.MAX_BRIDGE,
                            "The longest a bridge is, in blocks"),
                    Field.integer(
                            "max_cut",
                            DEFAULT_MAX_CUT,
                            0,
                            LaneWorks.MAX_CUT,
                            "The deepest cutting and the highest bank, in blocks"));

    /** A village's houses, fewest and most, when it doesn't say. */
    public static final List<Double> DEFAULT_VILLAGE_COUNT = List.of(40.0, 80.0);

    /** A village's outskirts, fewest and most, when it doesn't say. */
    public static final List<Double> DEFAULT_OUTSKIRTS_COUNT = List.of(0.0, 0.0);

    /** A village's lanes from its green, fewest and most, when it doesn't say. */
    public static final List<Double> DEFAULT_VILLAGE_LANES = List.of(3.0, 5.0);

    /** How long a village's lanes are, when it doesn't say. */
    public static final List<Double> DEFAULT_LANE_LENGTH = List.of(80.0, 160.0);

    /** A village's side lanes, fewest and most, when it doesn't say. */
    public static final List<Double> DEFAULT_VILLAGE_BRANCHES = List.of(2.0, 6.0);

    /** How long a village's side lanes are, when it doesn't say. */
    public static final List<Double> DEFAULT_BRANCH_LENGTH = List.of(30.0, 80.0);

    /** How far a village's green reaches from its middle, when it doesn't say. */
    public static final int DEFAULT_VILLAGE_GREEN = 16;

    /** How wide a village's lanes are, when it doesn't say. */
    public static final int DEFAULT_LANE_WIDTH = 3;

    /** How wide a village's door paths are, when it doesn't say. */
    public static final int DEFAULT_VILLAGE_PATH_WIDTH = 1;

    /** How far a village's houses keep from their lane, when it doesn't say. */
    public static final int DEFAULT_SETBACK = 1;

    /** A village laid out along lanes. */
    static final Schema VILLAGE =
            Schema.of(
                    "village",
                    WorldgenFields.id(
                            FIELD_CENTER, Kind.STRUCTURE, "What stands in the green's middle"),
                    Field.textList(
                            "around",
                            WorldgenFields.folder(Kind.STRUCTURE),
                            "Public places, placed once each around the green, facing its middle"),
                    Field.integer(
                            "green",
                            DEFAULT_VILLAGE_GREEN,
                            0,
                            StructureVillage.MAX_LENGTH,
                            "How far the green reaches from the middle, in blocks"),
                    WorldgenFields.objects(
                                    "houses",
                                    STRUCTURE_ENTRY,
                                    "The houses along the lanes, chosen by weight")
                            .asRequired(),
                    Field.numbers(
                            FIELD_COUNT, DEFAULT_VILLAGE_COUNT, "How many houses, fewest and most"),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "outskirts",
                                    STRUCTURE_ENTRY,
                                    "What comes past the houses along the lanes, such as"
                                            + " fields, chosen by weight")),
                    Field.numbers(
                            "outskirts_count",
                            DEFAULT_OUTSKIRTS_COUNT,
                            "How many outskirts, fewest and most"),
                    Field.numbers(
                            "lanes",
                            DEFAULT_VILLAGE_LANES,
                            "How many lanes run out from the green, fewest and most"),
                    Field.numbers(
                            "length",
                            DEFAULT_LANE_LENGTH,
                            "How long those lanes are from the middle, in blocks"),
                    Field.numbers(
                            "branches",
                            DEFAULT_VILLAGE_BRANCHES,
                            "How many side lanes leave them, fewest and most"),
                    Field.numbers(
                            "branch_length",
                            DEFAULT_BRANCH_LENGTH,
                            "How long side lanes are, in blocks"),
                    Field.text("lane", null, "What the lanes are made of").asRequired(),
                    Field.integer(
                            "lane_width",
                            DEFAULT_LANE_WIDTH,
                            1,
                            StructureVillage.MAX_LANE_WIDTH,
                            "How wide the lanes are, in blocks"),
                    Field.text(
                            "path",
                            null,
                            "What the paths from each door to its lane are made of; none for no"
                                    + " paths"),
                    Field.integer(
                            "path_width",
                            DEFAULT_VILLAGE_PATH_WIDTH,
                            1,
                            StructureGroup.MAX_PATH_WIDTH,
                            "How wide those paths are, in blocks"),
                    Field.integer(
                            "gap",
                            DEFAULT_GROUP_GAP,
                            0,
                            Integer.MAX_VALUE,
                            "How far apart the pieces keep, in blocks"),
                    Field.integer(
                            "setback",
                            DEFAULT_SETBACK,
                            0,
                            Integer.MAX_VALUE,
                            "How far a house's front keeps from its lane's edge, in blocks"),
                    Field.text(
                            "square",
                            null,
                            "What the green is paved with, as a town's square, flat at one"
                                    + " height; none to leave it"),
                    Field.text(
                            "square_steps",
                            null,
                            "The stairs stepping up or down from the square to the ground,"
                                    + " written rising to the north; the square's block when not"
                                    + " given"),
                    Field.text(
                            "side_lane",
                            null,
                            "What side lanes are made of; the lanes' block when not given"),
                    Field.integer(
                            "side_lane_width",
                            0,
                            0,
                            StructureVillage.MAX_LANE_WIDTH,
                            "How wide side lanes are, in blocks; the lanes' width when 0"),
                    Field.flag(
                            "back_lanes",
                            false,
                            "Whether side lanes run behind the rows of houses along every lane,"
                                    + " joined to them at both ends, with a second row of houses"
                                    + " along them"),
                    Field.object(
                            FIELD_WORKS,
                            LANE_WORKS,
                            "How lanes and door paths get over rough ground and water; without"
                                    + " it they lie on the ground as it is and stop where it is"
                                    + " too steep or wet"),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "core",
                                    STRUCTURE_ENTRY,
                                    "The houses near the middle instead of the others, chosen by"
                                            + " weight, such as a town's stone houses")),
                    Field.integer(
                            "core_radius",
                            0,
                            0,
                            StructureVillage.MAX_LENGTH,
                            "How far from the middle the core reaches, in blocks"),
                    Field.integer(
                            "core_gap",
                            DEFAULT_GROUP_GAP,
                            0,
                            Integer.MAX_VALUE,
                            "How far apart core houses keep from other pieces, in blocks: 0 for"
                                    + " rows wall to wall; the gap when not given"));

    /** A structure. */
    public static final Schema STRUCTURE =
            Schema.of(
                    "structure",
                    Field.choice(
                                    "type",
                                    StructureCompiler.STRUCTURE_TEMPLATE,
                                    "What builds it",
                                    StructureCompiler.STRUCTURE_TEMPLATE,
                                    StructureCompiler.STRUCTURE_BUILDING,
                                    StructureCompiler.STRUCTURE_GROUP,
                                    StructureCompiler.STRUCTURE_VILLAGE)
                            .asRequired(),
                    WorldgenFields.optional(
                            WorldgenFields.id(FIELD_TEMPLATE, Kind.TEMPLATE, "Its template")),
                    WorldgenFields.optional(
                            WorldgenFields.id(
                                    "building", Kind.BUILDING, "The building it puts together")),
                    Field.object("group", GROUP, "The structures it places together"),
                    Field.object("village", VILLAGE, "The village it lays out"),
                    Field.choice(
                            "rotation",
                            StructureCompiler.ROTATION_RANDOM,
                            "Whether it turns a random quarter turn",
                            StructureCompiler.ROTATION_RANDOM,
                            StructureCompiler.ROTATION_NONE),
                    Field.object(FIELD_ANCHOR, STRUCTURE_ANCHOR, "The ground it needs"),
                    Field.object("adapt", ADAPT, "How it fits itself to the ground"),
                    Field.integer(
                            "clearance",
                            DEFAULT_CLEARANCE,
                            0,
                            Integer.MAX_VALUE,
                            "How far trees and plants keep from it, in blocks"),
                    Field.textList("tags", null, "Its tags, for finding it with /locate"));

    /** A road link joining every pair of sites with no third site between them. */
    public static final String LINK_NEIGHBORS = "neighbors";

    /** A road link joining each site to the nearest of some other sets. */
    public static final String LINK_NEAREST = "nearest";

    /** The longest a road runs when its file doesn't say, in blocks. */
    public static final int DEFAULT_ROAD_LENGTH = 5000;

    /** How wide a road is when its file doesn't say, in blocks. */
    public static final int DEFAULT_ROAD_WIDTH = 3;

    /** How steep a road climbs at most when its file doesn't say: rise over run. */
    public static final double DEFAULT_ROAD_GRADE = 0.125;

    /** The widest water a road's bridges cross when its file doesn't say, in blocks. */
    public static final int DEFAULT_BRIDGE_SPAN = 96;

    /** A road's bridges' fields. */
    public static final Schema BRIDGE =
            Schema.of(
                    "bridge",
                    Field.text("deck", null, "What its deck is made of").asRequired(),
                    Field.text("pier", null, "What its piers are made of").asRequired(),
                    Field.text(
                            "railing",
                            null,
                            "What runs along its edges, maybe with states; none for nothing"),
                    Field.integer(
                            "max_span",
                            DEFAULT_BRIDGE_SPAN,
                            1,
                            Integer.MAX_VALUE,
                            "The widest water it crosses, in blocks"));

    /** How far apart a tunnel's lights are along the road when its file doesn't say, in blocks. */
    public static final int DEFAULT_LIGHT_SPACING = 16;

    /** A road's tunnels' fields. */
    public static final Schema TUNNEL =
            Schema.of(
                    "tunnel",
                    Field.text("lining", null, "Its walls and ceiling; none for bare rock"),
                    Field.text(
                            "light",
                            null,
                            "What hangs on its walls, maybe with states, written as hung on a"
                                    + " north wall; none for no lights"),
                    Field.integer(
                            "light_spacing",
                            DEFAULT_LIGHT_SPACING,
                            1,
                            Integer.MAX_VALUE,
                            "How far apart along the road its lights are, in blocks"));

    /** A stop that stands wherever it falls. */
    public static final String STOP_ANYWHERE = "anywhere";

    /** A stop that stands where roads cross. */
    public static final String STOP_CROSSING = "crossing";

    /** A stop that stands at a bridge's end. */
    public static final String STOP_BRIDGE = "bridge";

    /** A stop that stands at the top of a climb. */
    public static final String STOP_PASS = "pass";

    /** A stop that stands beside each of a road's ends. */
    public static final String STOP_END = "end";

    /** One of a road's stops. */
    static final Schema STOP_ENTRY =
            Schema.of(
                    "stop entry",
                    WorldgenFields.id("id", Kind.STRUCTURE, "The structure"),
                    Field.number(FIELD_WEIGHT, 1, Double.MIN_VALUE, Double.MAX_VALUE, DESC_WEIGHT),
                    Field.choice(
                            "at",
                            STOP_ANYWHERE,
                            "Where it stands: wherever the stop falls when nothing else lies near,"
                                    + " where another road crosses, at a bridge's end, at the"
                                    + " top of a climb, or beside each of its ends, just outside"
                                    + " the settlements, whatever the spacing",
                            STOP_ANYWHERE,
                            STOP_CROSSING,
                            STOP_BRIDGE,
                            STOP_PASS,
                            STOP_END));

    /** The field holding what changes with the world's {@code settlements} option. */
    public static final String FIELD_SETTLEMENTS = "settlements";

    /** The field named {@code separation}. */
    public static final String FIELD_SEPARATION = "separation";

    /** The field named {@code max_length}. */
    public static final String FIELD_MAX_LENGTH = "max_length";

    /** The field for how far apart a road's stops are at a level of settlement. */
    public static final String FIELD_STOP_SPACING = "stop_spacing";

    /** How a structure set is placed at one level of settlement. */
    public static final Schema SET_LEVEL =
            Schema.of(
                    "settlement level",
                    Field.integer(
                            FIELD_SPACING,
                            256,
                            1,
                            Integer.MAX_VALUE,
                            "Its cells' size across, in blocks; the set's own when not given"),
                    Field.integer(
                            FIELD_SEPARATION,
                            0,
                            0,
                            Integer.MAX_VALUE,
                            "How far apart structures in neighboring cells keep, in blocks; the"
                                    + " set's own when not given"),
                    Field.number(
                            FIELD_CHANCE,
                            1,
                            0,
                            1,
                            "How likely each cell is to try one; the set's own when not given"));

    /** How a road runs at one level of settlement. */
    public static final Schema ROAD_LEVEL =
            Schema.of(
                    "settlement level",
                    Field.integer(
                            FIELD_MAX_LENGTH,
                            DEFAULT_ROAD_LENGTH,
                            1,
                            Integer.MAX_VALUE,
                            "The farthest apart two settlements it joins are, in blocks; the"
                                    + " road's own when not given"),
                    Field.numbers(
                            FIELD_STOP_SPACING,
                            List.of(4000.0, 8000.0),
                            "How far apart along the road its stops are, least and most, in"
                                    + " blocks; the road's own when not given"));

    /** What a structure set changes with the world's {@code settlements} option. */
    public static final Schema SET_LEVELS = levels(SET_LEVEL);

    /** What a road changes with the world's {@code settlements} option. */
    public static final Schema ROAD_LEVELS = levels(ROAD_LEVEL);

    /** A road's stops' fields. */
    public static final Schema STOPS =
            Schema.of(
                    "stops",
                    WorldgenFields.objects(
                            "structures", STOP_ENTRY, "What a stop can be, chosen by weight"),
                    WorldgenFields.optional(
                            WorldgenFields.range(
                                    FIELD_SPACING,
                                    "How far apart along the road its stops and the settlements at"
                                            + " its ends are, least and most, in blocks; needed"
                                            + " unless every stop is at an end")));

    /** A kind of road's fields. */
    public static final Schema ROAD =
            Schema.of(
                    "road",
                    Field.textList(
                                    "sites",
                                    WorldgenFields.folder(Kind.STRUCTURE_SET),
                                    "The structure sets whose settlements it joins")
                            .asRequired(),
                    Field.choice(
                            "link",
                            LINK_NEIGHBORS,
                            "How it chooses which to join: every pair with no third between"
                                    + " them, or each to the nearest of the to sets",
                            LINK_NEIGHBORS,
                            LINK_NEAREST),
                    Field.textList(
                            "to",
                            WorldgenFields.folder(Kind.STRUCTURE_SET),
                            "For nearest: the sets each settlement joins the nearest of"),
                    Field.integer(
                            FIELD_MAX_LENGTH,
                            DEFAULT_ROAD_LENGTH,
                            1,
                            Integer.MAX_VALUE,
                            "The farthest apart two settlements it joins are, in blocks"),
                    Field.integer(
                            "width", DEFAULT_ROAD_WIDTH, 1, 32, "How wide its bed is, in blocks"),
                    Field.text("surface", null, "Its surface block, maybe with states")
                            .asRequired(),
                    Field.text(
                            "edge",
                            null,
                            "The surface block at its edges; none for the same as the middle"),
                    Field.text("fill", null, "What fills under it and its embankments")
                            .asRequired(),
                    Field.number(
                            "max_grade",
                            DEFAULT_ROAD_GRADE,
                            0,
                            1,
                            "How steep it climbs at most: rise over run"),
                    Field.object(
                            "bridge",
                            BRIDGE,
                            "How it crosses water and deep valleys; none to go around them"),
                    Field.object(
                            "tunnel",
                            TUNNEL,
                            "What lines and lights it where it passes deep under the ground"),
                    Field.object(
                            "stops",
                            STOPS,
                            "What stands beside it along the way, such as inns; none for nothing"),
                    Field.integer(
                            FIELD_PRIORITY,
                            0,
                            Integer.MIN_VALUE,
                            Integer.MAX_VALUE,
                            "When it is joined among the other kinds, low first, ties by ID; a"
                                    + " pair an earlier kind joined isn't joined again"),
                    Field.object(
                            FIELD_SETTLEMENTS,
                            ROAD_LEVELS,
                            "What differs with the world's settlements option"));

    /** A structure set. */
    public static final Schema STRUCTURE_SET =
            Schema.of(
                    "structure set",
                    WorldgenFields.objects(
                            "structures", STRUCTURE_ENTRY, "The structures, chosen by weight"),
                    Field.integer(
                                    FIELD_SPACING,
                                    256,
                                    1,
                                    Integer.MAX_VALUE,
                                    "Its cells' size across, in blocks")
                            .asRequired(),
                    Field.integer(
                            FIELD_SEPARATION,
                            0,
                            0,
                            Integer.MAX_VALUE,
                            "How far apart structures in neighboring cells keep, in blocks"),
                    Field.number(FIELD_CHANCE, 1, 0, 1, "How likely each cell is to try one"),
                    Field.union(
                                    FIELD_BIOMES,
                                    "The biomes it is in: an ID or #tag, or a list of them",
                                    Field.reference(
                                            "id",
                                            WorldgenFields.folder(Kind.BIOME),
                                            null,
                                            DESC_BIOME),
                                    Field.textList(
                                            "list", WorldgenFields.folder(Kind.BIOME), "Biomes"))
                            .asRequired(),
                    Field.numbers(
                            FIELD_Y_RANGE,
                            List.of(
                                    (double) DEFAULT_STRUCTURE_MIN_Y,
                                    (double) DEFAULT_STRUCTURE_MAX_Y),
                            "The heights its anchors may be at, lowest first; the search for"
                                    + " the ground starts at the top"),
                    Field.integer(
                            FIELD_PRIORITY,
                            0,
                            Integer.MIN_VALUE,
                            Integer.MAX_VALUE,
                            "When it is placed among the other sets, low first, ties by ID; later"
                                    + " sets' structures give way to it"),
                    Field.object(
                            FIELD_SETTLEMENTS,
                            SET_LEVELS,
                            "Marks its structures as places people live: left out of worlds"
                                    + " without settlements, and what differs in sparse and"
                                    + " dense ones"));

    /** What a style changes. */
    public static final String FIELD_FROM = "from";

    /** What a style uses instead. */
    public static final String FIELD_TO = "to";

    /** A material set a style uses in place of another. */
    static final Schema STYLE_MATERIALS =
            Schema.of(
                    "style materials",
                    WorldgenFields.id(FIELD_FROM, Kind.MATERIAL_SET, "The set buildings name"),
                    WorldgenFields.id(FIELD_TO, Kind.MATERIAL_SET, "The set used instead"));

    /** A block a style uses in place of another. */
    static final Schema STYLE_BLOCK =
            Schema.of(
                    "style block",
                    WorldgenFields.block(FIELD_FROM, "The block templates and foundations name"),
                    WorldgenFields.block(
                            FIELD_TO, "The block used instead, with the other's states"));

    /** How what people build looks in some biomes. */
    public static final Schema SETTLEMENT_STYLE =
            Schema.of(
                    "settlement style",
                    Field.union(
                                    FIELD_BIOMES,
                                    "The biomes it is for: an ID or #tag, or a list of them; no"
                                            + " two styles share one",
                                    Field.reference(
                                            "id",
                                            WorldgenFields.folder(Kind.BIOME),
                                            null,
                                            DESC_BIOME),
                                    Field.textList(
                                            "list", WorldgenFields.folder(Kind.BIOME), "Biomes"))
                            .asRequired(),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "materials",
                                    STYLE_MATERIALS,
                                    "The material sets buildings use instead of their own")),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "blocks",
                                    STYLE_BLOCK,
                                    "The blocks templates, foundations and squares use instead of"
                                            + " their own")),
                    WorldgenFields.optional(
                            roof(
                                    BuildingPlan.Roof.GABLE.getId(),
                                    "Its buildings' roofs; each building's own when not given")),
                    WorldgenFields.optional(
                            Field.integer(
                                    FIELD_RAISE,
                                    0,
                                    0,
                                    BuildingPlan.MAX_RAISE,
                                    "How high its buildings stand on posts, in blocks; each"
                                            + " building's own when not given")),
                    WorldgenFields.optional(
                            WorldgenFields.objects(
                                    "rooms",
                                    STYLE_ROOM,
                                    "More kinds its buildings' rooms are chosen from")));

    /**
     * A field naming a roof's shape.
     *
     * @param fallback The shape when it isn't given.
     * @param description What it is.
     * @return The field.
     */
    private static Field roof(@NonNull String fallback, @NonNull String description) {
        return Field.choice(
                FIELD_ROOF,
                fallback,
                description,
                Arrays.stream(BuildingPlan.Roof.values())
                        .map(BuildingPlan.Roof::getId)
                        .toArray(String[]::new));
    }

    /**
     * The levels of settlement that can differ from the way a file is written, which is the normal
     * one.
     *
     * @param level A level's fields.
     * @return The schema.
     */
    private static Schema levels(@NonNull Schema level) {
        return Schema.of(
                FIELD_SETTLEMENTS,
                Field.object(Settlements.SPARSE.getId(), level, "In a sparsely settled world"),
                Field.object(Settlements.DENSE.getId(), level, "In a densely settled world"));
    }

    /**
     * A material set's fields: one block per role.
     *
     * @return The schema.
     */
    private static Schema materialSet() {
        final List<Field> fields = new ArrayList<>();
        for (String role : BuildingPlan.MaterialSet.ROLES) {
            Field field =
                    Field.text(
                            role,
                            null,
                            "The " + role.replace('_', ' ') + " block, maybe with states");
            if (BuildingPlan.MaterialSet.WALL.equals(role)
                    || BuildingPlan.MaterialSet.FLOOR.equals(role)) {
                field = field.asRequired();
            }
            fields.add(field);
        }
        return Schema.of("material set", fields.toArray(new Field[0]));
    }

    /** Not made. */
    private WorldgenSchemas() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * A block rule's fields, for rules holding rules.
     *
     * @return The schema.
     */
    private static Schema rule() {
        return RULE;
    }

    /**
     * Block rules' fields, for rules holding rules.
     *
     * @return The schema.
     */
    private static Schema rules() {
        return BLOCK_RULES;
    }

    /**
     * What a kind's file is, as one field: an object of the kind's schema, a typed object, or for
     * densities a density value.
     *
     * @param kind The kind.
     * @return The field, named after the kind.
     */
    public static Field root(@NonNull Kind kind) {
        final String name = kind.getFolder();
        return switch (kind) {
            case NOISE -> Field.typed(name, WorldgenTypes.NOISE, "A noise");
            case DENSITY -> WorldgenFields.density(name, "A density value");
            case PARAMETER -> Field.object(name, PARAMETER, "A parameter");
            case TERRAIN_STYLE -> Field.object(name, TERRAIN_STYLE, "A terrain style");
            case BIOME -> Field.object(name, BIOME, DESC_BIOME);
            case BLOCK_RULES -> Field.object(name, BLOCK_RULES, "Block rules");
            case FLUIDS -> Field.typed(name, WorldgenTypes.FLUIDS, "Fluids");
            case TREE_SPECIES -> Field.object(name, TREE_SPECIES, "A tree species");
            case FEATURE -> Field.typed(name, FEATURE_TYPES, "A feature");
            case PLACED_FEATURE -> Field.object(name, PLACED_FEATURE, "A placed feature");
            case WORLD_TYPE -> Field.object(name, WORLD_TYPE, "A world type");
            case TEMPLATE -> Field.object(name, TEMPLATE, "A template");
            case MATERIAL_SET -> Field.object(name, MATERIAL_SET, "A material set");
            case ROOM -> Field.object(name, ROOM, "A room kind");
            case BUILDING -> Field.object(name, BUILDING, "A building");
            case STRUCTURE -> Field.object(name, STRUCTURE, "A structure");
            case STRUCTURE_SET -> Field.object(name, STRUCTURE_SET, "A structure set");
            case SETTLEMENT_STYLE -> Field.object(name, SETTLEMENT_STYLE, "A settlement style");
            case ROAD -> Field.object(name, ROAD, "A kind of road");
        };
    }
}
