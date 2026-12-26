package com.ikalagaming.factory.world.gen.data;

import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_ANCHOR;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_BIOMES;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_BLOCK;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CARVE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CENTER;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_CHANCE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_COUNT;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_DENSITY;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_FEATURE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_INTERPOLATION;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_MIN_AIR;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_PLACEMENT;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_PRIORITY;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_RADIUS;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_RULES;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_SPACING;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_TEMPLATE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_WEIGHT;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.FIELD_Y_RANGE;
import static com.ikalagaming.factory.world.gen.data.WorldgenSchemas.OP_CARVE;

import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.registry.RegistryConstants;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.*;
import com.ikalagaming.factory.world.gen.density.Arithmetic;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.Interpolated;
import com.ikalagaming.factory.world.gen.density.Interval;
import com.ikalagaming.factory.world.gen.density.Sources;
import com.ikalagaming.factory.world.gen.density.Styles;
import com.ikalagaming.factory.world.gen.noise.Noise;

import lombok.NonNull;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Turns world generation data into the objects generation runs, checking it as it goes: unknown
 * types, missing references, reference cycles, values out of range and trees that are too deep.
 * Every problem names the file and field. A file with errors is rejected, and so is anything that
 * depends on it, but everything else still compiles, so one pass finds every problem.
 *
 * <p>Compiled objects depend on the world seed, since noise seeds are derived from it. Files are
 * compiled when first needed and then shared, so two references to one noise are the same field.
 * Not thread safe; the compiled objects are, once built.
 */
public final class WorldgenCompiler implements FieldReader.Problems {

    /** The deepest a density tree can nest, so a mistake can't overflow the stack. */
    public static final int MAX_DEPTH = 64;

    /** How many numbers a range is written with: its min and max. */
    private static final int RANGE_LENGTH = 2;

    /** The chance each leaf on a crown's underside has something hanging, when not given. */
    private static final double DEFAULT_HANG_CHANCE = 0.2;

    /** How far out of range a faded-out overlay sits, when a world type doesn't say. */
    public static final double DEFAULT_STYLE_FADE = 64;

    /** What a block ID must look like. */
    private static final Pattern BLOCK_ID =
            Pattern.compile(RegistryConstants.FULLY_QUALIFIED_NAME_FORMAT);

    /** The data being compiled. */
    private final WorldgenData data;

    /** The world seed noise seeds derive from. */
    private final long seed;

    /** The blocks that exist, or null to only check the ID format. */
    private final Set<String> knownBlocks;

    /** How settled the world is. */
    private final Settlements settlements;

    /** The structure sets that are places people live, by ID. */
    private final Set<String> settled = new HashSet<>();

    /** Every problem found, starting with those from reading the files. */
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    /** The files that have errors, by label. */
    private final Set<String> failed = new HashSet<>();

    /** Compiled files by kind, then ID; empty when the file failed. */
    private final Map<Kind, Map<String, Optional<?>>> compiled = new EnumMap<>(Kind.class);

    /** Compiled noise fields, by ID, salt and wavelength. */
    private final Map<String, Optional<Noise>> noises = new HashMap<>();

    /** The files being compiled, innermost last, to find reference cycles. */
    private final Deque<String> compiling = new ArrayDeque<>();

    /** The field naming an object's type. */
    private static final String KEY_TYPE = "type";

    /** The message when a value must be above 0. */
    private static final String ERROR_NOT_POSITIVE = "WORLDGEN_NOT_POSITIVE";

    /** The message when a type isn't known. */
    private static final String ERROR_UNKNOWN_TYPE = "WORLDGEN_UNKNOWN_TYPE";

    /** The message when a required field is missing. */
    private static final String ERROR_MISSING_FIELD = "WORLDGEN_MISSING_FIELD";

    /** The message when a building can't be put together. */
    private static final String ERROR_BAD_BUILDING = "WORLDGEN_BAD_BUILDING";

    /** The message when a list must not be empty. */
    private static final String ERROR_EMPTY_LIST = "WORLDGEN_EMPTY_LIST";

    /** The message when a structure file is bad. */
    private static final String ERROR_BAD_STRUCTURE = "WORLDGEN_BAD_STRUCTURE";

    /** The only feature type built so far: one block in its own cell. */
    public static final String FEATURE_BLOCK = "block";

    /** The feature type for a tree of a species. */
    public static final String FEATURE_TREE = "tree";

    /** The tree shape grown by space colonization. */
    public static final String SHAPE_BROADLEAF = "broadleaf";

    /** The tree shape of whorls of branches up a straight trunk. */
    public static final String SHAPE_CONIFER = "conifer";

    /** The tree shape of a clump of thin stalks. */
    public static final String SHAPE_STALKS = "stalks";

    /** The layer of single blocks. */
    public static final String LAYER_SMALL = "small";

    /** The layer of instances, such as trees. */
    public static final String LAYER_LARGE = "large";

    /** The placement that spreads candidates over cells. */
    public static final String PLACEMENT_CELLS = "cells";

    /** The placement step saying what candidates stand on. */
    public static final String PLACEMENT_ATTACH = "attach";

    /** Standing on the floor, the only attachment built. */
    public static final String ATTACH_FLOOR = "floor";

    /** A cell's height when only its width is given. */
    public static final int DEFAULT_CELL_HEIGHT = 32;

    /** The placement where every floor cell rolls a chance. */
    public static final String PLACEMENT_EACH_FLOOR = "each_floor";

    /** The placement step that tests a block rule condition. */
    public static final String PLACEMENT_CONDITION = "condition";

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

    /** What starts a tag in a list of IDs. */
    public static final String TAG_PREFIX = "#";

    /** Where each density node came from, as {@code label#path}, for tracing. */
    private final Map<DensityNode, String> origins = new IdentityHashMap<>();

    /** The settlement styles already reported for sharing a biome. */
    private final Set<String> clashes = new HashSet<>();

    /** How deep the density tree being read is. */
    private int depth;

    /** The next free cache slot. */
    private int slots;

    /**
     * Set up a compiler.
     *
     * @param data The data.
     * @param seed The world seed.
     * @param knownBlocks The block IDs that exist, or null to only check their format.
     */
    public WorldgenCompiler(@NonNull WorldgenData data, long seed, Set<String> knownBlocks) {
        this(data, seed, knownBlocks, Settlements.NORMAL);
    }

    /**
     * Set up a compiler for a world with a level of settlement.
     *
     * @param data The data.
     * @param seed The world seed.
     * @param knownBlocks The block IDs that exist, or null to only check their format.
     * @param settlements How settled the world is.
     */
    public WorldgenCompiler(
            @NonNull WorldgenData data,
            long seed,
            Set<String> knownBlocks,
            @NonNull Settlements settlements) {
        this.settlements = settlements;
        this.data = data;
        this.seed = seed;
        this.knownBlocks = knownBlocks;
        diagnostics.addAll(data.getDiagnostics());
        for (Kind kind : Kind.values()) {
            compiled.put(kind, new HashMap<>());
        }
    }

    /**
     * The label a file's diagnostics use: its kind and ID, like {@code
     * density/lotomation:overworld/terrain}, since IDs are only unique within a kind.
     *
     * @param kind The kind.
     * @param id The ID.
     * @return The label.
     */
    public static String label(@NonNull Kind kind, @NonNull String id) {
        return kind.getFolder() + "/" + id;
    }

    @Override
    public void report(
            @NonNull String file,
            @NonNull String field,
            Diagnostic.Severity severity,
            @NonNull String code,
            Object... args) {
        diagnostics.add(
                new Diagnostic(file, field, severity, code, FactoryStrings.format(code, args)));
        if (severity == Diagnostic.Severity.ERROR) {
            failed.add(file);
        }
    }

    /**
     * Every problem found so far.
     *
     * @return The diagnostics, in the order found.
     */
    public List<Diagnostic> getDiagnostics() {
        return Collections.unmodifiableList(diagnostics);
    }

    /**
     * Whether any problem so far is an error.
     *
     * @return True if something was rejected.
     */
    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
    }

    /** Compile every file, to check all of them. */
    public void compileAll() {
        for (Kind kind : Kind.values()) {
            for (WorldgenData.DataFile file : data.all(kind)) {
                switch (kind) {
                    case NOISE -> noiseFile(file.id(), null, null, null);
                    case DENSITY -> density(file.id(), null);
                    case PARAMETER -> parameter(file.id(), null);
                    case TERRAIN_STYLE -> terrainStyle(file.id(), null);
                    case BIOME -> biome(file.id(), null);
                    case BLOCK_RULES -> blockRules(file.id(), null);
                    case FLUIDS -> fluidsFile(file.id(), null);
                    case FEATURE -> feature(file.id(), null);
                    case PLACED_FEATURE -> placedFeature(file.id(), null);
                    case TREE_SPECIES -> treeSpecies(file.id(), null);
                    case WORLD_TYPE -> worldType(file.id(), null);
                    case TEMPLATE -> template(file.id(), null);
                    case MATERIAL_SET -> materialSet(file.id(), null);
                    case ROOM -> room(file.id(), null);
                    case BUILDING -> building(file.id(), null);
                    case STRUCTURE -> structure(file.id(), null);
                    case STRUCTURE_SET -> structureSet(file.id(), null);
                    case SETTLEMENT_STYLE -> settlementStyle(file.id(), null);
                    case ROAD -> road(file.id(), null);
                }
            }
        }
    }

    /**
     * Where a density node was defined, for tracing.
     *
     * @param node The node.
     * @return Its label and field path, like {@code density/lotomation:x#args[1]}, or null.
     */
    public String origin(@NonNull DensityNode node) {
        return origins.get(node);
    }

    /**
     * Find a density node by where it was defined.
     *
     * @param origin The label and field path, as {@link #origin} gives.
     * @return The node.
     */
    public Optional<DensityNode> nodeAt(@NonNull String origin) {
        return origins.entrySet().stream()
                .filter(e -> e.getValue().equals(origin))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    /**
     * Record where a node that wasn't read from a density field came from, for tracing.
     *
     * @param node The node.
     * @param origin Its label and field path, like {@code world_type/lotomation:x#styles}.
     */
    public void recordOrigin(@NonNull DensityNode node, @NonNull String origin) {
        origins.putIfAbsent(node, origin);
    }

    /**
     * A new cache slot, for a node that caches values per chunk.
     *
     * @return The slot.
     */
    public int nextSlot() {
        return slots++;
    }

    /**
     * Compile a file once, sharing the result, with cycle detection.
     *
     * @param kind The kind of file.
     * @param id The ID.
     * @param from The field that references it, or null when compiling it directly.
     * @param build Builds the object from the file's root.
     * @param <T> The compiled type.
     * @return The object, or empty if the file is missing or has errors.
     */
    @SuppressWarnings("unchecked")
    private <T> Optional<T> compileFile(
            @NonNull Kind kind,
            @NonNull String id,
            FieldReader from,
            @NonNull Function<FieldReader, T> build) {
        final Map<String, Optional<?>> done = compiled.get(kind);
        final String label = label(kind, id);
        if (done.containsKey(id)) {
            final Optional<T> result = (Optional<T>) done.get(id);
            if (result.isEmpty() && from != null) {
                from.error("WORLDGEN_BROKEN_REFERENCE", label);
            }
            return result;
        }
        if (compiling.contains(label)) {
            if (from != null) {
                from.error(
                        "WORLDGEN_REFERENCE_CYCLE",
                        String.join(" -> ", compiling) + " -> " + label);
            }
            return Optional.empty();
        }
        final Optional<WorldgenData.DataFile> file = data.get(kind, id);
        if (file.isEmpty()) {
            if (from != null) {
                from.error("WORLDGEN_MISSING_REFERENCE", label);
            }
            return Optional.empty();
        }
        compiling.addLast(label);
        final int outerDepth = depth;
        depth = 0;
        T result;
        try {
            result = build.apply(new FieldReader(label, "", file.get().root(), this));
        } finally {
            depth = outerDepth;
            compiling.removeLast();
        }
        final Optional<T> outcome =
                failed.contains(label) ? Optional.empty() : Optional.ofNullable(result);
        done.put(id, outcome);
        if (outcome.isEmpty() && from != null) {
            from.error("WORLDGEN_BROKEN_REFERENCE", label);
        }
        return outcome;
    }

    /**
     * A density file's function.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The function, if the file is good.
     */
    public Optional<DensityNode> density(@NonNull String id, FieldReader from) {
        return compileFile(Kind.DENSITY, id, from, this::density);
    }

    /**
     * Read a density value: a string ID, an inline {@code {type:...}} or a bare number.
     *
     * @param reader The value.
     * @return The node; a constant 0 after an error, which also rejects the file.
     */
    public DensityNode density(@NonNull FieldReader reader) {
        if (++depth > MAX_DEPTH) {
            reader.error("WORLDGEN_TOO_DEEP", MAX_DEPTH);
            --depth;
            return new Sources.Constant(0);
        }
        try {
            DensityNode node;
            if (reader.isNumber()) {
                node = new Sources.Constant(reader.number());
            } else if (reader.isString()) {
                node = reference("ref", reader.string(), reader);
            } else if (reader.isNode()) {
                final FieldReader typeField = reader.get("type");
                final String type = typeField.string();
                final Optional<WorldgenTypes.DensityFactory> factory =
                        WorldgenTypes.DENSITY.get(type);
                if (factory.isEmpty()) {
                    if (!type.isEmpty()) {
                        typeField.error(
                                ERROR_UNKNOWN_TYPE,
                                type,
                                String.join(", ", WorldgenTypes.DENSITY.names()));
                    }
                    node = new Sources.Constant(0);
                } else {
                    warnUnknown(reader, WorldgenTypes.DENSITY, type);
                    node = factory.get().create(reader, this);
                }
            } else {
                reader.error(reader.exists() ? "WORLDGEN_EXPECTED_DENSITY" : ERROR_MISSING_FIELD);
                node = new Sources.Constant(0);
            }
            origins.putIfAbsent(
                    node,
                    reader.getPath().isEmpty()
                            ? reader.getFile()
                            : reader.getFile() + "#" + reader.getPath());
            return node;
        } finally {
            --depth;
        }
    }

    /**
     * A reference to another density file or a parameter, cached where it ignores an axis.
     *
     * @param type {@code ref} or {@code parameter}.
     * @param id The referenced ID.
     * @param from The referencing field.
     * @return The reference node, or a constant 0 if the target is missing or broken.
     */
    public DensityNode reference(
            @NonNull String type, @NonNull String id, @NonNull FieldReader from) {
        Optional<DensityNode> target;
        if ("parameter".equals(type) && id.startsWith(TerrainStyle.PARAMETER_PREFIX)) {
            target =
                    terrainStyle(id.substring(TerrainStyle.PARAMETER_PREFIX.length()), from)
                            .map(WorldgenCompiler::styleWeight);
        } else if ("parameter".equals(type)) {
            target = parameter(id, from).map(Parameter::density);
        } else {
            target = density(id, from);
        }
        if (target.isEmpty()) {
            return new Sources.Constant(0);
        }
        final int axes = target.get().axes();
        final int slot = axes != 0 && axes != DensityNode.ALL ? nextSlot() : -1;
        return new Sources.Ref(type, id, target.get(), slot);
    }

    /**
     * Read a noise value: a noise file's ID, or an inline noise.
     *
     * @param reader The value.
     * @param salt A salt to use instead of the noise's own, for an independent copy, or null.
     * @param wavelength A wavelength to use instead of the noise's own, or null.
     * @return The noise, or empty after an error.
     */
    public Optional<Noise> noise(@NonNull FieldReader reader, String salt, double[] wavelength) {
        if (reader.isString()) {
            return noiseFile(reader.string(), reader, salt, wavelength);
        }
        if (reader.isNode()) {
            final String inlineSalt =
                    salt != null ? salt : reader.getFile() + "#" + reader.getPath();
            return Optional.ofNullable(buildNoise(reader, inlineSalt, wavelength));
        }
        reader.error(reader.exists() ? "WORLDGEN_EXPECTED_NOISE" : ERROR_MISSING_FIELD);
        return Optional.empty();
    }

    /**
     * A noise file's field, shared between references with the same overrides.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @param salt The salt override, or null for the file's own.
     * @param wavelength The wavelength override, or null.
     * @return The noise, if the file is good.
     */
    private Optional<Noise> noiseFile(
            @NonNull String id, FieldReader from, String salt, double[] wavelength) {
        final Optional<Noise> plain =
                compileFile(Kind.NOISE, id, from, root -> buildNoise(root, null, null));
        if (plain.isEmpty() || (salt == null && wavelength == null)) {
            return plain;
        }
        final String key = id + "|" + salt + "|" + Arrays.toString(wavelength);
        return noises.computeIfAbsent(
                key,
                k -> {
                    final WorldgenData.DataFile file = data.get(Kind.NOISE, id).orElseThrow();
                    return Optional.ofNullable(
                            buildNoise(
                                    new FieldReader(label(Kind.NOISE, id), "", file.root(), this),
                                    salt,
                                    wavelength));
                });
    }

    /**
     * Build a noise from its definition.
     *
     * @param reader The definition.
     * @param salt The salt override, or null to use the definition's, or its file's ID.
     * @param wavelength The wavelength override, or null.
     * @return The noise, or null after an error.
     */
    private Noise buildNoise(@NonNull FieldReader reader, String salt, double[] wavelength) {
        final FieldReader typeField = reader.get("type");
        final String type = typeField.string();
        final Optional<WorldgenTypes.NoiseFactory> factory = WorldgenTypes.NOISE.get(type);
        if (factory.isEmpty()) {
            if (!type.isEmpty()) {
                typeField.error(
                        ERROR_UNKNOWN_TYPE, type, String.join(", ", WorldgenTypes.NOISE.names()));
            }
            return null;
        }
        warnUnknown(reader, WorldgenTypes.NOISE, type);
        String fileId = reader.getFile();
        fileId = fileId.substring(fileId.indexOf('/') + 1);
        final String saltText = salt != null ? salt : reader.get("salt").string(fileId);
        return factory.get().create(reader, WorldgenHash.seed(seed, saltText), wavelength, this);
    }

    /**
     * A parameter file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The parameter, if the file is good.
     */
    public Optional<Parameter> parameter(@NonNull String id, FieldReader from) {
        return compileFile(
                Kind.PARAMETER,
                id,
                from,
                root -> {
                    root.warnUnknownFields(WorldgenSchemas.PARAMETER);
                    final DensityNode density = density(root.get(FIELD_DENSITY));
                    Interval display = Interval.UNIT;
                    if (root.has("display_range")) {
                        final double[] range = root.get("display_range").numbers(RANGE_LENGTH);
                        display = new Interval(range[0], range[1]);
                    }
                    return new Parameter(id, density, display);
                });
    }

    /**
     * A terrain style's weight as a parameter gives it: clamped to 0 to 1, like {@link Styles} uses
     * it.
     *
     * @param style The style.
     * @return The clamped weight.
     */
    private static DensityNode styleWeight(@NonNull TerrainStyle style) {
        return new Arithmetic.Clamp(style.weight(), 0, 1);
    }

    /**
     * A terrain style file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The style, if the file is good.
     */
    public Optional<TerrainStyle> terrainStyle(@NonNull String id, FieldReader from) {
        return compileFile(Kind.TERRAIN_STYLE, id, from, root -> buildTerrainStyle(id, root));
    }

    /**
     * Build a terrain style.
     *
     * @param id The ID.
     * @param root The file.
     * @return The style, or null after an error.
     */
    private TerrainStyle buildTerrainStyle(@NonNull String id, @NonNull FieldReader root) {
        // tags is read by later steps
        root.warnUnknownFields(WorldgenSchemas.TERRAIN_STYLE);
        final FieldReader kindField = root.get("kind");
        final String kind = kindField.string();
        final boolean shape = "shape".equals(kind);
        if (!shape && !"overlay".equals(kind)) {
            if (!kind.isEmpty()) {
                kindField.error("WORLDGEN_BAD_STYLE_KIND");
            }
            return null;
        }
        final DensityNode weight = density(root.get(FIELD_WEIGHT));
        DensityNode density = density(root.get(FIELD_DENSITY));

        Styles.Op op = null;
        int priority = 0;
        int[] cell = null;
        if (shape) {
            for (String field : List.of("op", FIELD_PRIORITY, FIELD_INTERPOLATION)) {
                if (root.has(field)) {
                    root.get(field).error("WORLDGEN_OVERLAY_ONLY", field);
                }
            }
        } else {
            final FieldReader opField = root.get("op");
            switch (opField.string()) {
                case "union" -> op = Styles.Op.UNION;
                case OP_CARVE -> op = Styles.Op.CARVE;
                case "" -> {
                    // Missing, already reported
                }
                default -> opField.error("WORLDGEN_BAD_STYLE_OP");
            }
            priority = root.get(FIELD_PRIORITY).integer(0);
            if (root.has(FIELD_INTERPOLATION)) {
                cell = cells(root.get(FIELD_INTERPOLATION));
                final double[] size = Arrays.stream(cell).asDoubleStream().toArray();
                density = new Interpolated(density, size, false, nextSlot());
            }
            if (op == null) {
                return null;
            }
        }
        return new TerrainStyle(id, shape, op, priority, weight, density, cell);
    }

    /**
     * Read a sampling grid's cell size along x, y and z.
     *
     * @param field The field, a list of three whole numbers of at least 1.
     * @return The cell sizes; the world default after an error.
     */
    private static int[] cells(@NonNull FieldReader field) {
        int[] result =
                WorldType.DEFAULT_INTERPOLATION.stream().mapToInt(Integer::intValue).toArray();
        final double[] values = field.numbers(result.length);
        for (int i = 0; i < values.length; ++i) {
            if (values[i] < 1 || values[i] != Math.rint(values[i])) {
                field.error("WORLDGEN_CELL_SIZE");
                return WorldType.DEFAULT_INTERPOLATION.stream()
                        .mapToInt(Integer::intValue)
                        .toArray();
            }
            result[i] = (int) values[i];
        }
        return result;
    }

    /**
     * A biome file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The biome, if the file is good.
     */
    public Optional<Biome> biome(@NonNull String id, FieldReader from) {
        return compileFile(
                Kind.BIOME,
                id,
                from,
                root -> {
                    // visual is read by a later step
                    root.warnUnknownFields(WorldgenSchemas.BIOME);
                    final FieldReader climateField = root.get("climate");
                    Map<String, ParameterRange> climate = new TreeMap<>();
                    for (String name : climateField.keys()) {
                        final FieldReader range = climateField.get(name);
                        final double[] bounds = range.numbers(RANGE_LENGTH);
                        if (bounds[1] < bounds[0]) {
                            range.error("WORLDGEN_RANGE_REVERSED");
                            continue;
                        }
                        climate.put(name, new ParameterRange((float) bounds[0], (float) bounds[1]));
                    }
                    final FieldReader weightField = root.get(FIELD_WEIGHT);
                    final double weight = weightField.number(1);
                    if (weight <= 0) {
                        weightField.error(ERROR_NOT_POSITIVE);
                    }
                    BlockRules rules = null;
                    if (root.has("block_rules")) {
                        rules = blockRulesValue(root.get("block_rules")).orElse(null);
                    }
                    final Set<String> tags = new TreeSet<>();
                    if (root.has("tags")) {
                        tags.addAll(root.get("tags").strings());
                    }
                    return new Biome(id, climate, weight, rules, tags);
                });
    }

    /**
     * Read a block rules value: a file's ID, or an inline {@code {rules:[N;...]}}.
     *
     * @param reader The value.
     * @return The rules, or empty after an error.
     */
    public Optional<BlockRules> blockRulesValue(@NonNull FieldReader reader) {
        if (reader.isString()) {
            return blockRules(reader.string(), reader);
        }
        if (reader.isNode()) {
            return Optional.of(buildRules(reader, reader.getFile() + "#" + reader.getPath()));
        }
        reader.error(reader.exists() ? "WORLDGEN_EXPECTED_RULES" : ERROR_MISSING_FIELD);
        return Optional.empty();
    }

    /**
     * A block rules file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The rules, if the file is good.
     */
    public Optional<BlockRules> blockRules(@NonNull String id, FieldReader from) {
        return compileFile(Kind.BLOCK_RULES, id, from, root -> buildRules(root, id));
    }

    /**
     * Build a rule list from {@code {rules:[N;...]}}.
     *
     * @param reader The object holding the list.
     * @param id The ID or location to name it by.
     * @return The rules.
     */
    private BlockRules buildRules(@NonNull FieldReader reader, @NonNull String id) {
        reader.warnUnknownFields(WorldgenSchemas.BLOCK_RULES);
        List<BlockRules.Rule> rules = new ArrayList<>();
        for (FieldReader ruleField : reader.get(FIELD_RULES).list()) {
            ruleField.warnUnknownFields(WorldgenSchemas.RULE);
            final BlockRules.Condition condition =
                    ruleField.has("if") ? condition(ruleField.get("if")) : null;
            final FieldReader then = ruleField.get("then");
            then.warnUnknownFields(WorldgenSchemas.THEN);
            if (then.has(FIELD_BLOCK) == then.has(FIELD_RULES)) {
                then.error("WORLDGEN_RULE_NEEDS_ONE");
                continue;
            }
            if (then.has(FIELD_BLOCK)) {
                rules.add(new BlockRules.Rule(condition, block(then.get(FIELD_BLOCK)), null));
                continue;
            }
            final FieldReader nested = then.get(FIELD_RULES);
            final Optional<BlockRules> group =
                    nested.isList()
                            ? Optional.of(buildRules(then, id + "#" + then.getPath()))
                            : blockRulesValue(nested);
            group.ifPresent(g -> rules.add(new BlockRules.Rule(condition, null, g)));
        }
        return new BlockRules(id, rules);
    }

    /**
     * Read a block rule condition.
     *
     * @param reader The condition object.
     * @return The condition; one that never passes after an error.
     */
    public BlockRules.Condition condition(@NonNull FieldReader reader) {
        final FieldReader typeField = reader.get("type");
        final String type = typeField.string();
        final Optional<WorldgenTypes.ConditionFactory> factory = WorldgenTypes.CONDITION.get(type);
        if (factory.isEmpty()) {
            if (!type.isEmpty()) {
                typeField.error(
                        ERROR_UNKNOWN_TYPE,
                        type,
                        String.join(", ", WorldgenTypes.CONDITION.names()));
            }
            return context -> false;
        }
        warnUnknown(reader, WorldgenTypes.CONDITION, type);
        return factory.get().create(reader, this);
    }

    /**
     * Check a biome exists, for conditions that name biomes.
     *
     * @param reader The field naming it.
     * @param id The biome ID.
     */
    public void checkBiomeExists(@NonNull FieldReader reader, @NonNull String id) {
        if (data.get(Kind.BIOME, id).isEmpty()) {
            reader.error("WORLDGEN_MISSING_REFERENCE", label(Kind.BIOME, id));
        }
    }

    /**
     * Read a block ID and check it.
     *
     * @param reader The field.
     * @return The block, air after an error.
     */
    public Block block(@NonNull FieldReader reader) {
        final String id = reader.string();
        if (id.isEmpty()) {
            return World.AIR;
        }
        if (World.AIR_NAME.equals(id)) {
            return World.AIR;
        }
        if (!BLOCK_ID.matcher(id).matches()) {
            reader.error("WORLDGEN_BAD_BLOCK_ID", id);
            return World.AIR;
        }
        if (knownBlocks != null && !knownBlocks.contains(id)) {
            reader.error("WORLDGEN_UNKNOWN_BLOCK", id);
        }
        return new Block(id, null);
    }

    /**
     * Read a fluids value: a file's ID or an inline object.
     *
     * @param reader The value.
     * @return The fluids, or empty after an error.
     */
    public Optional<Fluids> fluidsValue(@NonNull FieldReader reader) {
        if (reader.isString()) {
            return fluidsFile(reader.string(), reader);
        }
        if (reader.isNode()) {
            return Optional.ofNullable(buildFluids(reader));
        }
        reader.error(reader.exists() ? "WORLDGEN_EXPECTED_FLUIDS" : ERROR_MISSING_FIELD);
        return Optional.empty();
    }

    /**
     * A fluids file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The fluids, if the file is good.
     */
    private Optional<Fluids> fluidsFile(@NonNull String id, FieldReader from) {
        return compileFile(Kind.FLUIDS, id, from, this::buildFluids);
    }

    /**
     * Build fluids from their definition.
     *
     * @param reader The definition.
     * @return The fluids, or null after an error.
     */
    private Fluids buildFluids(@NonNull FieldReader reader) {
        final FieldReader typeField = reader.get("type");
        final String type = typeField.string();
        final Optional<WorldgenTypes.FluidsFactory> factory = WorldgenTypes.FLUIDS.get(type);
        if (factory.isEmpty()) {
            if (!type.isEmpty()) {
                typeField.error(
                        ERROR_UNKNOWN_TYPE, type, String.join(", ", WorldgenTypes.FLUIDS.names()));
            }
            return null;
        }
        warnUnknown(reader, WorldgenTypes.FLUIDS, type);
        return factory.get().create(reader, this);
    }

    /**
     * A world type file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The world type, if the file and everything it uses are good.
     */
    public Optional<WorldType> worldType(@NonNull String id, FieldReader from) {
        return compileFile(Kind.WORLD_TYPE, id, from, root -> buildWorldType(id, root));
    }

    /**
     * Build a world type.
     *
     * @param id The ID.
     * @param root The file.
     * @return The world type, or null after an error.
     */
    private WorldType buildWorldType(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.WORLD_TYPE);
        final boolean styled = root.has("styles");
        DensityNode density = null;
        if (!styled || root.has(FIELD_DENSITY)) {
            density = density(root.get(FIELD_DENSITY));
            if (styled) {
                root.get(FIELD_DENSITY).warn("WORLDGEN_DENSITY_IGNORED");
            }
        }

        final int[] interpolation =
                root.has(FIELD_INTERPOLATION)
                        ? cells(root.get(FIELD_INTERPOLATION))
                        : WorldType.DEFAULT_INTERPOLATION.stream()
                                .mapToInt(Integer::intValue)
                                .toArray();
        if (styled) {
            final Styles styles = buildStyles(root, interpolation, density);
            if (styles == null) {
                return null;
            }
            density = styles;
            recordOrigin(styles, label(Kind.WORLD_TYPE, id) + "#styles");
        }

        Box border = WorldType.DEFAULT_BORDER;
        int killDistance = WorldType.DEFAULT_KILL_DISTANCE;
        if (root.has("border")) {
            final FieldReader borderField = root.get("border");
            borderField.warnUnknownFields(WorldgenSchemas.BORDER);
            final double[] min = borderField.get("min").numbers(DensityNode.AXIS_COUNT);
            final double[] max = borderField.get("max").numbers(DensityNode.AXIS_COUNT);
            for (int axis = 0; axis < min.length; ++axis) {
                if (min[axis] >= max[axis]
                        || min[axis] < -WorldType.MAX_BORDER
                        || max[axis] > WorldType.MAX_BORDER) {
                    borderField.error("WORLDGEN_BAD_BORDER", WorldType.MAX_BORDER);
                    break;
                }
            }
            border = new Box(min[0], min[1], min[2], max[0], max[1], max[2]);
            killDistance =
                    borderField.get("kill_distance").integer(WorldType.DEFAULT_KILL_DISTANCE);
            if (killDistance < 0) {
                borderField.get("kill_distance").error(ERROR_NOT_POSITIVE);
            }
        }

        final Block defaultBlock = block(root.get("default_block"));

        List<Parameter> parameters = new ArrayList<>();
        // Every listed parameter's ID, even ones with errors, so biomes naming a broken parameter
        // don't also get a warning about it
        List<String> listedParameters = new ArrayList<>();
        for (FieldReader field : root.get("parameters").list()) {
            listedParameters.add(field.string());
            parameter(field.string(), field).ifPresent(parameters::add);
        }
        List<Biome> biomes = new ArrayList<>();
        List<FieldReader> biomeFields = new ArrayList<>();
        for (FieldReader field : root.get(FIELD_BIOMES).list()) {
            final Optional<Biome> biome = biome(field.string(), field);
            if (biome.isPresent()) {
                biomes.add(biome.get());
                biomeFields.add(field);
            }
        }
        final FieldReader fallbackField = root.get("fallback_biome");
        final Optional<Biome> fallback = biome(fallbackField.string(), fallbackField);
        final Fluids fluids =
                root.has("fluids")
                        ? fluidsValue(root.get("fluids")).orElse(new Fluids.None())
                        : new Fluids.None();

        // Style weights biomes ask for become parameters too
        if (density instanceof Styles styles) {
            addStyleParameters(styles, biomes, parameters, listedParameters);
        }

        // Match each biome's climate names to this world type's parameters
        List<ParameterRange[]> climates = new ArrayList<>();
        for (int b = 0; b < biomes.size(); ++b) {
            final Biome biome = biomes.get(b);
            ParameterRange[] ranges = new ParameterRange[parameters.size()];
            for (Map.Entry<String, ParameterRange> entry : biome.climate().entrySet()) {
                final int index = parameterIndex(parameters, entry.getKey());
                if (index < 0) {
                    if (!namesListed(listedParameters, entry.getKey())) {
                        biomeFields
                                .get(b)
                                .warn("WORLDGEN_UNMATCHED_CLIMATE", biome.id(), entry.getKey());
                    }
                    continue;
                }
                ranges[index] = entry.getValue();
            }
            climates.add(ranges);
        }

        if (fallback.isEmpty()) {
            return null;
        }

        // Placed features say which biomes they go in, so this world type takes every one that
        // names any of its biomes
        final Set<String> biomeIds = new HashSet<>();
        biomes.forEach(biome -> biomeIds.add(biome.id()));
        biomeIds.add(fallback.get().id());
        final List<PlacedFeature> features = new ArrayList<>();
        for (WorldgenData.DataFile file : data.all(Kind.PLACED_FEATURE)) {
            placedFeature(file.id(), null)
                    .filter(placed -> !Collections.disjoint(placed.biomes(), biomeIds))
                    .ifPresent(features::add);
        }
        features.sort(
                Comparator.comparingInt(PlacedFeature::priority).thenComparing(PlacedFeature::id));
        // Structure sets also say which biomes they go in
        final List<StructureSet> structureSets = new ArrayList<>();
        for (WorldgenData.DataFile file : data.all(Kind.STRUCTURE_SET)) {
            structureSet(file.id(), null)
                    .filter(set -> !Collections.disjoint(set.biomes(), biomeIds))
                    .filter(
                            set ->
                                    settlements != Settlements.NONE
                                            || !settled.contains(set.id()))
                    .ifPresent(structureSets::add);
        }
        structureSets.sort(
                Comparator.comparingInt(StructureSet::priority).thenComparing(StructureSet::id));
        // Roads join settlements, so it takes every kind whose sets it places
        final Set<String> setIds = new HashSet<>();
        structureSets.forEach(set -> setIds.add(set.id()));
        final List<RoadKind> roads = new ArrayList<>();
        for (WorldgenData.DataFile file : data.all(Kind.ROAD)) {
            road(file.id(), null)
                    .filter(road -> setIds.containsAll(road.allSets()))
                    .ifPresent(roads::add);
        }
        roads.sort(Comparator.comparingInt(RoadKind::priority).thenComparing(RoadKind::id));
        return new WorldType(
                id,
                density,
                interpolation,
                border,
                killDistance,
                defaultBlock,
                List.copyOf(parameters),
                List.copyOf(biomes),
                fallback.get(),
                fluids,
                List.copyOf(climates),
                root.has("spawn") ? spawnRule(root.get("spawn")) : SpawnRule.DEFAULT,
                List.copyOf(features),
                List.copyOf(structureSets),
                List.copyOf(roads),
                styles(biomeIds));
    }

    /**
     * Every settlement style for any of some biomes, leaving out one that shares a biome with one
     * before it.
     *
     * @param biomeIds The biomes.
     * @return The styles, by ID.
     */
    private List<SettlementStyle> styles(Set<String> biomeIds) {
        final List<SettlementStyle> out = new ArrayList<>();
        final List<WorldgenData.DataFile> files =
                new ArrayList<>(data.all(Kind.SETTLEMENT_STYLE));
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
                report(
                        label(Kind.SETTLEMENT_STYLE, style.id()),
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
        return compileFile(Kind.SETTLEMENT_STYLE, id, from, root -> buildStyle(id, root));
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
            final Optional<BuildingPlan.MaterialSet> after =
                    materialSet(toField.string(), toField);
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
        final List<BuildingPlan.RoomKind> kinds = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        for (FieldReader entry : entries(root, "rooms")) {
            entry.warnUnknownFields(WorldgenSchemas.STYLE_ROOM);
            final FieldReader idField = entry.get("id");
            final Optional<BuildingPlan.RoomKind> kind = room(idField.string(), idField);
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                good = false;
            } else if (kind.isEmpty()) {
                good = false;
            } else {
                kinds.add(kind.get());
                weights.add(weight);
            }
        }
        final Set<String> biomes = biomeSet(root.get(FIELD_BIOMES));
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
                    kinds,
                    weights.stream().mapToDouble(Double::doubleValue).toArray());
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
                    ERROR_UNKNOWN_TYPE,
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
     * A feature file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The feature, if the file is good.
     */
    public Optional<Feature> feature(@NonNull String id, FieldReader from) {
        return compileFile(Kind.FEATURE, id, from, this::buildFeature);
    }

    /**
     * Read a feature value: a file's ID, or an inline {@code {type:...}} object.
     *
     * @param reader The value.
     * @return The feature, or empty after an error.
     */
    public Optional<Feature> featureValue(@NonNull FieldReader reader) {
        if (reader.isString()) {
            return feature(reader.string(), reader);
        }
        if (reader.isNode()) {
            return Optional.ofNullable(buildFeature(reader));
        }
        reader.error(reader.exists() ? "WORLDGEN_EXPECTED_FEATURE" : ERROR_MISSING_FIELD);
        return Optional.empty();
    }

    /**
     * Build a feature.
     *
     * @param reader The feature object.
     * @return The feature, or null after an error.
     */
    private Feature buildFeature(@NonNull FieldReader reader) {
        final FieldReader typeField = reader.get(KEY_TYPE);
        final String type = typeField.string();
        if (FEATURE_TREE.equals(type)) {
            reader.warnUnknownFields(
                    WorldgenSchemas.FEATURE_TYPES.schemaOf(FEATURE_TREE).orElseThrow(), KEY_TYPE);
            final FieldReader speciesField = reader.get("species");
            return treeSpecies(speciesField.string(), speciesField)
                    .map(Feature.Tree::new)
                    .orElse(null);
        }
        if (!FEATURE_BLOCK.equals(type)) {
            if (!type.isEmpty()) {
                typeField.error(ERROR_UNKNOWN_TYPE, type, FEATURE_BLOCK + ", " + FEATURE_TREE);
            }
            return null;
        }
        reader.warnUnknownFields(
                WorldgenSchemas.FEATURE_TYPES.schemaOf(FEATURE_BLOCK).orElseThrow(), KEY_TYPE);
        final List<Block> blocks = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        for (FieldReader entry : reader.get("blocks").list()) {
            entry.warnUnknownFields(WorldgenSchemas.BLOCK_ENTRY);
            final Block block = block(entry.get(FIELD_BLOCK));
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                continue;
            }
            blocks.add(block);
            weights.add(weight);
        }
        if (blocks.isEmpty()) {
            reader.get("blocks").error(ERROR_EMPTY_LIST);
            return null;
        }
        return new Feature.SingleBlock(
                blocks, weights.stream().mapToDouble(Double::doubleValue).toArray());
    }

    /**
     * A tree species file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The species, if the file is good.
     */
    public Optional<TreeSpecies> treeSpecies(@NonNull String id, FieldReader from) {
        return compileFile(Kind.TREE_SPECIES, id, from, root -> buildTreeSpecies(id, root));
    }

    /**
     * Build a tree species.
     *
     * @param id The ID.
     * @param root The file.
     * @return The species, or null after an error.
     */
    private TreeSpecies buildTreeSpecies(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.TREE_SPECIES);
        final FieldReader typeField = root.get(KEY_TYPE);
        final String type = typeField.string();
        final TreeSpecies.Shape shape =
                switch (type) {
                    case SHAPE_BROADLEAF -> TreeSpecies.Shape.BROADLEAF;
                    case SHAPE_CONIFER -> TreeSpecies.Shape.CONIFER;
                    case SHAPE_STALKS -> TreeSpecies.Shape.STALKS;
                    default -> null;
                };
        if (shape == null) {
            if (!type.isEmpty()) {
                typeField.error(
                        ERROR_UNKNOWN_TYPE,
                        type,
                        String.join(", ", SHAPE_BROADLEAF, SHAPE_CONIFER, SHAPE_STALKS));
            }
            return null;
        }
        final Block trunk = block(root.get("trunk"));
        final Block leaves = block(root.get("leaves"));
        try {
            return new TreeSpecies(
                    id,
                    shape,
                    trunk,
                    leaves,
                    root.get("height").numbers(RANGE_LENGTH),
                    root.get("crown_start").numbers(RANGE_LENGTH),
                    root.get("crown_radius").numbers(RANGE_LENGTH),
                    root.get("leaf_radius").numbers(RANGE_LENGTH),
                    treeForm(root));
        } catch (IllegalArgumentException e) {
            root.error("WORLDGEN_BAD_TREE", e.getMessage());
            return null;
        }
    }

    /**
     * Read what only some tree species have, each field defaulting to a plain broadleaf's.
     *
     * @param root The species file.
     * @return The form.
     * @throws IllegalArgumentException If a value is out of range.
     */
    private TreeSpecies.Form treeForm(@NonNull FieldReader root) {
        final TreeSpecies.Form plain = TreeSpecies.Form.DEFAULT;
        final FieldReader crownField = root.get("crown");
        final String crownName = crownField.string("round");
        TreeSpecies.Crown crown = TreeSpecies.Crown.ROUND;
        boolean known = false;
        for (TreeSpecies.Crown value : TreeSpecies.Crown.values()) {
            if (value.name().toLowerCase(Locale.ROOT).equals(crownName)) {
                crown = value;
                known = true;
            }
        }
        if (!known) {
            crownField.error("WORLDGEN_BAD_CHOICE", "round, flat, vase");
        }
        TreeSpecies.Hang hang = null;
        final FieldReader hangField = root.get("hang");
        if (hangField.exists()) {
            hangField.warnUnknownFields(WorldgenSchemas.TREE_HANG);
            final double[] length = hangField.get("length").numbers(RANGE_LENGTH);
            hang =
                    new TreeSpecies.Hang(
                            block(hangField.get(FIELD_BLOCK)),
                            hangField.get(FIELD_CHANCE).number(DEFAULT_HANG_CHANCE),
                            new int[] {(int) length[0], (int) length[1]});
        }
        return new TreeSpecies.Form(
                crown,
                root.get("trunk_width").integer(plain.trunkWidth()),
                wholeRange(root.get("forks"), plain.forks()),
                optionalRange(root.get("roots"), plain.roots()),
                hang,
                optionalRange(root.get("tiers"), plain.tiers()),
                root.get("flat_tiers").bool(plain.flatTiers()),
                wholeRange(root.get("stalks"), plain.stalks()));
    }

    /**
     * Read a range that may be left out.
     *
     * @param field The field.
     * @param fallback Its value when left out.
     * @return The range.
     */
    private static double[] optionalRange(@NonNull FieldReader field, double @NonNull [] fallback) {
        return field.exists() ? field.numbers(RANGE_LENGTH) : fallback;
    }

    /**
     * Read a range of whole numbers that may be left out.
     *
     * @param field The field.
     * @param fallback Its value when left out.
     * @return The range.
     */
    private static int[] wholeRange(@NonNull FieldReader field, int @NonNull [] fallback) {
        if (!field.exists()) {
            return fallback;
        }
        final double[] range = field.numbers(RANGE_LENGTH);
        return new int[] {(int) range[0], (int) range[1]};
    }

    /**
     * A placed feature file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The placed feature, if the file is good.
     */
    public Optional<PlacedFeature> placedFeature(@NonNull String id, FieldReader from) {
        return compileFile(Kind.PLACED_FEATURE, id, from, root -> buildPlacedFeature(id, root));
    }

    /**
     * Build a placed feature: in the small layer, a single block feature placed with {@code
     * each_floor}; in the large layer, a tree placed over {@code cells}, on the floor. Both take
     * conditions.
     *
     * @param id The ID.
     * @param root The file.
     * @return The placed feature, or null after an error.
     */
    private PlacedFeature buildPlacedFeature(@NonNull String id, @NonNull FieldReader root) {
        root.warnUnknownFields(WorldgenSchemas.PLACED_FEATURE);
        final Optional<Feature> feature = featureValue(root.get(FIELD_FEATURE));
        final Set<String> biomes = biomeSet(root.get(FIELD_BIOMES));
        final FieldReader layerField = root.get("layer");
        final String layerName = layerField.string(LAYER_SMALL);
        final PlacedFeature.Layer layer;
        if (LAYER_SMALL.equals(layerName)) {
            layer = PlacedFeature.Layer.SMALL;
        } else if (LAYER_LARGE.equals(layerName)) {
            layer = PlacedFeature.Layer.LARGE;
        } else {
            layerField.error(
                    "WORLDGEN_LAYER_NOT_BUILT", layerName, LAYER_SMALL + ", " + LAYER_LARGE);
            return null;
        }
        final int priority = root.get(FIELD_PRIORITY).integer(0);
        double chance = -1;
        PlacedFeature.Cells cells = null;
        final List<BlockRules.Condition> conditions = new ArrayList<>();
        for (FieldReader step : root.get(FIELD_PLACEMENT).list()) {
            final FieldReader typeField = step.get(KEY_TYPE);
            final String type = typeField.string();
            switch (type) {
                case PLACEMENT_EACH_FLOOR -> {
                    step.warnUnknownFields(
                            WorldgenSchemas.PLACEMENT_TYPES
                                    .schemaOf(PLACEMENT_EACH_FLOOR)
                                    .orElseThrow(),
                            KEY_TYPE);
                    if (chance >= 0) {
                        step.error("WORLDGEN_PLACEMENT_TWICE", type);
                    }
                    final FieldReader chanceField = step.get(FIELD_CHANCE);
                    chance = chanceField.number(1);
                    if (!(chance >= 0 && chance <= 1)) {
                        chanceField.error("WORLDGEN_BAD_CHANCE");
                        chance = 0;
                    }
                }
                case PLACEMENT_CELLS -> {
                    if (cells != null) {
                        step.error("WORLDGEN_PLACEMENT_TWICE", type);
                    }
                    cells = cellPlacement(step);
                }
                case PLACEMENT_ATTACH -> {
                    step.warnUnknownFields(
                            WorldgenSchemas.PLACEMENT_TYPES
                                    .schemaOf(PLACEMENT_ATTACH)
                                    .orElseThrow(),
                            KEY_TYPE);
                    final FieldReader to = step.get("to");
                    if (!ATTACH_FLOOR.equals(to.string(ATTACH_FLOOR))) {
                        to.error("WORLDGEN_ATTACH_NOT_BUILT", to.string(), ATTACH_FLOOR);
                    }
                }
                case PLACEMENT_CONDITION -> {
                    step.warnUnknownFields(
                            WorldgenSchemas.PLACEMENT_TYPES
                                    .schemaOf(PLACEMENT_CONDITION)
                                    .orElseThrow(),
                            KEY_TYPE);
                    conditions.add(condition(step.get("if")));
                }
                default -> {
                    if (!type.isEmpty()) {
                        typeField.error(
                                ERROR_UNKNOWN_TYPE,
                                type,
                                String.join(
                                        ", ",
                                        PLACEMENT_EACH_FLOOR,
                                        PLACEMENT_CELLS,
                                        PLACEMENT_ATTACH,
                                        PLACEMENT_CONDITION));
                    }
                }
            }
        }
        if (layer == PlacedFeature.Layer.SMALL && chance < 0) {
            root.get(FIELD_PLACEMENT).error("WORLDGEN_NEEDS_EACH_FLOOR");
            return null;
        }
        if (layer == PlacedFeature.Layer.LARGE && cells == null) {
            root.get(FIELD_PLACEMENT).error("WORLDGEN_NEEDS_CELLS");
            return null;
        }
        if (feature.isEmpty()) {
            return null;
        }
        if (layer == PlacedFeature.Layer.SMALL && !(feature.get() instanceof Feature.SingleBlock)) {
            root.get(FIELD_FEATURE).error("WORLDGEN_EACH_FLOOR_SINGLE_BLOCK");
            return null;
        }
        if (layer == PlacedFeature.Layer.LARGE && !(feature.get() instanceof Feature.Tree)) {
            root.get(FIELD_FEATURE).error("WORLDGEN_LARGE_NEEDS_TREE");
            return null;
        }
        return new PlacedFeature(
                id,
                feature.get(),
                biomes,
                priority,
                layer,
                layer == PlacedFeature.Layer.SMALL ? chance : 0,
                cells,
                conditions,
                WorldgenHash.seed(seed, Kind.PLACED_FEATURE.getFolder() + "/" + id));
    }

    /**
     * A template file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The template, if the file is good.
     */
    public Optional<Template> template(@NonNull String id, FieldReader from) {
        return compileFile(Kind.TEMPLATE, id, from, root -> buildTemplate(id, root));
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
            root.get("layers").error(ERROR_EMPTY_LIST);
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
            return block(reader);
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
        if (!BLOCK_ID.matcher(name).matches()) {
            reader.error("WORLDGEN_BAD_BLOCK_ID", name);
            return World.AIR;
        }
        if (knownBlocks != null && !knownBlocks.contains(name)) {
            reader.error("WORLDGEN_UNKNOWN_BLOCK", name);
        }
        return new Block(name, StateList.node(values));
    }

    /**
     * A structure file.
     *
     * @param id The ID.
     * @param from The referencing field, or null.
     * @return The structure, if the file is good.
     */
    public Optional<Structure> structure(@NonNull String id, FieldReader from) {
        return compileFile(Kind.STRUCTURE, id, from, root -> buildStructure(id, root));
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
        final FieldReader typeField = root.get(KEY_TYPE);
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
                        ERROR_UNKNOWN_TYPE,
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
                    ERROR_UNKNOWN_TYPE, rotation, ROTATION_RANDOM + ", " + ROTATION_NONE);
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
        final List<Structure> pieces = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        for (FieldReader entry :
                field.has("pieces") ? field.get("pieces").list() : List.<FieldReader>of()) {
            entry.warnUnknownFields(WorldgenSchemas.STRUCTURE_ENTRY);
            final FieldReader idField = entry.get("id");
            final Optional<Structure> found = structure(idField.string(), idField);
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                good = false;
            } else if (found.isEmpty()) {
                good = false;
            } else {
                pieces.add(found.get());
                weights.add(weight);
            }
        }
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
                    pieces,
                    weights.stream().mapToDouble(Double::doubleValue).toArray(),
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
        return compileFile(Kind.MATERIAL_SET, id, from, root -> buildMaterialSet(id, root));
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
        return compileFile(Kind.ROOM, id, from, root -> buildRoom(id, root));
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
                    id,
                    area[0],
                    area[1],
                    items,
                    root.get(WorldgenSchemas.FIELD_OPEN).bool(false));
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
        final List<Structure> houses = new ArrayList<>();
        final List<Double> houseWeights = new ArrayList<>();
        good &= weighted(field, "houses", houses, houseWeights);
        final List<Structure> outskirts = new ArrayList<>();
        final List<Double> outskirtWeights = new ArrayList<>();
        good &= weighted(field, "outskirts", outskirts, outskirtWeights);
        final List<Structure> core = new ArrayList<>();
        final List<Double> coreWeights = new ArrayList<>();
        good &= weighted(field, "core", core, coreWeights);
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
                    houses,
                    houseWeights.stream().mapToDouble(Double::doubleValue).toArray(),
                    houseCount[0],
                    houseCount[1],
                    outskirts,
                    outskirtWeights.stream().mapToDouble(Double::doubleValue).toArray(),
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
                    core,
                    coreWeights.stream().mapToDouble(Double::doubleValue).toArray(),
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
     * @param structures Where the structures go.
     * @param weights Where their weights go.
     * @return False after an error.
     */
    private boolean weighted(
            FieldReader field, String name, List<Structure> structures, List<Double> weights) {
        boolean good = true;
        for (FieldReader entry :
                field.has(name) ? field.get(name).list() : List.<FieldReader>of()) {
            entry.warnUnknownFields(WorldgenSchemas.STRUCTURE_ENTRY);
            final FieldReader idField = entry.get("id");
            final Optional<Structure> found = structure(idField.string(), idField);
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                good = false;
            } else if (found.isEmpty()) {
                good = false;
            } else {
                structures.add(found.get());
                weights.add(weight);
            }
        }
        return good;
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
        final double[] range = field.numbers(RANGE_LENGTH);
        if (range.length != RANGE_LENGTH || range[0] > range[1]) {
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
        return compileFile(Kind.BUILDING, id, from, root -> buildBuilding(id, root));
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
                    weightField.error(ERROR_NOT_POSITIVE);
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
                    weights.stream().mapToDouble(Double::doubleValue).toArray(),
                    upperWeights.stream().mapToDouble(Double::doubleValue).toArray(),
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
        return compileFile(Kind.ROAD, id, from, root -> buildRoad(id, root));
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
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                good = false;
                continue;
            }
            if (structure.isEmpty()) {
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
            field.get("structures").error(ERROR_EMPTY_LIST);
            return null;
        }
        // Stops at the ends alone aren't spread along the road
        final boolean ends = places.stream().allMatch(place -> place == RoadKind.Place.END);
        final double[] spacing =
                good && ends && !field.has(FIELD_SPACING)
                        ? new double[] {1, 1}
                        : field.get(FIELD_SPACING).numbers(RANGE_LENGTH);
        if (!good) {
            return null;
        }
        try {
            return new RoadKind.Stops(
                    structures,
                    weights.stream().mapToDouble(Double::doubleValue).toArray(),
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
                    WorldgenHash.seed(seed, Kind.ROAD.getFolder() + "/" + id));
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
            field.get(WorldgenSchemas.FIELD_MAX_LENGTH).error(ERROR_NOT_POSITIVE);
            return null;
        }
        if (stops == null || !field.has(WorldgenSchemas.FIELD_STOP_SPACING)) {
            return new RoadLevel(length, stops);
        }
        final FieldReader spacingField = field.get(WorldgenSchemas.FIELD_STOP_SPACING);
        final double[] spacing = spacingField.numbers(RANGE_LENGTH);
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
        return compileFile(Kind.STRUCTURE_SET, id, from, root -> buildStructureSet(id, root));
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
        final List<Structure> structures = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        boolean good = true;
        for (FieldReader entry : root.get("structures").list()) {
            entry.warnUnknownFields(WorldgenSchemas.STRUCTURE_ENTRY);
            final FieldReader idField = entry.get("id");
            final Optional<Structure> structure = structure(idField.string(), idField);
            final FieldReader weightField = entry.get(FIELD_WEIGHT);
            final double weight = weightField.number(1);
            if (weight <= 0) {
                weightField.error(ERROR_NOT_POSITIVE);
                good = false;
                continue;
            }
            if (structure.isEmpty()) {
                good = false;
                continue;
            }
            structures.add(structure.get());
            weights.add(weight);
        }
        if (good && structures.isEmpty()) {
            root.get("structures").error(ERROR_EMPTY_LIST);
            return null;
        }
        final Set<String> biomes = biomeSet(root.get(FIELD_BIOMES));
        final double[] yRange =
                root.has(FIELD_Y_RANGE)
                        ? root.get(FIELD_Y_RANGE).numbers(RANGE_LENGTH)
                        : new double[] {
                            WorldgenSchemas.DEFAULT_STRUCTURE_MIN_Y,
                            WorldgenSchemas.DEFAULT_STRUCTURE_MAX_Y
                        };
        if (!good) {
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
                                structures,
                                weights.stream().mapToDouble(Double::doubleValue).toArray(),
                                level.get(FIELD_SPACING).integer(spacing),
                                level.get(WorldgenSchemas.FIELD_SEPARATION).integer(separation),
                                level.get(FIELD_CHANCE).number(chance),
                                biomes,
                                (int) yRange[0],
                                (int) yRange[1],
                                root.get(FIELD_PRIORITY).integer(0),
                                WorldgenHash.seed(
                                        seed, Kind.STRUCTURE_SET.getFolder() + "/" + id));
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

    /**
     * Read a {@code cells} placement step.
     *
     * @param step The step.
     * @return The cells, or null after an error.
     */
    private PlacedFeature.Cells cellPlacement(@NonNull FieldReader step) {
        step.warnUnknownFields(
                WorldgenSchemas.PLACEMENT_TYPES.schemaOf(PLACEMENT_CELLS).orElseThrow(), KEY_TYPE);
        final FieldReader sizeField = step.get("size");
        final int[] size;
        if (sizeField.isNumber()) {
            final int across = sizeField.integer();
            size = new int[] {across, DEFAULT_CELL_HEIGHT, across};
        } else {
            final double[] read = sizeField.numbers(DensityNode.AXIS_COUNT);
            size = new int[] {(int) read[0], (int) read[1], (int) read[2]};
        }
        final FieldReader countField = step.get("candidates");
        final int candidates = countField.integer(1);
        double min = 0;
        double max = 0;
        DensityNode by = null;
        if (step.has(FIELD_SPACING)) {
            final FieldReader spacing = step.get(FIELD_SPACING);
            spacing.warnUnknownFields(WorldgenSchemas.SPACING);
            min = spacing.get("min").number(0);
            max = spacing.get("max").number(min);
            if (spacing.has("by")) {
                by = density(spacing.get("by"));
            }
        }
        try {
            return new PlacedFeature.Cells(size, candidates, min, max, by);
        } catch (IllegalArgumentException e) {
            step.error("WORLDGEN_BAD_CELLS", e.getMessage());
            return null;
        }
    }

    /**
     * Read which biomes something goes in: one ID or tag, or a list of them. A tag, written {@code
     * #mod:name}, means every biome whose {@code tags} list it.
     *
     * @param reader The field.
     * @return The biome IDs.
     */
    public Set<String> biomeSet(@NonNull FieldReader reader) {
        final List<FieldReader> entries = reader.isList() ? reader.list() : List.of(reader);
        final Set<String> out = new TreeSet<>();
        for (FieldReader entry : entries) {
            final String name = entry.string();
            if (name.isEmpty()) {
                continue;
            }
            if (!name.startsWith(TAG_PREFIX)) {
                checkBiomeExists(entry, name);
                out.add(name);
                continue;
            }
            final String tag = name.substring(TAG_PREFIX.length());
            boolean any = false;
            for (WorldgenData.DataFile file : data.all(Kind.BIOME)) {
                final Optional<Biome> biome = biome(file.id(), null);
                if (biome.isPresent() && biome.get().tags().contains(tag)) {
                    out.add(file.id());
                    any = true;
                }
            }
            if (!any) {
                entry.warn("WORLDGEN_EMPTY_TAG", tag);
            }
        }
        return out;
    }

    /**
     * Read a world type's spawn rule, using the defaults for anything it leaves out.
     *
     * @param field The {@code spawn} field.
     * @return The rule.
     */
    private static SpawnRule spawnRule(@NonNull FieldReader field) {
        field.warnUnknownFields(WorldgenSchemas.SPAWN);
        int minAir = SpawnRule.DEFAULT_MIN_AIR;
        if (field.has(FIELD_ANCHOR)) {
            final FieldReader anchor = field.get(FIELD_ANCHOR);
            anchor.warnUnknownFields(WorldgenSchemas.ANCHOR);
            final String type = anchor.get("type").string(SpawnRule.FLOOR);
            if (!SpawnRule.FLOOR.equals(type)) {
                anchor.get("type").warn("WORLDGEN_SPAWN_ANCHOR", type, SpawnRule.FLOOR);
            }
            minAir = anchor.get(FIELD_MIN_AIR).integer(SpawnRule.DEFAULT_MIN_AIR);
            if (minAir <= 0) {
                anchor.get(FIELD_MIN_AIR).error(ERROR_NOT_POSITIVE);
                minAir = SpawnRule.DEFAULT_MIN_AIR;
            }
        }
        int[] origin = {0, 0, 0};
        if (field.has("origin")) {
            final double[] values = field.get("origin").numbers(DensityNode.AXIS_COUNT);
            for (int axis = 0; axis < origin.length; ++axis) {
                origin[axis] = (int) values[axis];
            }
        }
        int radius = field.get(FIELD_RADIUS).integer(SpawnRule.DEFAULT_RADIUS);
        if (radius < 0) {
            field.get(FIELD_RADIUS).error(ERROR_NOT_POSITIVE);
            radius = SpawnRule.DEFAULT_RADIUS;
        }
        int minY = SpawnRule.DEFAULT_MIN_Y;
        int maxY = SpawnRule.DEFAULT_MAX_Y;
        if (field.has(FIELD_Y_RANGE)) {
            final double[] range = field.get(FIELD_Y_RANGE).numbers(2);
            if (range[0] > range[1]) {
                field.get(FIELD_Y_RANGE).error("WORLDGEN_BAD_RANGE");
            } else {
                minY = (int) range[0];
                maxY = (int) range[1];
            }
        }
        return new SpawnRule(minAir, origin[0], origin[1], origin[2], radius, minY, maxY);
    }

    /**
     * Combine the terrain styles a world type lists.
     *
     * @param root The world type file.
     * @param interpolation The world's sampling grid.
     * @param density The world type's own density, if it gives one, which weights can't read.
     * @return The combined terrain, or null after an error.
     */
    private Styles buildStyles(
            @NonNull FieldReader root, int @NonNull [] interpolation, DensityNode density) {
        final FieldReader listField = root.get("styles");
        List<TerrainStyle> listed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (FieldReader field : listField.list()) {
            if (seen.add(field.string())) {
                terrainStyle(field.string(), field).ifPresent(listed::add);
            }
        }
        final FieldReader fallbackField = root.get("fallback_style");
        final Optional<TerrainStyle> fallback = terrainStyle(fallbackField.string(), fallbackField);
        if (fallback.isPresent() && !fallback.get().shape()) {
            fallbackField.error("WORLDGEN_FALLBACK_NOT_SHAPE", fallback.get().id());
        }
        final FieldReader fadeField = root.get("style_fade");
        final double fade = fadeField.number(DEFAULT_STYLE_FADE);
        if (fade <= 0) {
            fadeField.error(ERROR_NOT_POSITIVE);
        }

        // A weight that reads any style's terrain would make the terrain depend on itself
        Set<DensityNode> terrain = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TerrainStyle style : listed) {
            addUnwrapped(terrain, style.density());
        }
        fallback.ifPresent(f -> addUnwrapped(terrain, f.density()));
        if (density != null) {
            addUnwrapped(terrain, density);
        }
        for (TerrainStyle style : listed) {
            if (reaches(
                    style.weight(), terrain, Collections.newSetFromMap(new IdentityHashMap<>()))) {
                listField.error("WORLDGEN_STYLE_WEIGHT_READS_TERRAIN", style.id());
            }
        }
        if (fallback.isEmpty() || failed.contains(root.getFile())) {
            return null;
        }

        List<Styles.Style> shapes = new ArrayList<>();
        List<TerrainStyle> overlays = new ArrayList<>();
        for (TerrainStyle style : listed) {
            if (style.shape()) {
                shapes.add(style.toStyle());
            } else {
                overlays.add(style);
            }
        }
        overlays.sort(
                Comparator.comparingInt(TerrainStyle::priority).thenComparing(TerrainStyle::id));
        List<Styles.Style> coarse = new ArrayList<>();
        List<Styles.Style> fine = new ArrayList<>();
        for (TerrainStyle overlay : overlays) {
            final boolean ownGrid =
                    overlay.cell() != null && !Arrays.equals(overlay.cell(), interpolation);
            (ownGrid ? fine : coarse).add(overlay.toStyle());
        }
        return new Styles(shapes, fallback.get().density(), coarse, fine, fade);
    }

    /**
     * Add a node to a set, and what it wraps: the target of a reference and the child of an
     * interpolation, since those give the same terrain.
     *
     * @param set The set.
     * @param node The node.
     */
    private static void addUnwrapped(@NonNull Set<DensityNode> set, @NonNull DensityNode node) {
        DensityNode at = node;
        while (true) {
            set.add(at);
            if (at instanceof Sources.Ref ref) {
                at = ref.target();
            } else if (at instanceof Interpolated) {
                at = at.children().getFirst();
            } else {
                return;
            }
        }
    }

    /**
     * Whether a function reads any of some nodes, directly or through its children.
     *
     * @param node The function.
     * @param targets The nodes.
     * @param visited Nodes already checked, so shared subtrees are checked once.
     * @return True if it does.
     */
    private static boolean reaches(
            @NonNull DensityNode node,
            @NonNull Set<DensityNode> targets,
            @NonNull Set<DensityNode> visited) {
        if (targets.contains(node)) {
            return true;
        }
        if (!visited.add(node)) {
            return false;
        }
        for (DensityNode child : node.children()) {
            if (reaches(child, targets, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Add a parameter for each style weight a biome names in its climate, as {@code style:<id>}, so
     * only worlds whose biomes use them pay for them.
     *
     * @param styles The world's styles.
     * @param biomes The world's biomes.
     * @param parameters The parameters, added to.
     * @param listed The listed parameter IDs, added to.
     */
    private static void addStyleParameters(
            @NonNull Styles styles,
            @NonNull List<Biome> biomes,
            @NonNull List<Parameter> parameters,
            @NonNull List<String> listed) {
        Map<String, Styles.Style> byName = new HashMap<>();
        for (Styles.Style style : styles.allStyles()) {
            byName.put(TerrainStyle.PARAMETER_PREFIX + style.id(), style);
        }
        SortedSet<String> wanted = new TreeSet<>();
        for (Biome biome : biomes) {
            for (String name : biome.climate().keySet()) {
                if (byName.containsKey(name) && !listed.contains(name)) {
                    wanted.add(name);
                }
            }
        }
        for (String name : wanted) {
            parameters.add(
                    new Parameter(
                            name,
                            new Arithmetic.Clamp(byName.get(name).weight(), 0, 1),
                            new Interval(0, 1)));
            listed.add(name);
        }
    }

    /**
     * Whether a climate name means one of the parameters a world type lists, compiled or not.
     *
     * @param listed The listed parameter IDs.
     * @param name The name a biome used.
     * @return True if it is a full ID or a short name of a listed parameter.
     */
    private static boolean namesListed(@NonNull List<String> listed, @NonNull String name) {
        return listed.stream()
                .anyMatch(id -> id.equals(name) || id.substring(id.indexOf(':') + 1).equals(name));
    }

    /**
     * Which parameter a biome's climate name means: the full ID, or the short name when only one
     * parameter has it.
     *
     * @param parameters The world type's parameters.
     * @param name The name the biome used.
     * @return The parameter's index, or -1 if none or more than one match.
     */
    private static int parameterIndex(@NonNull List<Parameter> parameters, @NonNull String name) {
        int found = -1;
        for (int i = 0; i < parameters.size(); ++i) {
            if (parameters.get(i).id().equals(name)) {
                return i;
            }
            if (parameters.get(i).shortName().equals(name)) {
                if (found >= 0) {
                    return -1;
                }
                found = i;
            }
        }
        return found;
    }

    /**
     * The data being compiled.
     *
     * @return The data.
     */
    public WorldgenData getData() {
        return data;
    }

    /**
     * The world seed.
     *
     * @return The seed.
     */
    public long getSeed() {
        return seed;
    }

    /**
     * Warn about an object's fields its type's schema doesn't declare, if it declares one.
     *
     * @param reader The object.
     * @param registry Its kind's types.
     * @param type Its type.
     */
    private static void warnUnknown(
            @NonNull FieldReader reader, @NonNull TypeRegistry<?> registry, @NonNull String type) {
        registry.schemaOf(type).ifPresent(schema -> reader.warnUnknownFields(schema, KEY_TYPE));
    }
}
