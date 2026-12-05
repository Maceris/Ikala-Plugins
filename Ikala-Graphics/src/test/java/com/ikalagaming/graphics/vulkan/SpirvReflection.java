package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.util.shaderc.Shaderc.*;

import org.lwjgl.util.shaderc.ShadercIncludeResolve;
import org.lwjgl.util.shaderc.ShadercIncludeResultRelease;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The struct layouts a shader really has, read from its SPIR-V: every struct's members, by name,
 * with the offsets glslang gave them, and the sizes of their types. Shaders are compiled with
 * shaderc as the renderer compiles them, with the same includes and target, but without optimizing,
 * so the names stay in the module.
 *
 * <p>Only the few instructions that describe types, names and layout decorations are read.
 */
final class SpirvReflection {

    /** The folder bundled shaders are in, on the class path. */
    static final String SHADER_FOLDER = "shaders/";

    /** The first word of every SPIR-V module. */
    private static final int MAGIC = 0x07230203;

    /** Words in the module header. */
    private static final int HEADER_WORDS = 5;

    /** Bytes a buffer device address takes. */
    private static final int ADDRESS_BYTES = Long.BYTES;

    private static final int OP_NAME = 5;
    private static final int OP_MEMBER_NAME = 6;
    private static final int OP_TYPE_BOOL = 20;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_MATRIX = 24;
    private static final int OP_TYPE_ARRAY = 28;
    private static final int OP_TYPE_RUNTIME_ARRAY = 29;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_TYPE_FORWARD_POINTER = 39;
    private static final int OP_CONSTANT = 43;
    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;

    private static final int DECORATION_ARRAY_STRIDE = 6;
    private static final int DECORATION_MATRIX_STRIDE = 7;
    private static final int DECORATION_OFFSET = 35;

    /**
     * A struct member as laid out.
     *
     * @param name Its name.
     * @param offset Its offset from the start of the struct, in bytes.
     * @param type The ID of its type.
     * @param matrixStride Its matrix stride, or 0 if it isn't a matrix.
     */
    record Member(String name, int offset, int type, int matrixStride) {}

    /**
     * A struct type.
     *
     * @param id Its ID.
     * @param name Its name.
     * @param members Its members, in order.
     */
    record Struct(int id, String name, List<Member> members) {}

    /** Each type's instruction, by its ID: the opcode then the operands after the result. */
    private final Map<Integer, int[]> types = new HashMap<>();

    /** Integer constants, by ID. */
    private final Map<Integer, Integer> constants = new HashMap<>();

    /** Array strides, by array type ID. */
    private final Map<Integer, Integer> arrayStrides = new HashMap<>();

    /** Every struct, by ID, in the order they are declared. */
    private final Map<Integer, Struct> structs = new LinkedHashMap<>();

    /** Which shader this is, for messages. */
    private final String shader;

    private SpirvReflection(String shader) {
        this.shader = shader;
    }

    /**
     * Compile a bundled shader and read its layouts.
     *
     * @param path The shader's path under the shader folder, like {@code taa.frag}.
     * @return Its layouts.
     */
    static SpirvReflection of(String path) {
        SpirvReflection reflection = new SpirvReflection(path);
        reflection.read(compile(path));
        return reflection;
    }

    /**
     * Compile a bundled shader as the renderer does, but without optimizing.
     *
     * @param path The shader's path under the shader folder.
     * @return The module's words.
     */
    private static int[] compile(String path) {
        final String source;
        try (InputStream stream =
                SpirvReflection.class.getClassLoader().getResourceAsStream(SHADER_FOLDER + path)) {
            if (stream == null) {
                throw new IllegalArgumentException("No shader " + path);
            }
            source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        final long compiler = shaderc_compiler_initialize();
        final long options = shaderc_compile_options_initialize();
        final ShadercIncludeResolve resolver =
                ShadercIncludeResolve.create(ShaderVulkan::resolveInclude);
        final ShadercIncludeResultRelease releaser =
                ShadercIncludeResultRelease.create(ShaderVulkan::releaseInclude);
        long result = 0;
        try {
            shaderc_compile_options_set_optimization_level(
                    options, shaderc_optimization_level_zero);
            shaderc_compile_options_set_target_env(
                    options, shaderc_target_env_vulkan, ShaderVulkan.TARGET_VERSION);
            shaderc_compile_options_set_include_callbacks(options, resolver, releaser, 0);
            result =
                    shaderc_compile_into_spv(compiler, source, kindOf(path), path, "main", options);
            if (shaderc_result_get_compilation_status(result)
                    != shaderc_compilation_status_success) {
                throw new IllegalStateException(
                        path + " didn't compile: " + shaderc_result_get_error_message(result));
            }
            final IntBuffer words =
                    shaderc_result_get_bytes(result).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            final int[] out = new int[words.remaining()];
            words.get(out);
            return out;
        } finally {
            shaderc_result_release(result);
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
            resolver.free();
            releaser.free();
        }
    }

    /**
     * The shaderc kind of a shader, from its extension.
     *
     * @param path The shader's path.
     * @return The kind.
     */
    private static int kindOf(String path) {
        if (path.endsWith(".vert")) {
            return shaderc_vertex_shader;
        }
        if (path.endsWith(".frag")) {
            return shaderc_fragment_shader;
        }
        if (path.endsWith(".comp")) {
            return shaderc_compute_shader;
        }
        throw new IllegalArgumentException("Not a shader stage: " + path);
    }

    /**
     * A string operand: UTF-8, nul-terminated, packed four bytes to a word.
     *
     * @param words The module.
     * @param start The first word of the string.
     * @param end The end of the instruction.
     * @return The string.
     */
    private static String string(int[] words, int start, int end) {
        final ByteBuffer bytes =
                ByteBuffer.allocate((end - start) * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = start; i < end; ++i) {
            bytes.putInt(words[i]);
        }
        int length = 0;
        while (length < bytes.capacity() && bytes.get(length) != 0) {
            ++length;
        }
        return new String(bytes.array(), 0, length, StandardCharsets.UTF_8);
    }

    /**
     * Read the names, types and layout decorations.
     *
     * @param words The module.
     */
    private void read(int[] words) {
        if (words.length < HEADER_WORDS || words[0] != MAGIC) {
            throw new IllegalStateException(shader + " isn't SPIR-V");
        }
        final Map<Integer, String> names = new HashMap<>();
        final Map<Long, String> memberNames = new HashMap<>();
        final Map<Long, Integer> offsets = new HashMap<>();
        final Map<Long, Integer> matrixStrides = new HashMap<>();
        int at = HEADER_WORDS;
        while (at < words.length) {
            final int count = words[at] >>> 16;
            final int opcode = words[at] & 0xFFFF;
            final int end = at + count;
            if (count == 0 || end > words.length) {
                throw new IllegalStateException(shader + " has a broken instruction at " + at);
            }
            switch (opcode) {
                case OP_NAME -> names.put(words[at + 1], string(words, at + 2, end));
                case OP_MEMBER_NAME ->
                        memberNames.put(
                                key(words[at + 1], words[at + 2]), string(words, at + 3, end));
                case OP_DECORATE -> {
                    if (words[at + 2] == DECORATION_ARRAY_STRIDE) {
                        arrayStrides.put(words[at + 1], words[at + 3]);
                    }
                }
                case OP_MEMBER_DECORATE -> {
                    final long member = key(words[at + 1], words[at + 2]);
                    if (words[at + 3] == DECORATION_OFFSET) {
                        offsets.put(member, words[at + 4]);
                    } else if (words[at + 3] == DECORATION_MATRIX_STRIDE) {
                        matrixStrides.put(member, words[at + 4]);
                    }
                }
                case OP_CONSTANT -> {
                    if (end - at == 4) {
                        constants.put(words[at + 2], words[at + 3]);
                    }
                }
                case OP_TYPE_BOOL,
                        OP_TYPE_INT,
                        OP_TYPE_FLOAT,
                        OP_TYPE_VECTOR,
                        OP_TYPE_MATRIX,
                        OP_TYPE_ARRAY,
                        OP_TYPE_RUNTIME_ARRAY,
                        OP_TYPE_STRUCT,
                        OP_TYPE_POINTER -> {
                    final int[] type = new int[end - at - 1];
                    type[0] = opcode;
                    System.arraycopy(words, at + 2, type, 1, end - at - 2);
                    types.put(words[at + 1], type);
                }
                case OP_TYPE_FORWARD_POINTER -> {
                    // Only declares the pointer; its OpTypePointer comes later
                }
                default -> {
                    // Not about layout
                }
            }
            at = end;
        }
        for (Map.Entry<Integer, int[]> entry : types.entrySet()) {
            final int[] type = entry.getValue();
            if (type[0] != OP_TYPE_STRUCT) {
                continue;
            }
            final int id = entry.getKey();
            final List<Member> members = new ArrayList<>();
            for (int m = 0; m < type.length - 1; ++m) {
                final long member = key(id, m);
                members.add(
                        new Member(
                                memberNames.getOrDefault(member, "_" + m),
                                offsets.getOrDefault(member, -1),
                                type[m + 1],
                                matrixStrides.getOrDefault(member, 0)));
            }
            structs.put(id, new Struct(id, names.getOrDefault(id, "_" + id), members));
        }
    }

    /**
     * A key for a struct member.
     *
     * @param struct The struct's ID.
     * @param member The member's index.
     * @return The key.
     */
    private static long key(int struct, int member) {
        return ((long) struct << Integer.SIZE) | member;
    }

    /**
     * Every struct of a name. Blocks used in more than one way can be declared more than once.
     *
     * @param name The struct's name.
     * @return The structs, in the order they were declared.
     */
    List<Struct> structs(String name) {
        return structs.values().stream().filter(s -> s.name().equals(name)).toList();
    }

    /**
     * The one laid out struct of a name, the first one if it is declared more than once with the
     * same layout.
     *
     * @param name The struct's name.
     * @return The struct.
     */
    Struct struct(String name) {
        final List<Struct> found =
                structs(name).stream()
                        .filter(s -> s.members().stream().allMatch(m -> m.offset() >= 0))
                        .toList();
        if (found.isEmpty()) {
            throw new IllegalArgumentException(
                    shader
                            + " has no laid out struct "
                            + name
                            + "; it has "
                            + structs.values().stream().map(Struct::name).distinct().toList());
        }
        return found.getFirst();
    }

    /**
     * Every struct with a layout, by name.
     *
     * @return The struct names.
     */
    List<String> structNames() {
        return structs.values().stream()
                .filter(s -> s.members().stream().allMatch(m -> m.offset() >= 0))
                .map(Struct::name)
                .distinct()
                .toList();
    }

    /**
     * Where the end of a struct's last member is: its size without the padding a containing array
     * or block would add.
     *
     * @param struct The struct.
     * @return The end, in bytes.
     */
    int end(Struct struct) {
        int end = 0;
        for (Member member : struct.members()) {
            end = Math.max(end, member.offset() + size(member.type(), member.matrixStride()));
        }
        return end;
    }

    /**
     * The array stride of a member that is an array.
     *
     * @param member The member.
     * @return Its stride in bytes.
     */
    int stride(Member member) {
        final Integer stride = arrayStrides.get(member.type());
        if (stride == null) {
            throw new IllegalArgumentException(member.name() + " in " + shader + " isn't an array");
        }
        return stride;
    }

    /**
     * How many bytes a value of a type takes, as laid out.
     *
     * @param type The type's ID.
     * @param matrixStride The matrix stride, for a matrix.
     * @return The size.
     */
    int size(int type, int matrixStride) {
        final int[] t = types.get(type);
        if (t == null) {
            throw new IllegalArgumentException("Unknown type " + type + " in " + shader);
        }
        return switch (t[0]) {
            case OP_TYPE_BOOL -> Integer.BYTES;
            case OP_TYPE_INT, OP_TYPE_FLOAT -> t[1] / Byte.SIZE;
            case OP_TYPE_VECTOR -> t[2] * size(t[1], 0);
            case OP_TYPE_MATRIX -> t[2] * matrixStride;
            case OP_TYPE_ARRAY -> constants.get(t[2]) * arrayStrides.get(type);
            case OP_TYPE_RUNTIME_ARRAY -> 0;
            case OP_TYPE_STRUCT -> end(structs.get(type));
            case OP_TYPE_POINTER -> ADDRESS_BYTES;
            default -> throw new IllegalStateException("Not a type: " + t[0]);
        };
    }

    /**
     * Where one component of a vector member is, from the start of its struct.
     *
     * @param member The member, which must be a vector.
     * @param component The component's index.
     * @return Its offset.
     */
    int componentOffset(Member member, int component) {
        final int[] t = types.get(member.type());
        if (t == null || t[0] != OP_TYPE_VECTOR || component >= t[2]) {
            throw new IllegalArgumentException(
                    member.name() + " in " + shader + " has no component " + component);
        }
        return member.offset() + component * size(t[1], 0);
    }

    /**
     * Which shader this is.
     *
     * @return Its path under the shader folder.
     */
    String shader() {
        return shader;
    }
}
