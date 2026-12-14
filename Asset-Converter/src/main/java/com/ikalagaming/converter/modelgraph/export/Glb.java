package com.ikalagaming.converter.modelgraph.export;

import lombok.NonNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes the little of binary glTF (.glb) that character parts need: named meshes of
 * triangles or lines, with positions in meters, and plain materials. Reading applies each node's
 * transform, so positions come out in the file's space; glTF's y is up.
 */
public final class Glb {
    /** The file's magic number, "glTF". */
    private static final int MAGIC = 0x46546C67;

    /** The glTF version written and read. */
    private static final int VERSION = 2;

    /** The JSON chunk's type. */
    private static final int JSON_CHUNK = 0x4E4F534A;

    /** The binary chunk's type. */
    private static final int BIN_CHUNK = 0x004E4942;

    /** The header's size, in bytes. */
    private static final int HEADER = 12;

    /** A chunk header's size. */
    private static final int CHUNK_HEADER = 8;

    /** Triangles' primitive mode. */
    public static final int TRIANGLES = 4;

    /** Lines' primitive mode. */
    public static final int LINES = 1;

    /** A float accessor's component type. */
    private static final int FLOAT = 5126;

    /** An unsigned int accessor's component type. */
    private static final int UNSIGNED_INT = 5125;

    /** An unsigned short accessor's component type. */
    private static final int UNSIGNED_SHORT = 5123;

    /** An unsigned byte accessor's component type. */
    private static final int UNSIGNED_BYTE = 5121;

    /** The extras key point groups are written under. */
    public static final String POINT_GROUPS = "pointGroups";

    /**
     * A named node's mesh, its primitives merged.
     *
     * @param name The node's name.
     * @param positions Positions, x, y, z one after another, in the file's space.
     * @param triangles Triangles' corners, three each.
     * @param lines Lines' ends, two each.
     */
    public record Piece(
            @NonNull String name,
            float @NonNull [] positions,
            int @NonNull [] triangles,
            int @NonNull [] lines) {}

    /**
     * A material.
     *
     * @param name Its name.
     * @param color Its base color, linear red, green, blue and alpha.
     * @param roughness Its roughness.
     */
    public record Material(@NonNull String name, float @NonNull [] color, float roughness) {}

    /**
     * One primitive of a mesh being written.
     *
     * @param mode Its mode, {@link #TRIANGLES} or {@link #LINES}.
     * @param indices Its indices into the mesh's vertices.
     * @param material Its material's index, or -1 for none.
     */
    public record Primitive(int mode, int @NonNull [] indices, int material) {}

    /** Not made. */
    private Glb() {}

    /**
     * Read a file's named meshes.
     *
     * @param file The file.
     * @return Each node with a mesh, by name, in file order.
     * @throws IOException If it can't be read or isn't a glb this reads.
     */
    public static Map<String, Piece> read(@NonNull Path file) throws IOException {
        final ByteBuffer bytes =
                ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.remaining() < HEADER + CHUNK_HEADER || bytes.getInt(0) != MAGIC) {
            throw new IOException(file + " isn't a glb");
        }
        final int jsonLength = bytes.getInt(HEADER);
        if (bytes.getInt(HEADER + 4) != JSON_CHUNK) {
            throw new IOException(file + " has no JSON chunk first");
        }
        final String text =
                new String(
                        bytes.array(), HEADER + CHUNK_HEADER, jsonLength, StandardCharsets.UTF_8);
        final int binAt = HEADER + CHUNK_HEADER + jsonLength;
        ByteBuffer bin = ByteBuffer.allocate(0);
        if (binAt + CHUNK_HEADER <= bytes.limit() && bytes.getInt(binAt + 4) == BIN_CHUNK) {
            bin =
                    bytes.slice(binAt + CHUNK_HEADER, bytes.getInt(binAt))
                            .order(ByteOrder.LITTLE_ENDIAN);
        }
        final Map<String, Object> json;
        try {
            json = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        } catch (RuntimeException e) {
            throw new IOException(file + " has bad JSON: " + e.getMessage(), e);
        }
        return new Reader(json, bin).pieces();
    }

    /** Reads a parsed file's meshes. */
    private static final class Reader {
        /** The JSON. */
        private final Map<String, Object> json;

        /** The binary chunk. */
        private final ByteBuffer bin;

        /** What has been read. */
        private final Map<String, Piece> pieces = new LinkedHashMap<>();

        /**
         * Set up.
         *
         * @param json The JSON.
         * @param bin The binary chunk.
         */
        Reader(Map<String, Object> json, ByteBuffer bin) {
            this.json = json;
            this.bin = bin;
        }

        /**
         * Read every node's mesh, from the scene's roots down.
         *
         * @return The pieces.
         * @throws IOException If something can't be read.
         */
        Map<String, Piece> pieces() throws IOException {
            final List<Object> nodes = list(json.get("nodes"));
            final boolean[] child = new boolean[nodes.size()];
            for (Object node : nodes) {
                for (Object c : list(map(node).get("children"))) {
                    child[number(c).intValue()] = true;
                }
            }
            for (int i = 0; i < nodes.size(); ++i) {
                if (!child[i]) {
                    visit(nodes, i, identity());
                }
            }
            return pieces;
        }

        /**
         * Read a node and its children.
         *
         * @param nodes The nodes.
         * @param index The node.
         * @param parent Its parent's transform, column major.
         * @throws IOException If something can't be read.
         */
        private void visit(List<Object> nodes, int index, double[] parent) throws IOException {
            final Map<String, Object> node = map(nodes.get(index));
            final double[] transform = multiply(parent, local(node));
            final Object mesh = node.get("mesh");
            if (mesh != null) {
                final String name = String.valueOf(node.getOrDefault("name", "node" + index));
                pieces.put(
                        name,
                        piece(
                                name,
                                map(list(json.get("meshes")).get(number(mesh).intValue())),
                                transform));
            }
            for (Object c : list(node.get("children"))) {
                visit(nodes, number(c).intValue(), transform);
            }
        }

        /**
         * Read a mesh's primitives as one piece.
         *
         * @param name The node's name.
         * @param mesh The mesh.
         * @param transform The node's transform.
         * @return The piece.
         * @throws IOException If something can't be read.
         */
        private Piece piece(String name, Map<String, Object> mesh, double[] transform)
                throws IOException {
            final List<float[]> positions = new ArrayList<>();
            final List<int[]> triangles = new ArrayList<>();
            final List<int[]> lines = new ArrayList<>();
            int base = 0;
            for (Object p : list(mesh.get("primitives"))) {
                final Map<String, Object> primitive = map(p);
                final Object position = map(primitive.get("attributes")).get("POSITION");
                if (position == null) {
                    continue;
                }
                final float[] points = floats(number(position).intValue());
                for (int i = 0; i < points.length; i += 3) {
                    final double x = points[i];
                    final double y = points[i + 1];
                    final double z = points[i + 2];
                    for (int b = 0; b < 3; ++b) {
                        points[i + b] =
                                (float)
                                        (transform[b] * x
                                                + transform[4 + b] * y
                                                + transform[8 + b] * z
                                                + transform[12 + b]);
                    }
                }
                final int count = points.length / 3;
                int[] indices;
                if (primitive.get("indices") != null) {
                    indices = ints(number(primitive.get("indices")).intValue());
                } else {
                    indices = new int[count];
                    Arrays.setAll(indices, i -> i);
                }
                for (int i = 0; i < indices.length; ++i) {
                    indices[i] += base;
                }
                final int mode = number(primitive.getOrDefault("mode", TRIANGLES)).intValue();
                if (mode == TRIANGLES) {
                    triangles.add(indices);
                } else if (mode == LINES) {
                    lines.add(indices);
                } else {
                    throw new IOException(name + " has primitives of mode " + mode);
                }
                positions.add(points);
                base += count;
            }
            return new Piece(name, join(positions), joinInts(triangles), joinInts(lines));
        }

        /**
         * Read a float accessor.
         *
         * @param accessor Its index.
         * @return Its values.
         * @throws IOException If it isn't floats.
         */
        private float[] floats(int accessor) throws IOException {
            final Map<String, Object> a = map(list(json.get("accessors")).get(accessor));
            if (number(a.get("componentType")).intValue() != FLOAT) {
                throw new IOException("positions aren't floats");
            }
            final int width = width(String.valueOf(a.get("type")));
            final int count = number(a.get("count")).intValue();
            final Map<String, Object> view = view(a);
            final int stride = number(view.getOrDefault("byteStride", width * 4)).intValue();
            final int start = offset(view) + number(a.getOrDefault("byteOffset", 0)).intValue();
            final float[] out = new float[count * width];
            for (int i = 0; i < count; ++i) {
                for (int b = 0; b < width; ++b) {
                    out[i * width + b] = bin.getFloat(start + i * stride + b * 4);
                }
            }
            return out;
        }

        /**
         * Read an index accessor.
         *
         * @param accessor Its index.
         * @return Its values.
         * @throws IOException If it isn't whole numbers.
         */
        private int[] ints(int accessor) throws IOException {
            final Map<String, Object> a = map(list(json.get("accessors")).get(accessor));
            final int type = number(a.get("componentType")).intValue();
            final int count = number(a.get("count")).intValue();
            final int start = offset(view(a)) + number(a.getOrDefault("byteOffset", 0)).intValue();
            final int[] out = new int[count];
            for (int i = 0; i < count; ++i) {
                out[i] =
                        switch (type) {
                            case UNSIGNED_INT -> bin.getInt(start + i * 4);
                            case UNSIGNED_SHORT -> Short.toUnsignedInt(bin.getShort(start + i * 2));
                            case UNSIGNED_BYTE -> Byte.toUnsignedInt(bin.get(start + i));
                            default -> throw new IOException("indices of type " + type);
                        };
            }
            return out;
        }

        /**
         * An accessor's buffer view.
         *
         * @param accessor The accessor.
         * @return Its view.
         */
        private Map<String, Object> view(Map<String, Object> accessor) {
            return map(
                    list(json.get("bufferViews"))
                            .get(number(accessor.get("bufferView")).intValue()));
        }

        /**
         * A buffer view's start in the binary chunk.
         *
         * @param view The view.
         * @return Its offset.
         * @throws IOException If it reads another buffer.
         */
        private static int offset(Map<String, Object> view) throws IOException {
            if (number(view.getOrDefault("buffer", 0)).intValue() != 0) {
                throw new IOException("only the glb's own buffer is read");
            }
            return number(view.getOrDefault("byteOffset", 0)).intValue();
        }
    }

    /**
     * How many numbers an accessor type has.
     *
     * @param type The type.
     * @return The count.
     * @throws IOException If it isn't one read.
     */
    private static int width(String type) throws IOException {
        return switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            default -> throw new IOException("accessors of type " + type);
        };
    }

    /**
     * A node's own transform, column major.
     *
     * @param node The node.
     * @return The transform.
     */
    private static double[] local(Map<String, Object> node) {
        if (node.get("matrix") != null) {
            final List<Object> m = list(node.get("matrix"));
            final double[] out = new double[16];
            for (int i = 0; i < 16; ++i) {
                out[i] = number(m.get(i)).doubleValue();
            }
            return out;
        }
        final double[] t = vector(node.get("translation"), new double[] {0, 0, 0});
        final double[] r = vector(node.get("rotation"), new double[] {0, 0, 0, 1});
        final double[] s = vector(node.get("scale"), new double[] {1, 1, 1});
        final double x = r[0];
        final double y = r[1];
        final double z = r[2];
        final double w = r[3];
        final double[] out = {
            (1 - 2 * (y * y + z * z)) * s[0],
            2 * (x * y + z * w) * s[0],
            2 * (x * z - y * w) * s[0],
            0,
            2 * (x * y - z * w) * s[1],
            (1 - 2 * (x * x + z * z)) * s[1],
            2 * (y * z + x * w) * s[1],
            0,
            2 * (x * z + y * w) * s[2],
            2 * (y * z - x * w) * s[2],
            (1 - 2 * (x * x + y * y)) * s[2],
            0,
            t[0],
            t[1],
            t[2],
            1
        };
        return out;
    }

    /**
     * The identity transform.
     *
     * @return It.
     */
    private static double[] identity() {
        final double[] out = new double[16];
        out[0] = out[5] = out[10] = out[15] = 1;
        return out;
    }

    /**
     * Multiply column-major transforms.
     *
     * @param a The left.
     * @param b The right.
     * @return a b.
     */
    private static double[] multiply(double[] a, double[] b) {
        final double[] out = new double[16];
        for (int column = 0; column < 4; ++column) {
            for (int row = 0; row < 4; ++row) {
                double sum = 0;
                for (int k = 0; k < 4; ++k) {
                    sum += a[k * 4 + row] * b[column * 4 + k];
                }
                out[column * 4 + row] = sum;
            }
        }
        return out;
    }

    /**
     * A JSON array of numbers, or a default.
     *
     * @param value The array, or null.
     * @param otherwise The default.
     * @return The numbers.
     */
    private static double[] vector(Object value, double[] otherwise) {
        if (value == null) {
            return otherwise;
        }
        final List<Object> list = list(value);
        final double[] out = new double[list.size()];
        for (int i = 0; i < out.length; ++i) {
            out[i] = number(list.get(i)).doubleValue();
        }
        return out;
    }

    /**
     * A JSON object.
     *
     * @param value The value.
     * @return It as a map, or an empty one if it is null.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value == null ? Map.of() : (Map<String, Object>) value;
    }

    /**
     * A JSON array.
     *
     * @param value The value.
     * @return It as a list, or an empty one if it is null.
     */
    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return value == null ? List.of() : (List<Object>) value;
    }

    /**
     * A JSON number.
     *
     * @param value The value.
     * @return It.
     */
    private static Number number(Object value) {
        return (Number) value;
    }

    /**
     * Join arrays.
     *
     * @param parts The arrays.
     * @return One array.
     */
    private static float[] join(List<float[]> parts) {
        int total = 0;
        for (float[] part : parts) {
            total += part.length;
        }
        final float[] out = new float[total];
        int at = 0;
        for (float[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    /**
     * Join arrays.
     *
     * @param parts The arrays.
     * @return One array.
     */
    private static int[] joinInts(List<int[]> parts) {
        int total = 0;
        for (int[] part : parts) {
            total += part.length;
        }
        final int[] out = new int[total];
        int at = 0;
        for (int[] part : parts) {
            System.arraycopy(part, 0, out, at, part.length);
            at += part.length;
        }
        return out;
    }

    /** Gathers meshes and materials and writes them as a glb. */
    public static final class Writer {
        /** The binary chunk so far. */
        private final ByteArrayOutputStream bin = new ByteArrayOutputStream();

        /** Buffer views, as JSON. */
        private final List<String> views = new ArrayList<>();

        /** Accessors, as JSON. */
        private final List<String> accessors = new ArrayList<>();

        /** Meshes, as JSON. */
        private final List<String> meshes = new ArrayList<>();

        /** Nodes, as JSON. */
        private final List<String> nodes = new ArrayList<>();

        /** Materials, as JSON. */
        private final List<String> materials = new ArrayList<>();

        /** The scene's extras, as JSON, or null for none. */
        private String extras;

        /**
         * Add a material.
         *
         * @param material The material.
         * @return Its index.
         */
        public int material(@NonNull Material material) {
            final float[] c = material.color();
            materials.add(
                    "{\"name\":"
                            + string(material.name())
                            + ",\"pbrMetallicRoughness\":{\"baseColorFactor\":["
                            + c[0]
                            + ","
                            + c[1]
                            + ","
                            + c[2]
                            + ","
                            + c[3]
                            + "],\"metallicFactor\":0,\"roughnessFactor\":"
                            + material.roughness()
                            + "}}");
            return materials.size() - 1;
        }

        /**
         * Add a mesh in a node of its own name.
         *
         * @param name The name.
         * @param positions Positions, x, y, z one after another, in meters.
         * @param normals Normals the same way, or null for none.
         * @param primitives Its primitives.
         */
        public void mesh(
                @NonNull String name,
                float @NonNull [] positions,
                float[] normals,
                @NonNull List<Primitive> primitives) {
            final int count = positions.length / 3;
            final float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
            final float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
            for (int i = 0; i < positions.length; ++i) {
                min[i % 3] = Math.min(min[i % 3], positions[i]);
                max[i % 3] = Math.max(max[i % 3], positions[i]);
            }
            final int position = floats(positions);
            accessors.add(
                    "{\"bufferView\":"
                            + position
                            + ",\"componentType\":"
                            + FLOAT
                            + ",\"count\":"
                            + count
                            + ",\"type\":\"VEC3\",\"min\":["
                            + min[0]
                            + ","
                            + min[1]
                            + ","
                            + min[2]
                            + "],\"max\":["
                            + max[0]
                            + ","
                            + max[1]
                            + ","
                            + max[2]
                            + "]}");
            final int positionAccessor = accessors.size() - 1;
            int normalAccessor = -1;
            if (normals != null) {
                accessors.add(
                        "{\"bufferView\":"
                                + floats(normals)
                                + ",\"componentType\":"
                                + FLOAT
                                + ",\"count\":"
                                + count
                                + ",\"type\":\"VEC3\"}");
                normalAccessor = accessors.size() - 1;
            }
            final List<String> written = new ArrayList<>();
            for (Primitive primitive : primitives) {
                if (primitive.indices().length == 0) {
                    continue;
                }
                accessors.add(
                        "{\"bufferView\":"
                                + ints(primitive.indices())
                                + ",\"componentType\":"
                                + UNSIGNED_INT
                                + ",\"count\":"
                                + primitive.indices().length
                                + ",\"type\":\"SCALAR\"}");
                written.add(
                        "{\"attributes\":{\"POSITION\":"
                                + positionAccessor
                                + (normalAccessor >= 0 ? ",\"NORMAL\":" + normalAccessor : "")
                                + "},\"indices\":"
                                + (accessors.size() - 1)
                                + ",\"mode\":"
                                + primitive.mode()
                                + (primitive.material() >= 0
                                        ? ",\"material\":" + primitive.material()
                                        : "")
                                + "}");
            }
            meshes.add(
                    "{\"name\":"
                            + string(name)
                            + ",\"primitives\":["
                            + String.join(",", written)
                            + "]}");
            nodes.add("{\"name\":" + string(name) + ",\"mesh\":" + (meshes.size() - 1) + "}");
        }

        /**
         * Set the scene's point groups, written in its extras.
         *
         * @param groups Each group's points, x, y, z one after another.
         */
        public void pointGroups(@NonNull Map<String, float[]> groups) {
            final List<String> entries = new ArrayList<>();
            for (Map.Entry<String, float[]> group : groups.entrySet()) {
                final StringBuilder points = new StringBuilder();
                for (float value : group.getValue()) {
                    if (!points.isEmpty()) {
                        points.append(',');
                    }
                    points.append(value);
                }
                entries.add(string(group.getKey()) + ":[" + points + "]");
            }
            extras = "{" + string(POINT_GROUPS) + ":{" + String.join(",", entries) + "}}";
        }

        /**
         * Add floats to the binary chunk as a buffer view.
         *
         * @param values The floats.
         * @return The view's index.
         */
        private int floats(float[] values) {
            final ByteBuffer buffer =
                    ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (float value : values) {
                buffer.putFloat(value);
            }
            return view(buffer.array());
        }

        /**
         * Add whole numbers to the binary chunk as a buffer view.
         *
         * @param values The numbers.
         * @return The view's index.
         */
        private int ints(int[] values) {
            final ByteBuffer buffer =
                    ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int value : values) {
                buffer.putInt(value);
            }
            return view(buffer.array());
        }

        /**
         * Add bytes to the binary chunk as a buffer view, four-byte aligned.
         *
         * @param bytes The bytes.
         * @return The view's index.
         */
        private int view(byte[] bytes) {
            final int at = bin.size();
            bin.writeBytes(bytes);
            views.add(
                    "{\"buffer\":0,\"byteOffset\":" + at + ",\"byteLength\":" + bytes.length + "}");
            return views.size() - 1;
        }

        /**
         * The file's bytes.
         *
         * @return The glb.
         */
        public byte[] bytes() {
            final List<String> roots = new ArrayList<>();
            for (int i = 0; i < nodes.size(); ++i) {
                roots.add(String.valueOf(i));
            }
            final String json =
                    "{\"asset\":{\"version\":\"2.0\",\"generator\":\"Ikala model graphs\"},"
                            + "\"scene\":0,\"scenes\":[{\"nodes\":["
                            + String.join(",", roots)
                            + "]"
                            + (extras != null ? ",\"extras\":" + extras : "")
                            + "}],\"nodes\":["
                            + String.join(",", nodes)
                            + "],\"meshes\":["
                            + String.join(",", meshes)
                            + "]"
                            + (materials.isEmpty()
                                    ? ""
                                    : ",\"materials\":[" + String.join(",", materials) + "]")
                            + ",\"accessors\":["
                            + String.join(",", accessors)
                            + "],\"bufferViews\":["
                            + String.join(",", views)
                            + "],\"buffers\":[{\"byteLength\":"
                            + bin.size()
                            + "}]}";
            final byte[] text = padded(json.getBytes(StandardCharsets.UTF_8), (byte) ' ');
            final byte[] data = padded(bin.toByteArray(), (byte) 0);
            final ByteBuffer out =
                    ByteBuffer.allocate(HEADER + CHUNK_HEADER * 2 + text.length + data.length)
                            .order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(MAGIC).putInt(VERSION).putInt(out.capacity());
            out.putInt(text.length).putInt(JSON_CHUNK).put(text);
            out.putInt(data.length).putInt(BIN_CHUNK).put(data);
            return out.array();
        }

        /**
         * Pad bytes to a multiple of four.
         *
         * @param bytes The bytes.
         * @param pad What to pad with.
         * @return The padded bytes.
         */
        private static byte[] padded(byte[] bytes, byte pad) {
            final byte[] out = Arrays.copyOf(bytes, (bytes.length + 3) & ~3);
            Arrays.fill(out, bytes.length, out.length, pad);
            return out;
        }

        /**
         * A JSON string.
         *
         * @param text The text.
         * @return It quoted and escaped.
         */
        private static String string(String text) {
            final StringBuilder out = new StringBuilder("\"");
            for (char c : text.toCharArray()) {
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            return out.append('"').toString();
        }
    }
}
