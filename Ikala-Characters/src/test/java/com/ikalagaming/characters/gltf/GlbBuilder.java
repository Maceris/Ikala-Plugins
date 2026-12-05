package com.ikalagaming.characters.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Builds a binary glTF file in a test: the JSON and one binary chunk, with helpers that add
 * accessors and buffer views to it. Tests write their own small characters with it rather than
 * reading exported art.
 *
 * @author Ches Burks
 */
public final class GlbBuilder {
    /** The nodes array, one of the top level arrays every file starts with. */
    public static final String NODES = "nodes";

    /** The meshes array. */
    public static final String MESHES = "meshes";

    /** The skins array. */
    public static final String SKINS = "skins";

    /** The accessors array. */
    public static final String ACCESSORS = "accessors";

    /** The buffer views array. */
    public static final String BUFFER_VIEWS = "bufferViews";

    /** The animations array. */
    public static final String ANIMATIONS = "animations";

    /** The magic number a binary glTF file starts with, "glTF". */
    public static final int MAGIC = 0x46546C67;

    /** The JSON chunk's type, "JSON". */
    public static final int JSON_CHUNK = 0x4E4F534A;

    /** The binary chunk's type, "BIN". */
    public static final int BINARY_CHUNK = 0x004E4942;

    /** The JSON. */
    public final JsonObject json = new JsonObject();

    /** The binary chunk. */
    private final ByteArrayOutputStream binary = new ByteArrayOutputStream();

    /** An empty file, with the arrays the importer reads. */
    public GlbBuilder() {
        JsonObject asset = new JsonObject();
        asset.addProperty("version", "2.0");
        json.add("asset", asset);
        for (String name :
                new String[] {NODES, MESHES, SKINS, ACCESSORS, BUFFER_VIEWS, ANIMATIONS}) {
            json.add(name, new JsonArray());
        }
    }

    /**
     * One of the file's top level arrays, made if it isn't there yet.
     *
     * @param name The array's name, like "nodes".
     * @return The array.
     */
    public JsonArray array(String name) {
        if (!json.has(name)) {
            json.add(name, new JsonArray());
        }
        return json.getAsJsonArray(name);
    }

    /**
     * Add an element to a top level array.
     *
     * @param name The array's name.
     * @param element The element.
     * @return Its index.
     */
    public int add(String name, JsonObject element) {
        JsonArray list = array(name);
        list.add(element);
        return list.size() - 1;
    }

    /**
     * Add a float accessor.
     *
     * @param type Its type, like "VEC3".
     * @param values The values.
     * @return Its index.
     */
    public int floats(String type, float... values) {
        ByteBuffer bytes = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            bytes.putFloat(value);
        }
        return accessor(
                type, GltfFile.FLOAT, bytes.array(), values.length / GltfFile.components(type));
    }

    /**
     * Add an unsigned short accessor.
     *
     * @param type Its type.
     * @param values The values.
     * @return Its index.
     */
    public int shorts(String type, int... values) {
        ByteBuffer bytes = ByteBuffer.allocate(values.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) {
            bytes.putShort((short) value);
        }
        return accessor(
                type,
                GltfFile.UNSIGNED_SHORT,
                bytes.array(),
                values.length / GltfFile.components(type));
    }

    /**
     * Add a buffer view holding some bytes, like an image's.
     *
     * @param bytes The bytes.
     * @return The view's index.
     */
    public int view(byte[] bytes) {
        JsonObject view = new JsonObject();
        view.addProperty("buffer", 0);
        view.addProperty("byteOffset", binary.size());
        view.addProperty("byteLength", bytes.length);
        binary.writeBytes(bytes);
        while (binary.size() % 4 != 0) {
            binary.write(0);
        }
        return add(BUFFER_VIEWS, view);
    }

    /**
     * Add an accessor over a new buffer view.
     *
     * @param type Its type.
     * @param componentType Its component type.
     * @param bytes Its data.
     * @param count How many elements it has.
     * @return Its index.
     */
    private int accessor(String type, int componentType, byte[] bytes, int count) {
        int view = view(bytes);
        JsonObject accessor = new JsonObject();
        accessor.addProperty("bufferView", view);
        accessor.addProperty("componentType", componentType);
        accessor.addProperty("count", count);
        accessor.addProperty("type", type);
        return add(ACCESSORS, accessor);
    }

    /**
     * Write the file.
     *
     * @param path Where.
     * @throws IOException If it can't be written.
     */
    public void write(Path path) throws IOException {
        JsonArray buffers = new JsonArray();
        JsonObject buffer = new JsonObject();
        buffer.addProperty("byteLength", binary.size());
        buffers.add(buffer);
        json.add("buffers", buffers);
        byte[] text = json.toString().getBytes(StandardCharsets.UTF_8);
        int textLength = (text.length + 3) & ~3;
        byte[] bin = binary.toByteArray();
        ByteBuffer out =
                ByteBuffer.allocate(12 + 8 + textLength + 8 + bin.length)
                        .order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(MAGIC).putInt(2).putInt(out.capacity());
        out.putInt(textLength).putInt(JSON_CHUNK).put(text);
        for (int i = text.length; i < textLength; ++i) {
            out.put((byte) ' ');
        }
        out.putInt(bin.length).putInt(BINARY_CHUNK).put(bin);
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.write(path, out.array());
    }
}
