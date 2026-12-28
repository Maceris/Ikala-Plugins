package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.vulkan.VK10.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.SkinnedMeshHandle;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.scene.Observer;
import com.ikalagaming.graphics.vulkan.stages.InstanceDrawUpdate;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3dc;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.function.ToIntFunction;

/**
 * Draws skinned meshes, like characters, posed by palettes of bone matrices their owners send each
 * frame. The meshes live in their own geometry buffers in {@link SkinnedVertex} format, skinned in
 * the vertex shader, see {@code skinning.glsl}. Nothing here knows what is being drawn: a skinned
 * instance is a set of meshes, a palette, bounds and a mask of hidden regions.
 *
 * <p>Instances aren't culled on the GPU like standard ones. There are few of them, so each frame
 * {@link #prepare} culls them against the observer on the CPU and writes their draw commands, and
 * the scene pass draws them with one indirect draw, as do the shadow maps redrawn every frame.
 *
 * @author Ches Burks
 */
public final class SkinnedRenderer {
    /** Usage of the data and draw record buffers, which shaders read by device address. */
    private static final int STORAGE_USAGE = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;

    /** Usage of the draw command buffer. */
    private static final int COMMAND_USAGE = VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT;

    /** The geometry buffers skinned meshes live in. */
    @Getter private final GeometryArena arena;

    /** The skinned instances. */
    @Getter private final SkinnedRegistry registry = new SkinnedRegistry();

    /** Packs each frame. Render thread. */
    private final SkinnedPacker packer = new SkinnedPacker();

    /** Each frame's instances and palettes. */
    private final SharedBuffer[] data;

    /** Each frame's draw records. */
    private final SharedBuffer[] draws;

    /** Each frame's draw commands. */
    private final SharedBuffer[] commands;

    /** What each frame packed. */
    private final SkinnedPacker.Counts[] counts;

    /** What the frame packed last did, for measuring; read from any thread. */
    @Getter private volatile SkinnedPacker.Counts lastCounts = SkinnedPacker.Counts.NONE;

    /**
     * Each frame's shadow maps' first command and count, in turn, once {@link #prepareShadows} ran
     * for it; see {@link SkinnedPacker#packShadowMaps}.
     */
    private final int[][] mapCommands;

    /** Whether {@link #prepareShadows} ran for each frame since it was packed. */
    private final boolean[] mapsPacked;

    /** How many shadow commands the frame packed last drew into all its maps, for measuring. */
    @Getter private volatile int lastMapCommands;

    /**
     * The y scale of the projection last packed with, one over the tangent of half the vertical
     * field of view, for working out how much of the view an instance takes up.
     */
    @Getter private volatile float projectionScale = 1;

    /** The state and materials of the frame being packed, for the packer's callbacks. */
    private VulkanState packState;

    private MaterialCache packMaterials;

    /**
     * Finds a part's mesh for the packer. This and the ones below are kept, so packing makes none.
     */
    private final SkinnedPacker.Locator locator =
            part -> getArena().getRegistry().locate(part.mesh().mesh());

    /** Finds a material's index for the packer. */
    private final ToIntFunction<Material> materialIndex =
            material -> packMaterials.getMaterialIndex(material);

    /** Finds a texture's index for the packer. */
    private final ToIntFunction<TextureHandle> textureIndex =
            texture -> packState.textureRegistry.slotOrDefault(texture);

    /** Where the packer writes: the buffers of the frame being packed. */
    private final SkinnedPacker.Buffers buffers =
            new SkinnedPacker.Buffers() {
                @Override
                public ByteBuffer data(long bytes) {
                    return mapped(data[packState.frameIndex], bytes, packState);
                }

                @Override
                public ByteBuffer draws(long bytes) {
                    return mapped(draws[packState.frameIndex], bytes, packState);
                }

                @Override
                public ByteBuffer commands(long bytes) {
                    return mapped(commands[packState.frameIndex], bytes, packState);
                }
            };

    /** Scratch for each shadow map's frustum planes. */
    private final float[][] mapPlanes = new float[SkinnedPacker.SHADOW_MAPS][FrustumPlanes.FLOATS];

    /** Scratch for the observer's frustum planes. */
    private final float[] planes = new float[FrustumPlanes.FLOATS];

    /** Scratch for the observer's projection × view. */
    private final Matrix4f projectionView = new Matrix4f();

    /**
     * Create the geometry buffers and per-frame buffers.
     *
     * @param state The Vulkan state.
     */
    public SkinnedRenderer(@NonNull VulkanState state) {
        arena = new GeometryArena(state, SkinnedVertex.SIZE);
        final int frames = GraphicsManager.MAX_FRAMES_IN_FLIGHT;
        data = new SharedBuffer[frames];
        draws = new SharedBuffer[frames];
        commands = new SharedBuffer[frames];
        counts = new SkinnedPacker.Counts[frames];
        mapCommands = new int[frames][2 * SkinnedPacker.SHADOW_MAPS];
        mapsPacked = new boolean[frames];
        for (int i = 0; i < frames; ++i) {
            data[i] = SharedBuffer.allocate(SharedBuffer.MIN_CAPACITY, state, STORAGE_USAGE);
            draws[i] = SharedBuffer.allocate(SharedBuffer.MIN_CAPACITY, state, STORAGE_USAGE);
            commands[i] = SharedBuffer.allocate(SharedBuffer.MIN_CAPACITY, state, COMMAND_USAGE);
            counts[i] = SkinnedPacker.Counts.NONE;
        }
    }

    /**
     * Add a skinned mesh, checked and copied to staging memory before this returns. Safe from any
     * thread.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns it.
     * @param vertices The scene vertices, {@link SkinnedVertex#SCENE_FLOATS} floats each.
     * @param joints Four bone indices per vertex.
     * @param weights Four weights per vertex.
     * @param regions One mask region per vertex, or null for none.
     * @param indices The triangle indices.
     * @param aabbMin The minimum corner of the mesh's rest bounds.
     * @param aabbMax The maximum corner of the mesh's rest bounds.
     * @return The handle, pending until uploaded.
     * @throws IllegalArgumentException If the data is malformed.
     */
    public SkinnedMeshHandle register(
            @NonNull VulkanState state,
            @NonNull String owner,
            float @NonNull [] vertices,
            int @NonNull [] joints,
            float @NonNull [] weights,
            int[] regions,
            int @NonNull [] indices,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax) {
        final int vertexCount = vertices.length / SkinnedVertex.SCENE_FLOATS;
        ByteBuffer vertexData = MemoryUtil.memAlloc(vertexCount * SkinnedVertex.SIZE);
        ByteBuffer indexData = MemoryUtil.memAlloc(indices.length * Integer.BYTES);
        try {
            final int jointCount =
                    SkinnedVertex.pack(vertices, joints, weights, regions, vertexData);
            vertexData.flip();
            indexData.asIntBuffer().put(indices);
            MeshHandle mesh = arena.register(state, owner, vertexData, indexData, aabbMin, aabbMax);
            return new SkinnedMeshHandle(mesh, jointCount);
        } finally {
            MemoryUtil.memFree(indexData);
            MemoryUtil.memFree(vertexData);
        }
    }

    /**
     * Record the uploads of meshes registered since last frame, at the start of the frame.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    public void record(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        arena.record(state, commandBuffer);
    }

    /**
     * Pack this frame's instances: cull them against the observer and write their data and draw
     * commands. Call before the shadow and scene passes.
     *
     * @param state The Vulkan state.
     * @param camera The camera's world position, the origin of render space.
     * @param observer The point of view to cull against.
     * @param materials The scene's materials, for their indices.
     */
    public void prepare(
            @NonNull VulkanState state,
            @NonNull Vector3dc camera,
            @NonNull Observer observer,
            @NonNull MaterialCache materials) {
        final int frame = state.frameIndex;
        mapsPacked[frame] = false;
        if (registry.isEmpty()) {
            // Nothing to pack, and no callbacks made for it
            counts[frame] = SkinnedPacker.Counts.NONE;
            lastCounts = SkinnedPacker.Counts.NONE;
            return;
        }
        observer.getProjectionMatrix().mul(observer.getViewMatrix(), projectionView);
        projectionScale = Math.abs(observer.getProjectionMatrix().m11());
        FrustumPlanes.extract(projectionView, observer.getPosition(), camera, planes);
        packState = state;
        packMaterials = materials;
        counts[frame] =
                packer.pack(
                        registry, locator, materialIndex, textureIndex, camera, planes, buffers);
        packState = null;
        packMaterials = null;
        lastCounts = counts[frame];
    }

    /**
     * Cull this frame's shadow casters into each shadow map: write each map's own shadow commands,
     * for the casters inside its volume only. Call after {@link #prepare}, once the maps are
     * placed, and before drawing shadows; maps without a run of their own draw every caster.
     *
     * @param state The Vulkan state.
     * @param maps Each shadow map's projection and view, in render space, up to {@link
     *     SkinnedPacker#SHADOW_MAPS}.
     * @param cullingDisabled Whether culling is turned off for debugging, so every map draws every
     *     caster.
     */
    public void prepareShadows(
            @NonNull VulkanState state, @NonNull Matrix4fc[] maps, boolean cullingDisabled) {
        final int frame = state.frameIndex;
        final SkinnedPacker.Counts packed = counts[frame];
        if (packed.shadowCommands() == 0 || cullingDisabled) {
            return;
        }
        final float[][] planes =
                maps.length == mapPlanes.length ? mapPlanes : new float[maps.length][];
        for (int m = 0; m < maps.length; ++m) {
            if (planes[m] == null) {
                planes[m] = new float[FrustumPlanes.FLOATS];
            }
            FrustumPlanes.extract(maps[m], planes[m]);
        }
        final ByteBuffer all =
                commands[frame].mapped(
                        (2 + SkinnedPacker.SHADOW_MAPS)
                                * packed.shadowFirst()
                                * InstanceDrawUpdate.DRAW_COMMAND_SIZE);
        packer.packShadowMaps(planes, all, mapCommands[frame]);
        for (int m = maps.length; m < SkinnedPacker.SHADOW_MAPS; ++m) {
            // No volume given: every caster
            mapCommands[frame][2 * m] = packed.shadowFirst();
            mapCommands[frame][2 * m + 1] = packed.shadowCommands();
        }
        mapsPacked[frame] = true;
        int drawn = 0;
        for (int m = 0; m < maps.length; ++m) {
            drawn += mapCommands[frame][2 * m + 1];
        }
        lastMapCommands = drawn;
    }

    /**
     * Grow a per-frame buffer if needed and map it.
     *
     * @param buffer The buffer.
     * @param bytes How many bytes are needed.
     * @param state The Vulkan state.
     * @return The mapped bytes.
     */
    private static ByteBuffer mapped(SharedBuffer buffer, long bytes, VulkanState state) {
        buffer.ensureCapacity(bytes, state);
        return buffer.mapped((int) bytes);
    }

    /**
     * How many shadow casting parts a frame packed, which ray tracing poses for its shadows.
     *
     * @param frameIndex The frame in flight.
     * @return The count, 0 for none.
     */
    public int shadowParts(int frameIndex) {
        return counts[frameIndex].shadowCommands();
    }

    /**
     * One of the shadow casting parts the frame packed last, see {@link SkinnedPacker#shadowPart}.
     * Render thread, after {@link #prepare} for the frame.
     *
     * @param part The part, below {@link #shadowParts}.
     * @param out Where to put it, {@link SkinnedPacker#SHADOW_PART_INTS} ints.
     */
    public void shadowPart(int part, int @NonNull [] out) {
        packer.shadowPart(part, out);
    }

    /**
     * The device address of a frame's instances and palettes, see {@code skinning.glsl}.
     *
     * @param frameIndex The frame in flight.
     * @return The address.
     */
    public long dataAddress(int frameIndex) {
        return data[frameIndex].deviceAddress;
    }

    /**
     * The device address of a frame's draw records, see {@code skinning.glsl}.
     *
     * @param frameIndex The frame in flight.
     * @return The address.
     */
    public long drawsAddress(int frameIndex) {
        return draws[frameIndex].deviceAddress;
    }

    /**
     * Draw no skinned instances in a frame, as for a preview, which has none of its own.
     *
     * @param frameIndex The frame in flight.
     */
    public void skipFrame(int frameIndex) {
        counts[frameIndex] = SkinnedPacker.Counts.NONE;
    }

    /**
     * Whether this frame draws any skinned instance into the scene.
     *
     * @param frameIndex The frame in flight.
     * @return True if there are scene draws.
     */
    public boolean hasSceneDraws(int frameIndex) {
        return counts[frameIndex].sceneCommands() > 0;
    }

    /**
     * Whether this frame draws any skinned instance into the shadow maps.
     *
     * @param frameIndex The frame in flight.
     * @return True if there are shadow draws.
     */
    public boolean hasShadowDraws(int frameIndex) {
        return counts[frameIndex].shadowCommands() > 0;
    }

    /**
     * Whether this frame draws any skinned instance into one shadow map.
     *
     * @param frameIndex The frame in flight.
     * @param map The map, as given to {@link #prepareShadows}, or -1 for one without a volume.
     * @return True if there are shadow draws for it.
     */
    public boolean hasShadowDraws(int frameIndex, int map) {
        return shadowRange(frameIndex, map, 1) > 0;
    }

    /**
     * Where a shadow map's commands are.
     *
     * @param frameIndex The frame in flight.
     * @param map The map, or -1 for one without a volume.
     * @param part 0 for the first command, 1 for the count.
     * @return The first command or the count.
     */
    private int shadowRange(int frameIndex, int map, int part) {
        if (mapsPacked[frameIndex] && map >= 0 && map < SkinnedPacker.SHADOW_MAPS) {
            return mapCommands[frameIndex][2 * map + part];
        }
        final SkinnedPacker.Counts frame = counts[frameIndex];
        return part == 0 ? frame.shadowFirst() : frame.shadowCommands();
    }

    /**
     * Draw this frame's skinned instances into the scene. The skinned scene pipeline must be bound.
     *
     * @param commandBuffer The command buffer, inside the rendering.
     * @param frameIndex The frame in flight.
     * @param pipelineLayout The pipeline layout, for the push constants.
     * @param pushOffset Where the shader's two buffer addresses go in the push constants.
     */
    public void drawScene(
            @NonNull VkCommandBuffer commandBuffer,
            int frameIndex,
            long pipelineLayout,
            int pushOffset) {
        draw(
                commandBuffer,
                frameIndex,
                pipelineLayout,
                pushOffset,
                0,
                counts[frameIndex].sceneCommands());
    }

    /**
     * Draw this frame's shadow casting skinned instances into a shadow map: those inside its
     * volume, if {@link #prepareShadows} culled them into it, else all of them. The skinned shadow
     * pipeline must be bound.
     *
     * @param commandBuffer The command buffer, inside the rendering.
     * @param frameIndex The frame in flight.
     * @param pipelineLayout The pipeline layout, for the push constants.
     * @param pushOffset Where the shader's two buffer addresses go in the push constants.
     * @param map The map, as given to {@link #prepareShadows}, or -1 for one without a volume.
     */
    public void drawShadows(
            @NonNull VkCommandBuffer commandBuffer,
            int frameIndex,
            long pipelineLayout,
            int pushOffset,
            int map) {
        draw(
                commandBuffer,
                frameIndex,
                pipelineLayout,
                pushOffset,
                shadowRange(frameIndex, map, 0),
                shadowRange(frameIndex, map, 1));
    }

    /**
     * Bind the skinned geometry and the frame's buffers, and draw a range of commands.
     *
     * @param commandBuffer The command buffer, inside the rendering.
     * @param frameIndex The frame in flight.
     * @param pipelineLayout The pipeline layout.
     * @param pushOffset Where the two buffer addresses go in the push constants.
     * @param first The first command.
     * @param count How many commands.
     */
    private void draw(
            VkCommandBuffer commandBuffer,
            int frameIndex,
            long pipelineLayout,
            int pushOffset,
            int first,
            int count) {
        if (count == 0) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer addresses = stack.malloc(2 * Long.BYTES);
            addresses.putLong(0, data[frameIndex].deviceAddress);
            addresses.putLong(Long.BYTES, draws[frameIndex].deviceAddress);
            vkCmdPushConstants(
                    commandBuffer,
                    pipelineLayout,
                    VK_SHADER_STAGE_VERTEX_BIT,
                    pushOffset,
                    addresses);
            LongBuffer vertexBuffers = stack.longs(arena.getVertices().buffer);
            vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, stack.longs(0));
            vkCmdBindIndexBuffer(commandBuffer, arena.getIndices().buffer, 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexedIndirect(
                    commandBuffer,
                    commands[frameIndex].buffer,
                    (long) first * InstanceDrawUpdate.DRAW_COMMAND_SIZE,
                    count,
                    InstanceDrawUpdate.DRAW_COMMAND_SIZE);
        }
    }

    /**
     * Remove every skinned instance and mesh a plugin owns. Safe from any thread.
     *
     * @param owner The plugin's key.
     * @return How many instances and meshes were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        return registry.removeAllOwnedBy(owner) + arena.releaseAllOwnedBy(owner);
    }

    /**
     * Free every buffer. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (int i = 0; i < data.length; ++i) {
            SharedBuffer.free(data[i], state);
            SharedBuffer.free(draws[i], state);
            SharedBuffer.free(commands[i], state);
        }
        arena.cleanup(state);
    }
}
