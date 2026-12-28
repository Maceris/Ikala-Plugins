package com.ikalagaming.factory.world.gen.data;

import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_ANCHOR;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_BIOMES;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_BLOCK;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CARVE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CENTER;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CHANCE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_COUNT;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_MIN_AIR;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_PRIORITY;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_RADIUS;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_SPACING;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_TEMPLATE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_WEIGHT;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_Y_RANGE;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.*;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.*;
import java.util.function.BiFunction;

/**
 * The part of a {@link WorldgenCompiler} that reads structures and what they are made of:
 * templates, buildings, groups, villages, the sets that place them, the roads between them and the
 * styles that change them.
 */
public final class StructureCompiler {

    /** The message when a building can't be put together. */
    private static final String ERROR_BAD_BUILDING = "WORLDGEN_BAD_BUILDING";

    /** The message when a structure file is bad. */
    private static final String ERROR_BAD_STRUCTURE = "WORLDGEN_BAD_STRUCTURE";

    /** The structure type built from one template. */
    public static final String STRUCTURE_TEMPLATE = "template";

    /** The structure type put together from a building. */
    public static final String STRUCTURE_BUILDING = "building";

    /** The structure type that places several structures together. */
    public static final String STRUCTURE_GROUP = "group";

    /** The structure type that lays out a village. */
    public static final String STRUCTURE_VILLAGE = "village";

    /** Furniture against a wall. */
    public static final String PLACE_WALL = "wall";

    /** Furniture in a corner. */
    public static final String PLACE_CORNER = "corner";

    /** Furniture away from the walls. */
    public static final String PLACE_MIDDLE = "middle";

    /** How many numbers an anchor's cell has. */
    private static final int ANCHOR_AXES = 3;

    /** A structure turned a random quarter turn. */
    public static final String ROTATION_RANDOM = "random";

    /** A structure that faces the way it was saved. */
    public static final String ROTATION_NONE = "none";

    /** The template character that keeps whatever is there. */
    public static final char TEMPLATE_KEEP = ' ';

    /** How a template palette names air. */
    public static final String TEMPLATE_AIR = "air";

    /** What opens a block's states in a template palette, as in {@code id[key=value]}. */
    private static final char STATES_OPEN = '[';

    /** What closes a block's states. */
    private static final char STATES_CLOSE = ']';

    /** Compiles the files, and everything that isn't a structure. */
    private final WorldgenCompiler compiler;

    /** How settled the world is. */
    private final Settlements settlements;

    /** The structure sets that are places people live, by ID. */
    private final Set<String> settled = new HashSet<>();

    /** The settlement styles already reported for sharing a biome. */
    private final Set<String> clashes = new HashSet<>();

    /**
     * Set up the part that reads structures.
     *
     * @param compiler The compiler it is part of.
     * @param settlements How settled the world is.
     */
    StructureCompiler(@NonNull WorldgenCompiler compiler, @NonNull Settlements settlements) {
        this.compiler = compiler;
        this.settlements = settlements;
    }

    /**
     * Whether a structure set is a place people live.
     *
     * @param set The set's ID, once compiled.
     * @return True if it is.
     */
    boolean isSettled(@NonNull String set) {
        return settled.contains(set);
    }

    /**
     * Every settlement style for any of some biomes, leaving out one that shares a biome with one
     * before it.
     *
     * @param biomeIds The biomes.
     * @return The styles, by ID.
     */
    List<SettlementStyle> styles(Set<String> biomeIds) {
        final List<SettlementStyle> out = new ArrayList<>();
        final List<WorldgenData.DataFile> files =
                new ArrayList<>(compiler.getData().all(Kind.SETTLEMENT_STYLE));
        files.sort(Comparator.comparing(WorldgenData.DataFile::id));
        for (WorldgenData.DataFile file : files) {
            final SettlementStyle style = settlementStyle(file.id(), null).orElse(null);
            if (style == null || Collections.disjoint(style.biomes(), biomeIds)) {
                continue;
            }
            SettlementStyle rival = null;
            for (SettlementStyle other : out) {
                if (!Collections.disjoint(style.biomes(), other.biomes())) {
                    rival = other;
                }
            }
            if (rival == null) {
                out.add(style);
            } else if (clashes.add(style.id())) {
                final Set<String> shared = new TreeSet<>(style.biomes());
                shared.retainAll(rival.biomes());
                compiler.report(
                        WorldgenCompiler.label(Kind.SETTLEMENT_STYLE, style.id()),
                        FIELD_BIOMES,
                        Diagnostic.Severity.ERROR,
                        "WORLDGEN_STYLE_CLASH",
                        rival.id(),
                        String.join(", ", shared));
            }
        }
        return List.copyOf(out);
    }

    /**
     * A settlement style file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The style, if the file is good.
     */
    public Optional<SettlementStyle> settlementStyle(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.SETTLEMENT_STYLE, id, from, root -> buildStyle(id, root));
    }

    /**
     * Build a settlement style: what it changes, and the biomes it changes it in.
     *
     * @param id The ID.
     * @param root The file.
     * @return The style, or null after an error.
     */
    private SettlementStyle buildStyle(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.SETTLEMENT_STYLE);
        boolean good = true;
        final Map<String, BuildingPlan.MaterialSet> materials = new HashMap<>();
        for (FieldReader entry : entries(root, "materials")) {
            entry.warnUnknownFields(WorldgenSchemas.STYLE_MATERIALS);
            final FieldReader fromField = entry.get(WorldgenSchemas.FIELD_FROM);
            final FieldReader toField = entry.get(WorldgenSchemas.FIELD_TO);
            final Optional<BuildingPlan.MaterialSet> before =
                    materialSet(fromField.string(), fromField);
            final Optional<BuildingPlan.MaterialSet> after = materialSet(toField.string(), toField);
            if (before.isEmpty() || after.isEmpty()) {
                good = false;
            } else {
                materials.put(before.get().id(), after.get());
            }
        }
        final Map<String, String> blocks = new HashMap<>();
        for (FieldReader entry : entries(root, "blocks")) {
            entry.warnUnknownFields(WorldgenSchemas.STYLE_BLOCK);
            blocks.put(
                    stateBlock(entry.get(WorldgenSchemas.FIELD_FROM)).getName(),
                    stateBlock(entry.get(WorldgenSchemas.FIELD_TO)).getName());
        }
        final Weighted<BuildingPlan.RoomKind> kinds =
                weighted(entries(root, "rooms"), WorldgenSchemas.STYLE_ROOM, this::room);
        good &= kinds.good();
        final Set<String> biomes = compiler.biomeSet(root.get(FIELD_BIOMES));
        final BuildingPlan.Roof roof = roof(root, null);
        if (!good) {
            return null;
        }
        try {
            return new SettlementStyle(
                    id,
                    biomes,
                    materials,
                    blocks,
                    roof,
                    root.get(WorldgenSchemas.FIELD_RAISE).integer(-1),
                    kinds.things(),
                    kinds.weights());
        } catch (IllegalArgumentException e) {
            root.error(ERROR_BAD_BUILDING, e.getMessage());
            return null;
        }
    }

    /**
     * A list of objects, or none if it isn't given.
     *
     * @param field The field holding the list.
     * @param name The list's name.
     * @return Its entries.
     */
    private static List<FieldReader> entries(FieldReader field, String name) {
        return field.has(name) ? field.get(name).list() : List.of();
    }

    /**
     * Read a roof's shape.
     *
     * @param root The file it is in.
     * @param fallback The shape when it isn't given, or null.
     * @return The shape.
     */
    private static BuildingPlan.Roof roof(FieldReader root, BuildingPlan.Roof fallback) {
        final FieldReader field = root.get(WorldgenSchemas.FIELD_ROOF);
        if (!field.exists()) {
            return fallback;
        }
        final BuildingPlan.Roof roof = BuildingPlan.Roof.named(field.string(), null);
        if (roof == null) {
            field.error(
                    WorldgenCompiler.ERROR_UNKNOWN_TYPE,
                    field.string(),
                    String.join(
                            ", ",
                            Arrays.stream(BuildingPlan.Roof.values())
                                    .map(BuildingPlan.Roof::getId)
                                    .toList()));
            return fallback;
        }
        return roof;
    }

    /**
     * A template file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The template, if the file is good.
     */
    public Optional<Template> template(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.TEMPLATE, id, from, root -> buildTemplate(id, root));
    }

    /**
     * Build a template: a palette of one-character keys, and its layers from the bottom up, each a
     * list of rows from north to south, each row's characters from west to east. A space keeps what
     * is there.
     *
     * @param id The ID.
     * @param root The file.
     * @return The template, or null after an error.
     */
    private Template buildTemplate(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.TEMPLATE);
        final Map<Character, Block> palette = new HashMap<>();
        for (FieldReader entry : root.get("palette").list()) {
            entry.warnUnknownFields(WorldgenSchemas.PALETTE_ENTRY);
            final FieldReader keyField = entry.get("key");
            final String key = keyField.string();
            if (key.length() != 1 || key.charAt(0) == TEMPLATE_KEEP) {
                keyField.error("WORLDGEN_PALETTE_KEY");
                continue;
            }
            palette.put(key.charAt(0), stateBlock(entry.get(FIELD_BLOCK)));
        }
        final List<FieldReader> layers = root.get("layers").list();
        if (layers.isEmpty()) {
            root.get("layers").error(WorldgenCompiler.ERROR_EMPTY_LIST);
            return null;
        }
        final List<List<String>> rows = new ArrayList<>();
        for (FieldReader layer : layers) {
            layer.warnUnknownFields(WorldgenSchemas.TEMPLATE_LAYER);
            rows.add(layer.get("rows").strings());
        }
        final int sizeY = rows.size();
        final int sizeZ = rows.getFirst().size();
        final int sizeX = sizeZ == 0 ? 0 : rows.getFirst().getFirst().length();
        final Block[] cells = new Block[Math.max(0, sizeX * sizeY * sizeZ)];
        boolean good = sizeX > 0;
        for (int y = 0; y < sizeY; ++y) {
            final List<String> layer = rows.get(y);
            final FieldReader layerField = layers.get(y).get("rows");
            if (layer.size() != sizeZ
                    || layer.stream().anyMatch(row -> row.length() != sizeX)
                    || sizeX == 0) {
                layerField.error("WORLDGEN_TEMPLATE_ROWS", y, sizeZ, sizeX);
                good = false;
                continue;
            }
            for (int z = 0; z < sizeZ; ++z) {
                final String row = layer.get(z);
                for (int x = 0; x < sizeX; ++x) {
                    final char key = row.charAt(x);
                    if (key == TEMPLATE_KEEP) {
                        continue;
                    }
                    final Block block = palette.get(key);
                    if (block == null) {
                        layerField.error("WORLDGEN_TEMPLATE_KEY", String.valueOf(key), y);
                        good = false;
                        continue;
                    }
                    cells[(y * sizeZ + z) * sizeX + x] = block;
                }
            }
        }
        final List<Template.Anchor> anchors = new ArrayList<>();
        if (root.has("anchors")) {
            for (FieldReader entry : root.get("anchors").list()) {
                entry.warnUnknownFields(WorldgenSchemas.TEMPLATE_ANCHOR);
                final double[] at = entry.get("at").numbers(ANCHOR_AXES);
                anchors.add(
                        new Template.Anchor(
                                entry.get("name").string(), (int) at[0], (int) at[1], (int) at[2]));
            }
        }
        if (!good) {
            return null;
        }
        try {
            return new Template(
                    id, sizeX, sizeY, sizeZ, root.get("ground").integer(0), cells, anchors);
        } catch (IllegalArgumentException e) {
            root.error("WORLDGEN_BAD_TEMPLATE", e.getMessage());
            return null;
        }
    }

    /**
     * Read a block that may name states, like {@code lotomation:oak_stairs[facing=north]}.
     *
     * @param reader The value.
     * @return The block, with its state data; air after an error.
     */
    private Block stateBlock(@NonNull FieldReader reader) {
        final String text = reader.string();
        if (TEMPLATE_AIR.equals(text)) {
            return World.AIR;
        }
        final int open = text.indexOf(STATES_OPEN);
        if (open < 0) {
            return compiler.block(reader);
        }
        final String name = text.substring(0, open);
        if (text.charAt(text.length() - 1) != STATES_CLOSE) {
            reader.error("WORLDGEN_BAD_BLOCK_STATES", text);
            return World.AIR;
        }
        final Map<String, String> values;
        try {
            values = StateList.parse(text.substring(open + 1, text.length() - 1));
        } catch (IllegalArgumentException e) {
            reader.error("WORLDGEN_BAD_BLOCK_STATES", text);
            return World.AIR;
        }
        return compiler.isBlock(reader, name) ? new Block(name, StateList.node(values)) : World.AIR;
    }

    /**
     * A structure file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The structure, if the file is good.
     */
    public Optional<Structure> structure(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.STRUCTURE, id, from, root -> buildStructure(id, root));
    }

    /**
     * Build a structure: a template, the ground it needs and how it fits itself to it.
     *
     * @param id The ID.
     * @param root The file.
     * @return The structure, or null after an error.
     */
    private Structure buildStructure(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.STRUCTURE);
        final FieldReader typeField = root.get(WorldgenCompiler.KEY_TYPE);
        final String type = typeField.string();
        Optional<Template> template = Optional.empty();
        Optional<BuildingPlan> building = Optional.empty();
        StructureGroup group = null;
        StructureVillage village = null;
        if (STRUCTURE_TEMPLATE.equals(type)) {
            final FieldReader templateField = root.get(FIELD_TEMPLATE);
            template = template(templateField.string(), templateField);
        } else if (STRUCTURE_BUILDING.equals(type)) {
            final FieldReader buildingField = root.get("building");
            building = building(buildingField.string(), buildingField);
        } else if (STRUCTURE_GROUP.equals(type)) {
            group = group(root.get(STRUCTURE_GROUP));
            if (group == null) {
                return null;
            }
        } else if (STRUCTURE_VILLAGE.equals(type)) {
            village = village(root.get(STRUCTURE_VILLAGE));
            if (village == null) {
                return null;
            }
        } else {
            if (!type.isEmpty()) {
                typeField.error(
                        WorldgenCompiler.ERROR_UNKNOWN_TYPE,
                        type,
                        String.join(
                                ", ",
                                STRUCTURE_TEMPLATE,
                                STRUCTURE_BUILDING,
                                STRUCTURE_GROUP,
                                STRUCTURE_VILLAGE));
            }
            return null;
        }
        final FieldReader rotationField = root.get("rotation");
        final String rotation = rotationField.string(ROTATION_RANDOM);
        if (!ROTATION_RANDOM.equals(rotation) && !ROTATION_NONE.equals(rotation)) {
            rotationField.error(
                    WorldgenCompiler.ERROR_UNKNOWN_TYPE,
                    rotation,
                    ROTATION_RANDOM + ", " + ROTATION_NONE);
        }
        final FieldReader anchor = root.get(FIELD_ANCHOR);
        anchor.warnUnknownFields(WorldgenSchemas.STRUCTURE_ANCHOR);
        final FieldReader adapt = root.get("adapt");
        adapt.warnUnknownFields(WorldgenSchemas.ADAPT);
        final FieldReader foundation = adapt.get("foundation");
        foundation.warnUnknownFields(WorldgenSchemas.FOUNDATION);
        final FieldReader carve = adapt.get(FIELD_CARVE);
        carve.warnUnknownFields(WorldgenSchemas.CARVE);
        final FieldReader budget = adapt.get("budget");
        budget.warnUnknownFields(WorldgenSchemas.BUDGET);
        final Block foundationBlock =
                foundation.has(FIELD_BLOCK) ? stateBlock(foundation.get(FIELD_BLOCK)) : null;
        final int[] span =
                range(
                        anchor,
                        WorldgenSchemas.FIELD_HEIGHT_SPAN,
                        WorldgenSchemas.DEFAULT_HEIGHT_SPAN);
        if (span == null
                || template.isEmpty() && building.isEmpty() && group == null && village == null) {
            return null;
        }
        try {
            return new Structure(
                    id,
                    template.orElse(null),
                    building.orElse(null),
                    group,
                    village,
                    ROTATION_RANDOM.equals(rotation),
                    anchor.get(FIELD_MIN_AIR).integer(WorldgenSchemas.DEFAULT_MIN_AIR),
                    anchor.get("max_step").integer(WorldgenSchemas.DEFAULT_MAX_STEP),
                    span[0],
                    span[1],
                    foundationBlock,
                    foundation.get("max_depth").integer(WorldgenSchemas.DEFAULT_FOUNDATION_DEPTH),
                    carve.get("max_height").integer(WorldgenSchemas.DEFAULT_CARVE_HEIGHT),
                    budget.get("cut").integer(Integer.MAX_VALUE),
                    budget.get("fill").integer(Integer.MAX_VALUE),
                    root.get("clearance").integer(WorldgenSchemas.DEFAULT_CLEARANCE),
                    root.has("tags") ? new TreeSet<>(root.get("tags").strings()) : Set.of());
        } catch (IllegalArgumentException e) {
            root.error(ERROR_BAD_STRUCTURE, e.getMessage());
            return null;
        }
    }

    /**
     * Read a group: its middle, the pieces around it and its paths.
     *
     * @param field The group's field.
     * @return The group, or null after an error.
     */
    private StructureGroup group(@NonNull FieldReader field) {
        field.warnUnknownFields(WorldgenSchemas.GROUP);
        boolean good = true;
        Structure center = null;
        if (field.has(FIELD_CENTER)) {
            final FieldReader centerField = field.get(FIELD_CENTER);
            final Optional<Structure> found = structure(centerField.string(), centerField);
            good = found.isPresent();
            center = found.orElse(null);
        }
        final List<Structure> always = new ArrayList<>();
        for (FieldReader entry :
                field.has("always") ? field.get("always").list() : List.<FieldReader>of()) {
            final Optional<Structure> found = structure(entry.string(), entry);
            if (found.isEmpty()) {
                good = false;
            } else {
                always.add(found.get());
            }
        }
        final Weighted<Structure> pieces = structures(field, "pieces");
        good &= pieces.good();
        final int[] count =
                intRange(
                        field.get(FIELD_COUNT),
                        WorldgenSchemas.DEFAULT_GROUP_COUNT.getFirst().intValue(),
                        WorldgenSchemas.DEFAULT_GROUP_COUNT.get(1).intValue());
        final int[] radius =
                intRange(
                        field.get(FIELD_RADIUS),
                        WorldgenSchemas.DEFAULT_GROUP_RADIUS.getFirst().intValue(),
                        WorldgenSchemas.DEFAULT_GROUP_RADIUS.get(1).intValue());
        final Block path = field.has("path") ? stateBlock(field.get("path")) : null;
        if (!good || count == null || radius == null) {
            return null;
        }
        try {
            return new StructureGroup(
                    center,
                    always,
                    pieces.things(),
                    pieces.weights(),
                    count[0],
                    count[1],
                    radius[0],
                    radius[1],
                    field.get("gap").integer(WorldgenSchemas.DEFAULT_GROUP_GAP),
                    path,
                    field.get("path_width").integer(WorldgenSchemas.DEFAULT_PATH_WIDTH),
                    optionalBlock(field, WorldgenSchemas.FIELD_STEPS));
        } catch (IllegalArgumentException e) {
            field.error(ERROR_BAD_STRUCTURE, e.getMessage());
            return null;
        }
    }

    /**
     * A material set file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The set, if the file is good.
     */
    public Optional<BuildingPlan.MaterialSet> materialSet(@NonNull String id, FieldReader from) {
        return compiler.compileFile(
                Kind.MATERIAL_SET, id, from, root -> buildMaterialSet(id, root));
    }

    /**
     * Build a material set: a block for each role a building's blocks play.
     *
     * @param id The ID.
     * @param root The file.
     * @return The set, or null after an error.
     */
    private BuildingPlan.MaterialSet buildMaterialSet(
            @NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.MATERIAL_SET);
        final Map<String, Block> blocks = new HashMap<>();
        for (String role : BuildingPlan.MaterialSet.ROLES) {
            if (root.has(role)) {
                blocks.put(role, stateBlock(root.get(role)));
            }
        }
        try {
            return new BuildingPlan.MaterialSet(id, blocks);
        } catch (IllegalArgumentException e) {
            root.error(ERROR_BAD_BUILDING, e.getMessage());
            return null;
        }
    }

    /**
     * A room kind file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The room kind, if the file is good.
     */
    public Optional<BuildingPlan.RoomKind> room(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.ROOM, id, from, root -> buildRoom(id, root));
    }

    /**
     * Build a room kind: how much floor it takes and the furniture that goes in it.
     *
     * @param id The ID.
     * @param root The file.
     * @return The room kind, or null after an error.
     */
    private BuildingPlan.RoomKind buildRoom(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.ROOM);
        final List<BuildingPlan.Furnishing> items = new ArrayList<>();
        boolean good = true;
        for (FieldReader entry : root.get("items").list()) {
            entry.warnUnknownFields(WorldgenSchemas.FURNISHING);
            final FieldReader templateField = entry.get(FIELD_TEMPLATE);
            final Optional<Template> template = template(templateField.string(), templateField);
            final BuildingPlan.Place place =
                    switch (entry.get("place").string(PLACE_WALL)) {
                        case PLACE_CORNER -> BuildingPlan.Place.CORNER;
                        case PLACE_MIDDLE -> BuildingPlan.Place.MIDDLE;
                        default -> BuildingPlan.Place.WALL;
                    };
            final int[] count = intRange(entry.get(FIELD_COUNT), 1, 1);
            if (template.isEmpty() || count == null) {
                good = false;
                continue;
            }
            try {
                items.add(new BuildingPlan.Furnishing(template.get(), place, count[0], count[1]));
            } catch (IllegalArgumentException e) {
                entry.error(ERROR_BAD_BUILDING, e.getMessage());
                good = false;
            }
        }
        final int[] area = intRange(root.get("area"), 0, Integer.MAX_VALUE);
        if (!good || area == null) {
            return null;
        }
        try {
            return new BuildingPlan.RoomKind(
                    id, area[0], area[1], items, root.get(WorldgenSchemas.FIELD_OPEN).bool(false));
        } catch (IllegalArgumentException e) {
            root.error(ERROR_BAD_BUILDING, e.getMessage());
            return null;
        }
    }

    /**
     * Read a village: its green, its lanes and what stands along them.
     *
     * @param field The village's field.
     * @return The village, or null after an error.
     */
    private StructureVillage village(@NonNull FieldReader field) {
        field.warnUnknownFields(WorldgenSchemas.VILLAGE);
        final FieldReader centerField = field.get(FIELD_CENTER);
        final Optional<Structure> center = structure(centerField.string(), centerField);
        boolean good = center.isPresent();
        final List<Structure> around = new ArrayList<>();
        for (FieldReader entry :
                field.has("around") ? field.get("around").list() : List.<FieldReader>of()) {
            final Optional<Structure> found = structure(entry.string(), entry);
            if (found.isEmpty()) {
                good = false;
            } else {
                around.add(found.get());
            }
        }
        final Weighted<Structure> houses = structures(field, "houses");
        good &= houses.good();
        final Weighted<Structure> outskirts = structures(field, "outskirts");
        good &= outskirts.good();
        final Weighted<Structure> core = structures(field, "core");
        good &= core.good();
        final int[] houseCount = range(field, FIELD_COUNT, WorldgenSchemas.DEFAULT_VILLAGE_COUNT);
        final int[] outskirtCount =
                range(field, "outskirts_count", WorldgenSchemas.DEFAULT_OUTSKIRTS_COUNT);
        final int[] lanes = range(field, "lanes", WorldgenSchemas.DEFAULT_VILLAGE_LANES);
        final int[] length = range(field, "length", WorldgenSchemas.DEFAULT_LANE_LENGTH);
        final int[] branches = range(field, "branches", WorldgenSchemas.DEFAULT_VILLAGE_BRANCHES);
        final int[] branchLength =
                range(field, "branch_length", WorldgenSchemas.DEFAULT_BRANCH_LENGTH);
        final Block lane = stateBlock(field.get("lane"));
        final Block path = field.has("path") ? stateBlock(field.get("path")) : null;
        final Block square = field.has("square") ? stateBlock(field.get("square")) : null;
        final Block squareSteps =
                field.has("square_steps") ? stateBlock(field.get("square_steps")) : null;
        final Block side = field.has("side_lane") ? stateBlock(field.get("side_lane")) : null;
        if (!good
                || houseCount == null
                || outskirtCount == null
                || lanes == null
                || length == null
                || branches == null
                || branchLength == null) {
            return null;
        }
        try {
            return new StructureVillage(
                    center.get(),
                    around,
                    field.get("green").integer(WorldgenSchemas.DEFAULT_VILLAGE_GREEN),
                    houses.things(),
                    houses.weights(),
                    houseCount[0],
                    houseCount[1],
                    outskirts.things(),
                    outskirts.weights(),
                    outskirtCount[0],
                    outskirtCount[1],
                    lanes[0],
                    lanes[1],
                    length[0],
                    length[1],
                    branches[0],
                    branches[1],
                    branchLength[0],
                    branchLength[1],
                    lane,
                    field.get("lane_width").integer(WorldgenSchemas.DEFAULT_LANE_WIDTH),
                    path,
                    field.get("path_width").integer(WorldgenSchemas.DEFAULT_VILLAGE_PATH_WIDTH),
                    field.get("gap").integer(WorldgenSchemas.DEFAULT_GROUP_GAP),
                    field.get("setback").integer(WorldgenSchemas.DEFAULT_SETBACK),
                    square,
                    side,
                    field.get("side_lane_width").integer(0),
                    core.things(),
                    core.weights(),
                    field.get("core_radius").integer(0),
                    field.get("core_gap")
                            .integer(field.get("gap").integer(WorldgenSchemas.DEFAULT_GROUP_GAP)),
                    squareSteps,
                    field.get("back_lanes").bool(false),
                    field.has(WorldgenSchemas.FIELD_WORKS)
                            ? works(field.get(WorldgenSchemas.FIELD_WORKS))
                            : null);
        } catch (IllegalArgumentException e) {
            field.error(ERROR_BAD_STRUCTURE, e.getMessage());
            return null;
        }
    }

    /**
     * Read how lanes get over rough ground.
     *
     * @param field The field.
     * @return The works.
     */
    private LaneWorks works(@NonNull FieldReader field) {
        field.warnUnknownFields(WorldgenSchemas.LANE_WORKS);
        return new LaneWorks(
                optionalBlock(field, WorldgenSchemas.FIELD_STEPS),
                stateBlock(field.get("fill")),
                optionalBlock(field, "deck"),
                optionalBlock(field, "railing"),
                field.get("max_bridge").integer(WorldgenSchemas.DEFAULT_MAX_BRIDGE),
                field.get("max_cut").integer(WorldgenSchemas.DEFAULT_MAX_CUT));
    }

    /**
     * Read a block that may be left out.
     *
     * @param field The field holding it.
     * @param name Its name.
     * @return The block, or null.
     */
    private Block optionalBlock(FieldReader field, String name) {
        return field.has(name) ? stateBlock(field.get(name)) : null;
    }

    /**
     * Read a list of structures chosen by weight, if it is there.
     *
     * @param field The field holding the list.
     * @param name The list's name.
     * @return The structures.
     */
    private Weighted<Structure> structures(FieldReader field, String name) {
        return weighted(entries(field, name), WorldgenSchemas.STRUCTURE_ENTRY, this::structure);
    }

    /**
     * Things chosen by weight, as read from a list.
     *
     * @param <T> The type of thing.
     * @param things The things.
     * @param weights How likely each is, in the same order.
     * @param good Whether every entry of the list could be read.
     */
    private record Weighted<T>(List<T> things, double[] weights, boolean good) {}

    /**
     * Read a list whose entries each name a thing by its ID, with how likely it is.
     *
     * @param <T> The type of thing.
     * @param entries The list's entries.
     * @param schema What an entry has.
     * @param find Finds a thing by its ID, reporting to the field it is given if there is none.
     * @return The things.
     */
    private static <T> Weighted<T> weighted(
            List<FieldReader> entries,
            Schema schema,
            BiFunction<String, FieldReader, Optional<T>> find) {
        final List<T> things = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        for (FieldReader entry : entries) {
            entry.warnUnknownFields(schema);
            final FieldReader idField = entry.get("id");
            final Optional<T> found = find.apply(idField.string(), idField);
            final double weight = WorldgenCompiler.weight(entry);
            if (found.isPresent() && !(weight <= 0)) {
                things.add(found.get());
                weights.add(weight);
            }
        }
        return new Weighted<>(
                things, WorldgenCompiler.array(weights), things.size() == entries.size());
    }

    /**
     * Read a whole number range, with a default.
     *
     * @param field The field holding it.
     * @param name Its name.
     * @param defaults Its default, lowest first.
     * @return The range, or null after an error.
     */
    private static int[] range(FieldReader field, String name, List<Double> defaults) {
        return intRange(
                field.get(name), defaults.getFirst().intValue(), defaults.get(1).intValue());
    }

    /**
     * A range of whole numbers, both ends included, or its default when not given.
     *
     * @param field The field.
     * @param least The default's low end.
     * @param most The default's high end.
     * @return The range, or null after an error.
     */
    private static int[] intRange(@NonNull FieldReader field, int least, int most) {
        if (!field.exists()) {
            return new int[] {least, most};
        }
        final double[] range = field.numbers(WorldgenCompiler.RANGE_LENGTH);
        if (range.length != WorldgenCompiler.RANGE_LENGTH || range[0] > range[1]) {
            field.error("WORLDGEN_BAD_RANGE");
            return null;
        }
        return new int[] {(int) range[0], (int) range[1]};
    }

    /**
     * A building file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The building, if the file is good.
     */
    public Optional<BuildingPlan> building(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.BUILDING, id, from, root -> buildBuilding(id, root));
    }

    /**
     * Build a building plan: its size, materials, rooms and windows.
     *
     * @param id The ID.
     * @param root The file.
     * @return The plan, or null after an error.
     */
    private BuildingPlan buildBuilding(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.BUILDING);
        final FieldReader materialsField = root.get("materials");
        final Optional<BuildingPlan.MaterialSet> materials =
                materialSet(materialsField.string(), materialsField);
        final FieldReader rooms = root.get("rooms");
        rooms.warnUnknownFields(WorldgenSchemas.ROOMS);
        final FieldReader firstField = rooms.get("first");
        final Optional<BuildingPlan.RoomKind> first = room(firstField.string(), firstField);
        final List<BuildingPlan.RoomKind> kinds = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        final List<Double> upperWeights = new ArrayList<>();
        boolean good = true;
        if (rooms.has("kinds")) {
            for (FieldReader entry : rooms.get("kinds").list()) {
                entry.warnUnknownFields(WorldgenSchemas.ROOM_ENTRY);
                final FieldReader idField = entry.get("id");
                final Optional<BuildingPlan.RoomKind> kind = room(idField.string(), idField);
                final FieldReader weightField = entry.get(FIELD_WEIGHT);
                final double weight = weightField.number(1);
                final double upper = entry.get(WorldgenSchemas.FIELD_UPPER_WEIGHT).number(weight);
                // Never on one of the ground or the upper storeys is fine, but not on both
                if (weight < 0 || upper < 0 || weight + upper == 0) {
                    weightField.error(WorldgenCompiler.ERROR_NOT_POSITIVE);
                    good = false;
                    continue;
                }
                if (kind.isEmpty()) {
                    good = false;
                    continue;
                }
                kinds.add(kind.get());
                weights.add(weight);
                upperWeights.add(upper);
            }
        }
        final int[] width = intRange(root.get("width"), 0, 0);
        final int[] depth = intRange(root.get("depth"), 0, 0);
        final int[] storeys = intRange(root.get("storeys"), 1, 1);
        if (!good
                || materials.isEmpty()
                || first.isEmpty()
                || width == null
                || depth == null
                || storeys == null) {
            return null;
        }
        try {
            return new BuildingPlan(
                    width,
                    depth,
                    storeys,
                    root.get("storey_height").integer(WorldgenSchemas.DEFAULT_STOREY_HEIGHT),
                    materials.get(),
                    rooms.get("min_size").integer(BuildingPlan.MIN_ROOM),
                    rooms.get("max_size").integer(BuildingPlan.MAX_ACROSS),
                    rooms.get("split_chance").number(WorldgenSchemas.DEFAULT_SPLIT_CHANCE),
                    first.get(),
                    kinds,
                    WorldgenCompiler.array(weights),
                    WorldgenCompiler.array(upperWeights),
                    root.get("window_spacing").integer(WorldgenSchemas.DEFAULT_WINDOW_SPACING),
                    root.get("households").integer(0),
                    root.get("households_per_storey").integer(0),
                    roof(root, BuildingPlan.Roof.GABLE),
                    root.get(WorldgenSchemas.FIELD_RAISE).integer(0));
        } catch (IllegalArgumentException e) {
            root.error(ERROR_BAD_BUILDING, e.getMessage());
            return null;
        }
    }

    /**
     * A road file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The kind of road, if the file is good.
     */
    public Optional<RoadKind> road(@NonNull String id, FieldReader from) {
        return compiler.compileFile(Kind.ROAD, id, from, root -> buildRoad(id, root));
    }

    /**
     * Read a road's stops: what they can be, by weight, and how far apart they are.
     *
     * @param field The stops field.
     * @return The stops, or null after an error.
     */
    private RoadKind.Stops roadStops(@NonNull FieldReader field) {
        field.warnUnknownFields(WorldgenSchemas.STOPS);
        final List<Structure> structures = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        final List<RoadKind.Place> places = new ArrayList<>();
        boolean good = true;
        for (FieldReader entry : field.get("structures").list()) {
            entry.warnUnknownFields(WorldgenSchemas.STOP_ENTRY);
            final FieldReader idField = entry.get("id");
            final Optional<Structure> structure = structure(idField.string(), idField);
            final double weight = WorldgenCompiler.weight(entry);
            if (weight <= 0 || structure.isEmpty()) {
                good = false;
                continue;
            }
            structures.add(structure.get());
            weights.add(weight);
            places.add(
                    switch (entry.get("at").string(WorldgenSchemas.STOP_ANYWHERE)) {
                        case WorldgenSchemas.STOP_CROSSING -> RoadKind.Place.CROSSING;
                        case WorldgenSchemas.STOP_BRIDGE -> RoadKind.Place.BRIDGE;
                        case WorldgenSchemas.STOP_PASS -> RoadKind.Place.PASS;
                        case WorldgenSchemas.STOP_END -> RoadKind.Place.END;
                        default -> RoadKind.Place.ANYWHERE;
                    });
        }
        if (good && structures.isEmpty()) {
            field.get("structures").error(WorldgenCompiler.ERROR_EMPTY_LIST);
            return null;
        }
        // Stops at the ends alone aren't spread along the road
        final boolean ends = places.stream().allMatch(place -> place == RoadKind.Place.END);
        final double[] spacing =
                good && ends && !field.has(FIELD_SPACING)
                        ? new double[] {1, 1}
                        : field.get(FIELD_SPACING).numbers(WorldgenCompiler.RANGE_LENGTH);
        if (!good) {
            return null;
        }
        try {
            return new RoadKind.Stops(
                    structures,
                    WorldgenCompiler.array(weights),
                    places,
                    (int) spacing[0],
                    (int) spacing[1]);
        } catch (IllegalArgumentException e) {
            field.error("WORLDGEN_BAD_ROAD", e.getMessage());
            return null;
        }
    }

    /**
     * Build a kind of road: which settlements it joins and what it is made of.
     *
     * @param id The ID.
     * @param root The file.
     * @return The kind, or null after an error.
     */
    private RoadKind buildRoad(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.ROAD);
        boolean good = true;
        final List<String> sites = new ArrayList<>();
        final List<String> to = new ArrayList<>();
        for (String field : List.of("sites", "to")) {
            if (!root.has(field)) {
                continue;
            }
            final FieldReader list = root.get(field);
            for (String set : list.strings()) {
                if (structureSet(set, list).isEmpty()) {
                    good = false;
                }
                ("sites".equals(field) ? sites : to).add(set);
            }
        }
        final Block surface = stateBlock(root.get("surface"));
        final Block edge = root.has("edge") ? stateBlock(root.get("edge")) : null;
        final Block fill = stateBlock(root.get("fill"));
        RoadKind.Bridge bridge = null;
        if (root.has("bridge")) {
            final FieldReader field = root.get("bridge");
            field.warnUnknownFields(WorldgenSchemas.BRIDGE);
            bridge =
                    new RoadKind.Bridge(
                            stateBlock(field.get("deck")),
                            stateBlock(field.get("pier")),
                            field.has("railing") ? stateBlock(field.get("railing")) : null,
                            field.get("max_span").integer(WorldgenSchemas.DEFAULT_BRIDGE_SPAN));
        }
        RoadKind.Tunnel tunnel = null;
        if (root.has("tunnel")) {
            final FieldReader field = root.get("tunnel");
            field.warnUnknownFields(WorldgenSchemas.TUNNEL);
            tunnel =
                    new RoadKind.Tunnel(
                            field.has("lining") ? stateBlock(field.get("lining")) : null,
                            field.has("light") ? stateBlock(field.get("light")) : null,
                            field.get("light_spacing")
                                    .integer(WorldgenSchemas.DEFAULT_LIGHT_SPACING));
        }
        final RoadKind.Stops stops = root.has("stops") ? roadStops(root.get("stops")) : null;
        if (root.has("stops") && stops == null) {
            good = false;
        }
        final RoadKind.Link link =
                "nearest".equals(root.get("link").string(WorldgenSchemas.LINK_NEIGHBORS))
                        ? RoadKind.Link.NEAREST
                        : RoadKind.Link.NEIGHBORS;
        final int maxLength =
                root.get(WorldgenSchemas.FIELD_MAX_LENGTH)
                        .integer(WorldgenSchemas.DEFAULT_ROAD_LENGTH);
        final FieldReader levels = root.get(WorldgenSchemas.FIELD_SETTLEMENTS);
        if (levels.exists()) {
            levels.warnUnknownFields(WorldgenSchemas.ROAD_LEVELS);
        }
        final RoadLevel sparse = roadLevel(levels, Settlements.SPARSE, maxLength, stops);
        final RoadLevel dense = roadLevel(levels, Settlements.DENSE, maxLength, stops);
        if (!good || sparse == null || dense == null) {
            return null;
        }
        final RoadLevel level =
                switch (settlements) {
                    case SPARSE -> sparse;
                    case DENSE -> dense;
                    case NONE, NORMAL -> new RoadLevel(maxLength, stops);
                };
        try {
            return new RoadKind(
                    id,
                    sites,
                    link,
                    to,
                    level.maxLength(),
                    root.get("width").integer(WorldgenSchemas.DEFAULT_ROAD_WIDTH),
                    surface,
                    edge,
                    fill,
                    root.get("max_grade").number(WorldgenSchemas.DEFAULT_ROAD_GRADE),
                    bridge,
                    tunnel,
                    level.stops(),
                    root.get(FIELD_PRIORITY).integer(0),
                    WorldgenHash.seed(compiler.getSeed(), Kind.ROAD.getFolder() + "/" + id));
        } catch (IllegalArgumentException e) {
            root.error("WORLDGEN_BAD_ROAD", e.getMessage());
            return null;
        }
    }

    /**
     * What of a road differs with the level of settlement.
     *
     * @param maxLength The longest it runs.
     * @param stops Its stops, or null.
     */
    private record RoadLevel(int maxLength, RoadKind.Stops stops) {}

    /**
     * Read how a road runs at a level of settlement. Every level is read whichever the world has,
     * so a mistake in one shows in all.
     *
     * @param levels The road's {@code settlements} field.
     * @param at The level.
     * @param maxLength The road's own longest.
     * @param stops The road's own stops, or null.
     * @return How it runs, or null after an error.
     */
    private RoadLevel roadLevel(
            @NonNull FieldReader levels,
            @NonNull Settlements at,
            int maxLength,
            RoadKind.Stops stops) {
        if (!levels.exists() || !levels.has(at.getId())) {
            return new RoadLevel(maxLength, stops);
        }
        final FieldReader field = levels.get(at.getId());
        field.warnUnknownFields(WorldgenSchemas.ROAD_LEVEL);
        final int length = field.get(WorldgenSchemas.FIELD_MAX_LENGTH).integer(maxLength);
        if (length < 1) {
            field.get(WorldgenSchemas.FIELD_MAX_LENGTH).error(WorldgenCompiler.ERROR_NOT_POSITIVE);
            return null;
        }
        if (stops == null || !field.has(WorldgenSchemas.FIELD_STOP_SPACING)) {
            return new RoadLevel(length, stops);
        }
        final FieldReader spacingField = field.get(WorldgenSchemas.FIELD_STOP_SPACING);
        final double[] spacing = spacingField.numbers(WorldgenCompiler.RANGE_LENGTH);
        try {
            return new RoadLevel(
                    length,
                    new RoadKind.Stops(
                            stops.structures(),
                            stops.weights(),
                            stops.places(),
                            (int) spacing[0],
                            (int) spacing[1]));
        } catch (IllegalArgumentException e) {
            spacingField.error("WORLDGEN_BAD_ROAD", e.getMessage());
            return null;
        }
    }

    /**
     * A structure set file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The set, if the file is good.
     */
    public Optional<StructureSet> structureSet(@NonNull String id, FieldReader from) {
        return compiler.compileFile(
                Kind.STRUCTURE_SET, id, from, root -> buildStructureSet(id, root));
    }

    /**
     * Build a structure set: weighted structures over a grid of cells, in some biomes and heights.
     *
     * @param id The ID.
     * @param root The file.
     * @return The set, or null after an error.
     */
    private StructureSet buildStructureSet(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.STRUCTURE_SET);
        final Weighted<Structure> structures =
                weighted(
                        root.get("structures").list(),
                        WorldgenSchemas.STRUCTURE_ENTRY,
                        this::structure);
        if (structures.good() && structures.things().isEmpty()) {
            root.get("structures").error(WorldgenCompiler.ERROR_EMPTY_LIST);
            return null;
        }
        final Set<String> biomes = compiler.biomeSet(root.get(FIELD_BIOMES));
        final double[] yRange =
                root.has(FIELD_Y_RANGE)
                        ? root.get(FIELD_Y_RANGE).numbers(WorldgenCompiler.RANGE_LENGTH)
                        : new double[] {
                            WorldgenSchemas.DEFAULT_STRUCTURE_MIN_Y,
                            WorldgenSchemas.DEFAULT_STRUCTURE_MAX_Y
                        };
        if (!structures.good()) {
            return null;
        }
        final FieldReader levels = root.get(WorldgenSchemas.FIELD_SETTLEMENTS);
        if (levels.exists()) {
            levels.warnUnknownFields(WorldgenSchemas.SET_LEVELS);
            settled.add(id);
        }
        // Every level is built whichever the world has, so a mistake in one shows in all
        StructureSet chosen = null;
        for (Settlements at : Settlements.values()) {
            final boolean changed = levels.exists() && levels.has(at.getId());
            final FieldReader level = changed ? levels.get(at.getId()) : root;
            if (changed) {
                level.warnUnknownFields(WorldgenSchemas.SET_LEVEL);
            } else if (at != settlements) {
                continue;
            }
            final int spacing = root.get(FIELD_SPACING).integer();
            final int separation = root.get(WorldgenSchemas.FIELD_SEPARATION).integer(0);
            final double chance = root.get(FIELD_CHANCE).number(1);
            try {
                final StructureSet set =
                        new StructureSet(
                                id,
                                structures.things(),
                                structures.weights(),
                                level.get(FIELD_SPACING).integer(spacing),
                                level.get(WorldgenSchemas.FIELD_SEPARATION).integer(separation),
                                level.get(FIELD_CHANCE).number(chance),
                                biomes,
                                (int) yRange[0],
                                (int) yRange[1],
                                root.get(FIELD_PRIORITY).integer(0),
                                WorldgenHash.seed(
                                        compiler.getSeed(),
                                        Kind.STRUCTURE_SET.getFolder() + "/" + id));
                if (at == settlements) {
                    chosen = set;
                }
            } catch (IllegalArgumentException e) {
                level.error("WORLDGEN_BAD_STRUCTURE_SET", e.getMessage());
                return null;
            }
        }
        return chosen;
    }
}
