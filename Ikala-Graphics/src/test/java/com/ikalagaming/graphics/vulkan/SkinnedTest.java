package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.SkinnedDecal;
import com.ikalagaming.graphics.SkinnedInstanceHandle;
import com.ikalagaming.graphics.SkinnedMeshHandle;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.vulkan.stages.InstanceDrawUpdate;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Tests for the skinned mesh path's CPU side: {@link SkinnedVertex}, {@link SkinnedRegistry} and
 * {@link SkinnedPacker}.
 *
 * @author Ches Burks
 */
class SkinnedTest {
    /** The owner used for most instances. */
    private static final String OWNER = "test#1";

    /**
     * A skinned mesh handle that isn't in any arena, for the registry and packer.
     *
     * @param slot Its slot.
     * @param joints How many bones it needs.
     * @param indexCount Its index count.
     * @return The handle.
     */
    private static SkinnedMeshHandle mesh(int slot, int joints, int indexCount) {
        return new SkinnedMeshHandle(
                new MeshHandle(slot, 0, 3, indexCount, new Vector3f(), new Vector3f()), joints);
    }

    /**
     * An identity palette.
     *
     * @param bones How many bones.
     * @return The palette.
     */
    private static float[] identity(int bones) {
        float[] palette = new float[bones * SkinnedRegistry.MATRIX_FLOATS];
        for (int b = 0; b < bones; ++b) {
            new Matrix4f().get(palette, b * SkinnedRegistry.MATRIX_FLOATS);
        }
        return palette;
    }

    /** Vertices pack into the format, with weights adding up to 255 and the bones needed found. */
    @Test
    void testPackVertex() {
        float[] vertices = new float[2 * SkinnedVertex.SCENE_FLOATS];
        vertices[0] = 1.5f;
        vertices[SkinnedVertex.SCENE_FLOATS + 1] = -2;
        int[] joints = {3, 7, 0, 0, 9, 0, 0, 0};
        // A bone with no weight doesn't count toward the bones needed, but a vertex with no
        // weights at all follows its first bone, here bone 9
        float[] weights = {1, 1, 1, 0, 0, 0, 0, 0};
        ByteBuffer out = ByteBuffer.allocate(2 * SkinnedVertex.SIZE);
        int needed = SkinnedVertex.pack(vertices, joints, weights, new int[] {4, 255}, out);
        Assertions.assertEquals(10, needed);
        Assertions.assertEquals(2 * SkinnedVertex.SIZE, out.position());

        ByteBuffer read = out.flip().order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(1.5f, read.getFloat(0));
        Assertions.assertEquals(7, read.getShort(SkinnedVertex.JOINTS_OFFSET + 2));
        int sum = 0;
        for (int b = 0; b < 4; ++b) {
            sum += read.get(SkinnedVertex.WEIGHTS_OFFSET + b) & 0xFF;
        }
        Assertions.assertEquals(255, sum);
        Assertions.assertEquals(4, read.getInt(SkinnedVertex.REGION_OFFSET));
        // All-zero weights follow the first bone
        Assertions.assertEquals(
                255, read.get(SkinnedVertex.SIZE + SkinnedVertex.WEIGHTS_OFFSET) & 0xFF);
        Assertions.assertEquals(255, read.getInt(SkinnedVertex.SIZE + SkinnedVertex.REGION_OFFSET));
    }

    /**
     * Malformed vertex data: one vertex, each with one thing wrong.
     *
     * @return Named bones, weights and regions.
     */
    static Stream<Arguments> malformedVertices() {
        return Stream.of(
                Arguments.of(Named.of("Three bones", new int[3]), new float[4], null),
                Arguments.of(
                        Named.of("A bone past the limit", new int[] {70_000, 0, 0, 0}),
                        new float[4],
                        null),
                Arguments.of(
                        Named.of("A negative weight", new int[4]), new float[] {-1, 0, 0, 0}, null),
                Arguments.of(
                        Named.of("A region past the limit", new int[4]),
                        new float[4],
                        new int[] {64}));
    }

    /**
     * Malformed vertex data is refused.
     *
     * @param bones Each vertex's bones.
     * @param weights Each vertex's weights.
     * @param regions Each vertex's region, or null.
     */
    @ParameterizedTest
    @MethodSource("malformedVertices")
    void testPackRejects(int[] bones, float[] weights, int[] regions) {
        float[] vertices = new float[SkinnedVertex.SCENE_FLOATS];
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> SkinnedVertex.pack(vertices, bones, weights, regions, room()));
    }

    /**
     * Room for one packed vertex.
     *
     * @return A new buffer.
     */
    private static ByteBuffer room() {
        return ByteBuffer.allocate(SkinnedVertex.SIZE);
    }

    /** Handles go stale when removed, owners are enforced, and limits are checked. */
    @Test
    void testRegistry() {
        SkinnedRegistry registry = new SkinnedRegistry();
        SkinnedInstanceHandle first =
                registry.place(OWNER, 4, new Vector3d(), new Quaternionf(), 1);
        Assertions.assertTrue(registry.isValid(first));
        Assertions.assertFalse(registry.setParts("other#2", first, List.of()));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () ->
                        registry.setParts(
                                OWNER, first, List.of(new SkinnedPart(mesh(0, 5, 3), null))));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () ->
                        registry.setPose(
                                OWNER, first, new float[16], 0, new Vector3f(), new Vector3f()));
        Assertions.assertTrue(registry.remove(OWNER, first));
        Assertions.assertFalse(registry.isValid(first));

        // The slot is reused with a new generation, so the old handle stays stale
        SkinnedInstanceHandle second =
                registry.place(OWNER, 4, new Vector3d(), new Quaternionf(), 1);
        Assertions.assertEquals(first.slot(), second.slot());
        Assertions.assertFalse(registry.isValid(first));
        Assertions.assertFalse(registry.setHiddenRegions(OWNER, first, 1));

        registry.place("other#2", 1, new Vector3d(), new Quaternionf(), 1);
        Assertions.assertEquals(1, registry.removeAllOwnedBy(OWNER));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> registry.place(OWNER, 0, new Vector3d(), new Quaternionf(), 1));
    }

    /** A packer's output as plain buffers. */
    private static final class Heap implements SkinnedPacker.Buffers {
        ByteBuffer data;
        ByteBuffer draws;
        ByteBuffer commands;

        @Override
        public ByteBuffer data(long bytes) {
            return data = ByteBuffer.allocateDirect((int) bytes);
        }

        @Override
        public ByteBuffer draws(long bytes) {
            return draws = ByteBuffer.allocateDirect((int) bytes);
        }

        @Override
        public ByteBuffer commands(long bytes) {
            return commands = ByteBuffer.allocateDirect((int) bytes);
        }
    }

    /**
     * Frustum planes looking down -z from the origin.
     *
     * @return The planes.
     */
    private static float[] planes() {
        float[] planes = new float[FrustumPlanes.FLOATS];
        FrustumPlanes.extract(
                new Matrix4f().perspective((float) Math.toRadians(60), 1, 0.1f, 100), planes);
        return planes;
    }

    /**
     * Place a posed instance with parts.
     *
     * @param registry The registry.
     * @param z Its world z.
     * @param bones Its bone count.
     * @param parts Its parts.
     * @return The handle.
     */
    private static SkinnedInstanceHandle posed(
            SkinnedRegistry registry, double z, int bones, List<SkinnedPart> parts) {
        SkinnedInstanceHandle handle =
                registry.place(OWNER, bones, new Vector3d(0, 0, z), new Quaternionf(), 1);
        registry.setParts(OWNER, handle, parts);
        registry.setPose(
                OWNER, handle, identity(bones), 0, new Vector3f(-1, 0, -1), new Vector3f(1, 2, 1));
        return handle;
    }

    /** Instances are laid out as skinning.glsl reads them, with commands for what is seen. */
    @Test
    void testPackLayout() {
        SkinnedRegistry registry = new SkinnedRegistry();
        Material red = new Material();
        SkinnedPart body = new SkinnedPart(mesh(1, 2, 30), red);
        SkinnedPart head = new SkinnedPart(mesh(2, 2, 12), null);
        SkinnedInstanceHandle front = posed(registry, -10, 3, List.of(body, head));
        registry.setHiddenRegions(OWNER, front, 0x8000_0001_0000_0002L);
        // Behind the camera: not in the scene, but still casting shadows
        SkinnedInstanceHandle behind = posed(registry, 10, 2, List.of(body));
        // Behind and casting no shadows: left out entirely
        SkinnedInstanceHandle hidden = posed(registry, 20, 2, List.of(head));
        registry.setCastsShadows(OWNER, hidden, false);
        // Not uploaded yet: its part is skipped
        SkinnedPart pending = new SkinnedPart(mesh(3, 1, 6), null);
        posed(registry, -5, 1, List.of(pending));

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1,
                        new MeshRegistry.Location(100, 200),
                        2,
                        new MeshRegistry.Location(300, 400));
        Heap heap = new Heap();
        SkinnedPacker.Counts counts =
                new SkinnedPacker()
                        .pack(
                                registry,
                                part -> locations.get(part.mesh().mesh().slot()),
                                material -> material == red ? 7 : 0,
                                texture -> 0,
                                new Vector3d(0, 0, 0),
                                planes(),
                                heap);

        Assertions.assertEquals(3, counts.instances());
        Assertions.assertEquals(2, counts.sceneCommands());
        Assertions.assertEquals(3, counts.shadowCommands());
        // Four parts were packed: the front's two, the behind's one and the pending one's
        Assertions.assertEquals(4, counts.shadowFirst());

        ByteBuffer data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        Matrix4f model = new Matrix4f().set(data.position(0));
        Assertions.assertEquals(-10, model.m32(), 1e-6);
        // Three instances of 256 bytes, then palettes from byte 768: matrix 12
        Assertions.assertEquals(256, SkinnedPacker.INSTANCE_SIZE);
        Assertions.assertEquals(12, data.getInt(SkinnedPacker.MATRIX_SIZE));
        Assertions.assertEquals(2, data.getInt(SkinnedPacker.MATRIX_SIZE + 4));
        Assertions.assertEquals(0x8000_0001, data.getInt(SkinnedPacker.MATRIX_SIZE + 8));
        Assertions.assertEquals(
                12 + 3, data.getInt(SkinnedPacker.INSTANCE_SIZE + SkinnedPacker.MATRIX_SIZE));
        Assertions.assertEquals(
                1, new Matrix4f().set(data.position(12 * SkinnedPacker.MATRIX_SIZE)).m00());
        // Last frame's palettes after all six of this frame's, in the same order
        Assertions.assertEquals(12 + 6, data.getInt(SkinnedPacker.PREVIOUS_PALETTE_OFFSET));
        Assertions.assertEquals(
                12 + 6 + 3,
                data.getInt(SkinnedPacker.INSTANCE_SIZE + SkinnedPacker.PREVIOUS_PALETTE_OFFSET));
        Assertions.assertEquals(
                (12 + 2 * 6) * SkinnedPacker.MATRIX_SIZE, data.capacity(), "Both palettes fit");

        ByteBuffer draws = heap.draws.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(7, draws.getInt(4));
        Assertions.assertEquals(1, draws.getInt(2 * SkinnedPacker.DRAW_SIZE));

        ByteBuffer commands = heap.commands.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(30, commands.getInt(0));
        Assertions.assertEquals(200, commands.getInt(8));
        Assertions.assertEquals(100, commands.getInt(12));
        Assertions.assertEquals(1, commands.getInt(InstanceDrawUpdate.DRAW_COMMAND_SIZE + 16));
        // The behind instance's shadow command points at its draw record, the third
        int shadowThird = (counts.shadowFirst() + 2) * InstanceDrawUpdate.DRAW_COMMAND_SIZE;
        Assertions.assertEquals(2, commands.getInt(shadowThird + 16));
    }

    /**
     * Each instance carries where it was and how it was posed when last packed, relative to this
     * frame's camera, for motion vectors; one that wasn't packed last time doesn't move.
     */
    @Test
    void testPackPrevious() {
        SkinnedRegistry registry = new SkinnedRegistry();
        SkinnedPart body = new SkinnedPart(mesh(1, 2, 30), null);
        SkinnedInstanceHandle walker = posed(registry, -10, 2, List.of(body));
        Map<Integer, MeshRegistry.Location> locations =
                Map.of(1, new MeshRegistry.Location(100, 200));
        SkinnedPacker packer = new SkinnedPacker();
        Heap heap = new Heap();
        Runnable pack =
                () ->
                        packer.pack(
                                registry,
                                part -> locations.get(part.mesh().mesh().slot()),
                                material -> 0,
                                texture -> 0,
                                new Vector3d(0, 0, 1),
                                planes(),
                                heap);

        // First packed: last frame's are this frame's
        pack.run();
        ByteBuffer data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        Matrix4f previous = new Matrix4f().set(SkinnedPacker.PREVIOUS_MODEL_OFFSET, data);
        Assertions.assertEquals(-11, previous.m32(), 1e-6, "Relative to the camera at z 1");
        final int previousFirst = data.getInt(SkinnedPacker.PREVIOUS_PALETTE_OFFSET);
        Assertions.assertEquals(
                1, new Matrix4f().set(previousFirst * SkinnedPacker.MATRIX_SIZE, data).m00());

        // Moved and posed again: last frame's are what was packed then
        registry.transform(OWNER, walker, new Vector3d(0.5, 0, -10), null, Float.NaN);
        float[] bent = identity(2);
        bent[0] = 2;
        registry.setPose(OWNER, walker, bent, 0, new Vector3f(-1, 0, -1), new Vector3f(1, 2, 1));
        pack.run();
        data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(0.5f, new Matrix4f().set(0, data).m30(), 1e-6);
        previous.set(SkinnedPacker.PREVIOUS_MODEL_OFFSET, data);
        Assertions.assertEquals(0, previous.m30(), 1e-6, "Where it was");
        Assertions.assertEquals(-11, previous.m32(), 1e-6);
        final int first = data.getInt(SkinnedPacker.MATRIX_SIZE);
        Assertions.assertEquals(
                2, new Matrix4f().set(first * SkinnedPacker.MATRIX_SIZE, data).m00(), "Now");
        Assertions.assertEquals(
                1,
                new Matrix4f()
                        .set(
                                data.getInt(SkinnedPacker.PREVIOUS_PALETTE_OFFSET)
                                        * SkinnedPacker.MATRIX_SIZE,
                                data)
                        .m00(),
                "As last packed");

        // Left out of a pack: it comes back still, not with the motion of the frames it missed
        registry.setCastsShadows(OWNER, walker, false);
        registry.transform(OWNER, walker, new Vector3d(0, 0, 50), null, Float.NaN);
        pack.run();
        registry.transform(OWNER, walker, new Vector3d(3, 0, -10), null, Float.NaN);
        pack.run();
        data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        previous.set(SkinnedPacker.PREVIOUS_MODEL_OFFSET, data);
        Assertions.assertEquals(3, previous.m30(), 1e-6);
        Assertions.assertEquals(
                2,
                new Matrix4f()
                        .set(
                                data.getInt(SkinnedPacker.PREVIOUS_PALETTE_OFFSET)
                                        * SkinnedPacker.MATRIX_SIZE,
                                data)
                        .m00());
    }

    /**
     * Each shadow map gets its own run of shadow commands, for only the casters inside its volume,
     * after every caster's.
     */
    @Test
    void testPackShadowMaps() {
        SkinnedRegistry registry = new SkinnedRegistry();
        SkinnedPart body = new SkinnedPart(mesh(1, 2, 30), null);
        SkinnedPart head = new SkinnedPart(mesh(2, 2, 12), null);
        posed(registry, -10, 2, List.of(body, head));
        posed(registry, 10, 2, List.of(body));

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1,
                        new MeshRegistry.Location(100, 200),
                        2,
                        new MeshRegistry.Location(300, 400));
        Heap heap = new Heap();
        SkinnedPacker packer = new SkinnedPacker();
        SkinnedPacker.Counts counts =
                packer.pack(
                        registry,
                        part -> locations.get(part.mesh().mesh().slot()),
                        material -> 0,
                        texture -> 0,
                        new Vector3d(0, 0, 0),
                        planes(),
                        heap);
        Assertions.assertEquals(3, counts.shadowCommands());

        // Boxes along -z, round the first instance, and along +z, round the second
        float[] front = new float[FrustumPlanes.FLOATS];
        FrustumPlanes.extract(new Matrix4f().ortho(-5, 5, -5, 5, 0, 20), front);
        float[] back = new float[FrustumPlanes.FLOATS];
        FrustumPlanes.extract(new Matrix4f().ortho(-5, 5, -5, 5, -20, 0), back);
        int[] runs = new int[2 * SkinnedPacker.SHADOW_MAPS];
        packer.packShadowMaps(new float[][] {front, back}, heap.commands, runs);

        int size = InstanceDrawUpdate.DRAW_COMMAND_SIZE;
        ByteBuffer commands = heap.commands.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(2 * counts.shadowFirst(), runs[0]);
        Assertions.assertEquals(2, runs[1], "the front instance's two parts");
        Assertions.assertEquals(30, commands.getInt(runs[0] * size));
        Assertions.assertEquals(0, commands.getInt(runs[0] * size + 16));
        Assertions.assertEquals(12, commands.getInt((runs[0] + 1) * size));
        Assertions.assertEquals(3 * counts.shadowFirst(), runs[2]);
        Assertions.assertEquals(1, runs[3], "the back instance's one part");
        Assertions.assertEquals(2, commands.getInt(runs[2] * size + 16), "its draw record");
    }

    /** A shadow-only part casts shadows but isn't drawn for the camera, even in plain view. */
    @Test
    void testPackShadowOnly() {
        SkinnedRegistry registry = new SkinnedRegistry();
        SkinnedPart body = new SkinnedPart(mesh(1, 2, 30), null);
        SkinnedPart head = new SkinnedPart(mesh(2, 2, 12), null).withShadowOnly(true);
        Assertions.assertTrue(head.shadowOnly());
        Assertions.assertSame(head, head.withShadowOnly(true));
        posed(registry, -10, 2, List.of(body, head));

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1,
                        new MeshRegistry.Location(100, 200),
                        2,
                        new MeshRegistry.Location(300, 400));
        Heap heap = new Heap();
        SkinnedPacker.Counts counts =
                new SkinnedPacker()
                        .pack(
                                registry,
                                part -> locations.get(part.mesh().mesh().slot()),
                                material -> 0,
                                texture -> 0,
                                new Vector3d(0, 0, 0),
                                planes(),
                                heap);

        Assertions.assertEquals(1, counts.sceneCommands(), "only the body is seen");
        Assertions.assertEquals(2, counts.shadowCommands(), "both cast shadows");
        ByteBuffer commands = heap.commands.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(30, commands.getInt(0));
        int secondShadow = (counts.shadowFirst() + 1) * InstanceDrawUpdate.DRAW_COMMAND_SIZE;
        Assertions.assertEquals(12, commands.getInt(secondShadow));
        Assertions.assertEquals(1, commands.getInt(secondShadow + 16), "the head's draw record");
    }

    /** Tint colors go in the instance and each part's slots and mask in its draw record. */
    @Test
    void testPackTints() {
        SkinnedRegistry registry = new SkinnedRegistry();
        TextureHandle mask =
                new TextureHandle(3, 1, 4, 4, com.ikalagaming.graphics.Format.R8G8B8A8_UNORM);
        int slots = SkinnedPart.slots(2, -1, 0, -1);
        int[] fallbacks = {0xFF11_2233, SkinnedPart.WHITE, 0xFF44_5566, SkinnedPart.WHITE};
        SkinnedPart jacket = new SkinnedPart(mesh(1, 2, 30), null, mask, slots, fallbacks);
        // The part keeps its own copy
        fallbacks[0] = 0;
        SkinnedPart plain = new SkinnedPart(mesh(2, 2, 12), null);
        SkinnedInstanceHandle handle = posed(registry, -10, 2, List.of(jacket, plain));
        int[] tints = {0xFF00_00FF, 0xFF00_FF00, 0xFFFF_0000};
        Assertions.assertTrue(registry.setTints(OWNER, handle, tints));

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1,
                        new MeshRegistry.Location(100, 200),
                        2,
                        new MeshRegistry.Location(300, 400));
        Heap heap = new Heap();
        new SkinnedPacker()
                .pack(
                        registry,
                        part -> locations.get(part.mesh().mesh().slot()),
                        material -> 0,
                        texture -> texture == mask ? 42 : 0,
                        new Vector3d(),
                        planes(),
                        heap);

        ByteBuffer data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        int tintBase = SkinnedPacker.MATRIX_SIZE + 4 * Integer.BYTES;
        Assertions.assertEquals(0xFF00_00FF, data.getInt(tintBase));
        Assertions.assertEquals(0xFFFF_0000, data.getInt(tintBase + 2 * Integer.BYTES));
        // Slots not set stay unset, so parts show their fallbacks
        Assertions.assertEquals(
                SkinnedRegistry.UNSET,
                data.getInt(tintBase + (Skins.TINT_SLOTS - 1) * Integer.BYTES));

        ByteBuffer draws = heap.draws.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(0xFF00_FF02, draws.getInt(2 * Integer.BYTES));
        Assertions.assertEquals(42, draws.getInt(3 * Integer.BYTES));
        // The fallbacks follow, one per mask channel
        Assertions.assertEquals(0xFF11_2233, draws.getInt(4 * Integer.BYTES));
        Assertions.assertEquals(0xFF44_5566, draws.getInt(6 * Integer.BYTES));
        Assertions.assertEquals(SkinnedPart.WHITE, draws.getInt(SkinnedPacker.DRAW_SIZE + 16));
        Assertions.assertEquals(SkinnedPart.NO_TINT, draws.getInt(SkinnedPacker.DRAW_SIZE + 8));
        Assertions.assertEquals(0, draws.getInt(SkinnedPacker.DRAW_SIZE + 12));

        Assertions.assertThrows(
                IllegalArgumentException.class, () -> SkinnedPart.slots(8, 0, 0, 0));
        Assertions.assertEquals(
                0xFF33_2211, SkinnedPart.pack(0x11 / 255f, 0x22 / 255f, 0x33 / 255f));
    }

    /**
     * Fur scales go after the palettes, a byte a joint, and only for parts whose material has fur;
     * the draw record says where they start and how many joints have one.
     */
    @Test
    void testPackFurScales() {
        SkinnedRegistry registry = new SkinnedRegistry();
        Material fur = new Material();
        fur.setFurLength(0.02f);
        float[] scales = {1, 0.5f, 0, 1, 0.2f};
        SkinnedPart arm = new SkinnedPart(mesh(1, 5, 30), fur).withFurScales(scales);
        // The part keeps its own copy
        scales[0] = 0;
        // Scales on a part without fur are left out
        SkinnedPart shirt = new SkinnedPart(mesh(2, 5, 12), null).withFurScales(scales);
        SkinnedPart paw = new SkinnedPart(mesh(3, 5, 12), fur);
        posed(registry, -10, 5, List.of(arm, shirt, paw));

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1, new MeshRegistry.Location(100, 200),
                        2, new MeshRegistry.Location(300, 400),
                        3, new MeshRegistry.Location(500, 600));
        Heap heap = new Heap();
        SkinnedPacker.Counts counts =
                new SkinnedPacker()
                        .pack(
                                registry,
                                part -> locations.get(part.mesh().mesh().slot()),
                                material -> 0,
                                texture -> 0,
                                new Vector3d(),
                                planes(),
                                heap);
        Assertions.assertEquals(2, counts.furCommands(), "the arm and the paw grow fur");

        ByteBuffer draws = heap.draws.order(ByteOrder.LITTLE_ENDIAN);
        int start = draws.getInt(SkinnedPacker.FUR_SCALES_OFFSET);
        Assertions.assertNotEquals(0, start);
        Assertions.assertEquals(5, draws.getInt(SkinnedPacker.FUR_SCALES_OFFSET + 4));
        Assertions.assertEquals(
                0, draws.getInt(SkinnedPacker.DRAW_SIZE + SkinnedPacker.FUR_SCALES_OFFSET));
        Assertions.assertEquals(
                0, draws.getInt(2 * SkinnedPacker.DRAW_SIZE + SkinnedPacker.FUR_SCALES_OFFSET));

        long paletteStart = SharedBuffer.align(SkinnedPacker.INSTANCE_SIZE, SkinnedPacker.MATRIX_SIZE);
        Assertions.assertEquals(
                paletteStart + 2L * 5 * SkinnedPacker.MATRIX_SIZE, (long) start * Integer.BYTES);
        ByteBuffer data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(0xFF_00_80_FF, data.getInt(start * Integer.BYTES));
        // The last word's joints past the end keep all their fur
        Assertions.assertEquals(0xFF_FF_FF_33, data.getInt((start + 1) * Integer.BYTES));

        Assertions.assertThrows(IllegalArgumentException.class, () -> arm.withFurScales(new float[] {2}));
        Assertions.assertEquals(1, paw.furScale(3));
        Assertions.assertEquals(0.5f, arm.furScale(1));
    }

    /** A decal goes after the tints; parts that take it carry the decal bit on their instance. */
    @Test
    void testPackDecal() {
        SkinnedRegistry registry = new SkinnedRegistry();
        TextureHandle art =
                new TextureHandle(5, 1, 4, 4, com.ikalagaming.graphics.Format.R8G8B8A8_UNORM);
        SkinnedPart shirt =
                new SkinnedPart(
                        mesh(1, 2, 30),
                        null,
                        null,
                        SkinnedPart.NO_TINT,
                        new int[] {
                            SkinnedPart.WHITE,
                            SkinnedPart.WHITE,
                            SkinnedPart.WHITE,
                            SkinnedPart.WHITE
                        },
                        true);
        SkinnedPart boots = new SkinnedPart(mesh(2, 2, 12), null);
        SkinnedInstanceHandle handle = posed(registry, -10, 2, List.of(shirt, boots));
        org.joml.Matrix4f box = new org.joml.Matrix4f().translation(0.5f, 0.25f, 0);
        Assertions.assertTrue(
                registry.setDecal(
                        OWNER,
                        handle,
                        new SkinnedDecal(art, box, 6, -1, 0xFF00_00FF, 0xFF00_FF00)));
        // The decal keeps its own copy of the box
        box.identity();

        Map<Integer, MeshRegistry.Location> locations =
                Map.of(
                        1,
                        new MeshRegistry.Location(100, 200),
                        2,
                        new MeshRegistry.Location(300, 400));
        Heap heap = new Heap();
        new SkinnedPacker()
                .pack(
                        registry,
                        part -> locations.get(part.mesh().mesh().slot()),
                        material -> 0,
                        texture -> texture == art ? 9 : 0,
                        new Vector3d(),
                        planes(),
                        heap);

        ByteBuffer data = heap.data.order(ByteOrder.LITTLE_ENDIAN);
        int decal = SkinnedPacker.DECAL_OFFSET;
        // Column-major: the translation is the last column
        Assertions.assertEquals(0.5f, data.getFloat(decal + 12 * Float.BYTES));
        Assertions.assertEquals(0.25f, data.getFloat(decal + 13 * Float.BYTES));
        Assertions.assertEquals(9, data.getInt(decal + SkinnedPacker.MATRIX_SIZE));
        Assertions.assertEquals(
                6 | 0xFF << 8, data.getInt(decal + SkinnedPacker.MATRIX_SIZE + Integer.BYTES));
        Assertions.assertEquals(
                0xFF00_00FF, data.getInt(decal + SkinnedPacker.MATRIX_SIZE + 2 * Integer.BYTES));

        ByteBuffer draws = heap.draws.order(ByteOrder.LITTLE_ENDIAN);
        Assertions.assertEquals(SkinnedPacker.DECAL_BIT, draws.getInt(0));
        Assertions.assertEquals(0, draws.getInt(SkinnedPacker.DRAW_SIZE));

        // No decal: art 0
        Assertions.assertTrue(registry.setDecal(OWNER, handle, null));
        Heap again = new Heap();
        new SkinnedPacker()
                .pack(
                        registry,
                        part -> locations.get(part.mesh().mesh().slot()),
                        material -> 0,
                        texture -> 9,
                        new Vector3d(),
                        planes(),
                        again);
        Assertions.assertEquals(
                0,
                again.data
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .getInt(decal + SkinnedPacker.MATRIX_SIZE));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new SkinnedDecal(art, new org.joml.Matrix4f(), 8, 0, 0, 0));
    }

    /** Nothing posed, nothing packed. */
    @Test
    void testPackEmpty() {
        SkinnedRegistry registry = new SkinnedRegistry();
        registry.place(OWNER, 2, new Vector3d(), new Quaternionf(), 1);
        Heap heap = new Heap();
        Assertions.assertEquals(
                SkinnedPacker.Counts.NONE,
                new SkinnedPacker()
                        .pack(
                                registry,
                                part -> null,
                                material -> 0,
                                texture -> 0,
                                new Vector3d(),
                                planes(),
                                heap));
        Assertions.assertNull(heap.data);
    }
}
