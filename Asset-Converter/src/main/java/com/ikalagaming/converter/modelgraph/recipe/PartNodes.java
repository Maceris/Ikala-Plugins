package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.export.Glb;
import com.ikalagaming.converter.modelgraph.field.MeshField;
import com.ikalagaming.converter.modelgraph.field.Operations;
import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nodes for character parts made by graph: the mannequin's body as a field, to build on and to
 * start at its seams, and the part output, whose mesh partgen fits like any hand-made part (see
 * Ikala-Characters' docs/design/Generated Parts.md).
 *
 * <p>Both read a mannequin reference, which partgen's {@code mannequin} command writes: each slot's
 * skin as {@code slot_<slot>}, each seam ring as {@code seam_<seam>} and each clothing form over a
 * clothed slot as {@code form_<form>_<slot>}.
 */
public final class PartNodes {
    /** The Body node: the mannequin's slots as a field. */
    public static final String BODY = "field/body";

    /** The part output: a character part's mesh. */
    public static final String PART = "model/part";

    /** A mannequin reference file, relative to the graph. */
    public static final String REFERENCE = "reference";

    /** The mannequin's slots a Body node gives. */
    public static final String BODY_SLOTS = "body";

    /** The clothing form a Body node gives in place of the skin. */
    public static final String FORM = "form";

    /** Each slot's color, as #rrggbb in sRGB. */
    public static final String COLORS = "colors";

    /** The mannequin's slots a part fills, for partgen's brief. */
    public static final String COVERS = "covers";

    /** The slots a part leaves unclothed, for partgen's brief. */
    public static final String UNCLOTHED = "unclothed";

    /** The palette channel each slot's color takes, in order, like skin or eyes. */
    public static final String CHANNELS = "channels";

    /** The layers a part hides, like hair on a wolf's head; none for "none". */
    public static final String HIDES_LAYERS = "hidesLayers";

    /** The sockets a part hides, like horns under a closed helmet. */
    public static final String HIDES_SOCKETS = "hidesSockets";

    /** Further sliders or slider groups a part locks in the editor. */
    public static final String LOCKS = "locks";

    /** The tags of the body parts a part may take the place of when worn as an item. */
    public static final String REPLACES = "replaces";

    /** What a brief's hides names for a part that hides nothing its rule would. */
    public static final String NONE = "none";

    /** The part's material template in partgen, like fur. */
    public static final String MATERIAL = "material";

    /** What the part is, for partgen's brief. */
    public static final String DESCRIPTION = "description";

    /** The part's tags, separated by commas. */
    public static final String TAGS = "tags";

    /** What a reference's slot skins are named after. */
    public static final String SLOT_PREFIX = "slot_";

    /** What a reference's seam rings are named after. */
    public static final String SEAM_PREFIX = "seam_";

    /** What a reference's clothing forms are named after. */
    public static final String FORM_PREFIX = "form_";

    /** The colors slots take unless set, in order, as #rrggbb. */
    public static final List<String> DEFAULT_COLORS =
            List.of("#8a8580", "#3a3535", "#1e1c1b", "#a08060", "#606a78", "#7a5040");

    /** A fully opaque alpha. */
    private static final float OPAQUE = 1;

    /** Bodies read, by file, its stamp and what was asked for. */
    private static final Map<String, List<MeshField.Surface>> BODIES = new ConcurrentHashMap<>();

    /** Not made. */
    private PartNodes() {}

    /**
     * Register the nodes.
     *
     * @param library The library.
     */
    static void install(@NonNull ModelLibrary library) {
        library.registerGeometry(
                BODY,
                "Body",
                SdfNodes.FIELDS,
                List.of(),
                List.of(new NodeTypes.Pin(ModelLibrary.FIELD, ModelLibrary.FIELD)),
                List.of(REFERENCE, BODY_SLOTS, FORM, ModelLibrary.SLOT),
                PartNodes::body);
        library.registerGeometry(
                PART,
                "Part Output",
                ModelLibrary.OUTPUTS,
                List.of(new NodeTypes.Pin(ModelLibrary.MESH, ModelLibrary.MESH)),
                List.of(),
                List.of(
                        ModelLibrary.SLOTS,
                        COLORS,
                        REFERENCE,
                        ModelLibrary.PARAMETERS,
                        COVERS,
                        UNCLOTHED,
                        CHANNELS,
                        HIDES_LAYERS,
                        HIDES_SOCKETS,
                        LOCKS,
                        REPLACES,
                        MATERIAL,
                        DESCRIPTION,
                        TAGS),
                PartNodes::part);
    }

    /**
     * The mannequin's slots as one field, each closed across its open seams.
     *
     * @param input The node's input.
     * @return The field.
     */
    private static Geometry body(NodeInput input) {
        final Path file = input.file(REFERENCE);
        final List<String> names = names(input.text(BODY_SLOTS));
        if (names.isEmpty()) {
            throw new GridException("body names no slots, like 'lowerLeg.L, foot.L'");
        }
        final String form = input.text(FORM);
        final String slot = input.text(ModelLibrary.SLOT);
        final List<MeshField.Surface> surfaces = surfaces(file, names, form);
        Sdf field = new MeshField(surfaces.getFirst(), slot);
        for (int i = 1; i < surfaces.size(); ++i) {
            field =
                    new Operations.Combined(
                            Operations.Blend.UNION, field, new MeshField(surfaces.get(i), slot), 0);
        }
        return new Geometry.Field(field);
    }

    /**
     * What tells one version of a reference from the next without reading it: its time and size.
     *
     * @param file The reference.
     * @return Its stamp.
     * @throws IOException If the file can't be looked at.
     */
    private static String stamp(Path file) throws IOException {
        return Files.getLastModifiedTime(file) + "|" + Files.size(file);
    }

    /**
     * What a node's cache key needs to hold for the reference it reads, so that it runs again when
     * the file changes.
     *
     * @param params The node's parameters.
     * @param folder The folder the reference is relative to.
     * @return The reference's stamp, or empty for a node without one or whose file can't be looked
     *     at, which fails when it runs.
     */
    static String referenceStamp(@NonNull Map<String, String> params, @NonNull Path folder) {
        final String name = params.getOrDefault(REFERENCE, "").strip();
        if (name.isEmpty()) {
            return "";
        }
        try {
            return stamp(folder.resolve(name).normalize());
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Read slots' meshes from a reference, closed and ready, reusing what was read before while the
     * file is unchanged.
     *
     * @param file The reference.
     * @param names The slots.
     * @param form The clothing form, or empty for the skin.
     * @return Each slot's surface.
     */
    private static List<MeshField.Surface> surfaces(Path file, List<String> names, String form) {
        final String stamp;
        try {
            stamp = stamp(file);
        } catch (IOException e) {
            throw new GridException("can't read the reference " + file + ": " + e.getMessage());
        }
        final String key = file.toAbsolutePath() + "|" + stamp + "|" + names + "|" + form;
        final List<MeshField.Surface> known = BODIES.get(key);
        if (known != null) {
            return known;
        }
        final Map<String, Glb.Piece> pieces = read(file);
        final List<MeshField.Surface> surfaces = new ArrayList<>();
        for (String name : names) {
            final String wanted =
                    form.isEmpty() ? SLOT_PREFIX + name : FORM_PREFIX + form + "_" + name;
            final Glb.Piece piece = pieces.get(wanted);
            if (piece == null || piece.triangles().length == 0) {
                throw new GridException(
                        "the reference "
                                + file.getFileName()
                                + " has no "
                                + wanted
                                + (form.isEmpty() ? "" : "; only clothed slots have forms"));
            }
            final double[] positions = new double[piece.positions().length];
            for (int i = 0; i < positions.length; ++i) {
                positions[i] = piece.positions()[i];
            }
            final MeshField.Triangles closed = MeshField.capped(positions, piece.triangles());
            try {
                surfaces.add(MeshField.surface(closed.positions(), closed.triangles()));
            } catch (IllegalArgumentException e) {
                throw new GridException(
                        wanted + " in " + file.getFileName() + ": " + lower(e.getMessage()));
            }
        }
        BODIES.put(key, List.copyOf(surfaces));
        return surfaces;
    }

    /**
     * Read a reference's pieces.
     *
     * @param file The reference.
     * @return Its pieces.
     */
    private static Map<String, Glb.Piece> read(Path file) {
        try {
            return Glb.read(file);
        } catch (IOException e) {
            throw new GridException("can't read the reference " + file + ": " + e.getMessage());
        }
    }

    /**
     * A part's mesh, with the reference's seam rings as its point groups.
     *
     * @param input The node's input.
     * @return The mesh.
     */
    private static Geometry part(NodeInput input) {
        final Geometry.Mesh mesh = input.mesh(ModelLibrary.MESH);
        if (mesh.grid() != null) {
            throw new GridException(
                    "a part output takes a mesh off the grid, as Mesh from Field makes");
        }
        colors(input.text(COLORS), input.slots());
        if (input.text(REFERENCE).isEmpty()) {
            return mesh;
        }
        final Map<String, float[]> groups = new LinkedHashMap<>(mesh.groups());
        for (Glb.Piece piece : read(input.file(REFERENCE)).values()) {
            if (piece.name().startsWith(SEAM_PREFIX) && piece.lines().length > 0) {
                groups.put(piece.name(), ring(piece));
            }
        }
        return new Geometry.Mesh(mesh.data(), mesh.slots(), groups, null);
    }

    /**
     * A seam ring's points in order round the ring.
     *
     * @param piece The ring's lines.
     * @return Its points, x, y, z.
     */
    private static float[] ring(Glb.Piece piece) {
        final int[] lines = piece.lines();
        final Map<Integer, Integer> next = new LinkedHashMap<>();
        for (int i = 0; i < lines.length; i += 2) {
            next.putIfAbsent(lines[i], lines[i + 1]);
        }
        final List<Integer> order = new ArrayList<>();
        int at = lines[0];
        while (next.containsKey(at) && !order.contains(at)) {
            order.add(at);
            at = next.get(at);
        }
        final float[] out = new float[order.size() * 3];
        for (int i = 0; i < order.size(); ++i) {
            System.arraycopy(piece.positions(), order.get(i) * 3, out, i * 3, 3);
        }
        return out;
    }

    /**
     * A partgen brief for a graph's part, as JSON: a body part whose source is the graph, filling
     * the slots its part output covers.
     *
     * @param settings The part output's settings.
     * @param id The brief's ID.
     * @param graph The graph's file.
     * @return The brief, a list of one as partgen reads briefs.
     * @throws GridException If it covers no slots or the ID isn't one partgen takes.
     */
    public static String brief(
            @NonNull Map<String, String> settings, @NonNull String id, @NonNull Path graph) {
        if (!id.matches("[a-z0-9_]+")) {
            throw new GridException(
                    "a part's name is lowercase letters, digits and underscores for partgen, not "
                            + id);
        }
        final List<String> covers = names(settings.getOrDefault(COVERS, ""));
        if (covers.isEmpty()) {
            throw new GridException(
                    "covers is missing: the mannequin's slots the part fills, like 'lowerLeg.L,"
                            + " foot.L'");
        }
        final StringBuilder out = new StringBuilder("[{");
        out.append(json("id")).append(':').append(json(id));
        out.append(',').append(json("kind")).append(':').append(json("body"));
        final String material = settings.getOrDefault(MATERIAL, "").strip();
        if (!material.isEmpty()) {
            out.append(',').append(json("material")).append(':').append(json(material));
        }
        out.append(',').append(json("slots")).append(':').append(jsonList(covers));
        final List<String> unclothed = names(settings.getOrDefault(UNCLOTHED, ""));
        if (!unclothed.isEmpty()) {
            out.append(',').append(json("unclothed")).append(':').append(jsonList(unclothed));
        }
        final List<String> channels = names(settings.getOrDefault(CHANNELS, ""));
        if (!channels.isEmpty()) {
            out.append(',').append(json("channels")).append(':').append(jsonList(channels));
        }
        final String layers = settings.getOrDefault(HIDES_LAYERS, "").strip();
        final List<String> sockets = names(settings.getOrDefault(HIDES_SOCKETS, ""));
        if (!layers.isEmpty() || !sockets.isEmpty()) {
            final StringBuilder hides = new StringBuilder("{");
            if (!layers.isEmpty()) {
                hides.append(json("layers"))
                        .append(':')
                        .append(jsonList(NONE.equals(layers) ? List.of() : names(layers)));
            }
            if (!sockets.isEmpty()) {
                if (hides.length() > 1) {
                    hides.append(',');
                }
                hides.append(json("sockets")).append(':').append(jsonList(sockets));
            }
            out.append(',').append(json("hides")).append(':').append(hides).append('}');
        }
        for (String key : List.of(LOCKS, REPLACES)) {
            final List<String> named = names(settings.getOrDefault(key, ""));
            if (!named.isEmpty()) {
                out.append(',').append(json(key)).append(':').append(jsonList(named));
            }
        }
        out.append(',')
                .append(json("source"))
                .append(':')
                .append(json(graph.toAbsolutePath().normalize().toString().replace('\\', '/')));
        final String description = settings.getOrDefault(DESCRIPTION, "").strip();
        out.append(',')
                .append(json("description"))
                .append(':')
                .append(
                        json(
                                description.isEmpty()
                                        ? "a part made by a geometry graph"
                                        : description));
        out.append(',')
                .append(json("tags"))
                .append(':')
                .append(jsonList(names(settings.getOrDefault(TAGS, ""))));
        return out.append("}]").toString();
    }

    /**
     * A JSON string.
     *
     * @param text The text.
     * @return It quoted.
     */
    private static String json(String text) {
        final StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') {
                out.append('\\');
            }
            if (c < 0x20) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    /**
     * A JSON list of strings.
     *
     * @param texts The strings.
     * @return The list.
     */
    private static String jsonList(List<String> texts) {
        return "[" + String.join(",", texts.stream().map(PartNodes::json).toList()) + "]";
    }

    /**
     * Each slot's color, linear red, green, blue and alpha.
     *
     * @param text The colors, #rrggbb separated by commas, one per slot or none.
     * @param slots The slots.
     * @return The colors.
     */
    public static List<float[]> colors(@NonNull String text, @NonNull List<String> slots) {
        final List<String> given = names(text);
        if (!given.isEmpty() && given.size() != slots.size()) {
            throw new GridException(
                    "colors gives "
                            + given.size()
                            + " colors for "
                            + slots.size()
                            + " slots; give one each, or none");
        }
        final List<float[]> out = new ArrayList<>();
        for (int i = 0; i < slots.size(); ++i) {
            final String hex =
                    given.isEmpty() ? DEFAULT_COLORS.get(i % DEFAULT_COLORS.size()) : given.get(i);
            if (!hex.matches("#[0-9a-fA-F]{6}")) {
                throw new GridException("a color is #rrggbb, not " + hex);
            }
            final int rgb = Integer.parseInt(hex.substring(1), 16);
            out.add(
                    new float[] {
                        linear(rgb >> 16 & 0xff),
                        linear(rgb >> 8 & 0xff),
                        linear(rgb & 0xff),
                        OPAQUE
                    });
        }
        return out;
    }

    /**
     * An sRGB channel as linear.
     *
     * @param channel The channel, 0 to 255.
     * @return Its linear value, 0 to 1.
     */
    private static float linear(int channel) {
        final double c = channel / 255.0;
        return (float) (c <= 0.040_45 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
    }

    /**
     * Names separated by commas.
     *
     * @param text The text.
     * @return The names, stripped, empty ones left out.
     */
    private static List<String> names(String text) {
        final List<String> out = new ArrayList<>();
        for (String name : text.split(",")) {
            if (!name.isBlank()) {
                out.add(name.strip());
            }
        }
        return out;
    }

    /**
     * A message with its first letter lowercase.
     *
     * @param message The message.
     * @return It.
     */
    private static String lower(String message) {
        return message.isEmpty()
                ? message
                : Character.toLowerCase(message.charAt(0)) + message.substring(1);
    }
}
