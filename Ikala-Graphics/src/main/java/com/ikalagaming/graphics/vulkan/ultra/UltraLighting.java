package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.DescriptorSets;
import com.ikalagaming.graphics.vulkan.GeometryArena;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.ByteBuffer;

/**
 * Ultra quality's lighting of the g-buffer, {@code ultra/ultra_light.comp}, recorded by the light
 * stage in place of its full screen pass, with the light stage's own sets (uniforms, bindless
 * textures, occupancy, environment, fog) and a set of its own for the scene color as a storage
 * image. It leaves the scene color as the light stage's pass would, ready to draw the sky into.
 */
public class UltraLighting {

    /** Threads a side of a group. */
    private static final int GROUP = 8;

    /** Where the top level structure's address is in {@code RtGeometry}. */
    private static final int GEOMETRY_TOP_LEVEL_OFFSET = 0;

    /** Where the models' meshes' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_MODEL_MESHES_OFFSET = Long.BYTES;

    /** Where the baked meshes' table's address is in {@code RtGeometry}. */
    private static final int GEOMETRY_BAKED_MESH_TABLE_OFFSET = 2 * Long.BYTES;

    /** Where the baked meshes' vertices' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_BAKED_VERTICES_OFFSET = 3 * Long.BYTES;

    /** Where the baked meshes' indices' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_BAKED_INDICES_OFFSET = 4 * Long.BYTES;

    /** Where the standard meshes' table's address is in {@code RtGeometry}. */
    private static final int GEOMETRY_STANDARD_MESH_TABLE_OFFSET = 5 * Long.BYTES;

    /** Where the standard meshes' vertices' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_STANDARD_VERTICES_OFFSET = 6 * Long.BYTES;

    /** Where the standard meshes' indices' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_STANDARD_INDICES_OFFSET = 7 * Long.BYTES;

    /** Where the extra tables' address is in {@code RtGeometry}. */
    private static final int GEOMETRY_EXTRAS_OFFSET = 8 * Long.BYTES;

    /** The size of the {@code RtGeometry} struct in {@code rt_scene.glsl}: nine addresses. */
    public static final int GEOMETRY_SIZE = 9 * Long.BYTES;

    /** The push constants' size: the geometry, the size, the sun's radius and the rest. */
    static final int PUSH_CONSTANTS_SIZE = GEOMETRY_SIZE + 10 * Integer.BYTES;

    /** Where the size starts in the push constants. */
    private static final int PUSH_CONSTANT_SIZE_OFFSET = GEOMETRY_SIZE;

    /** Where the sun's angular radius is in the push constants. */
    private static final int PUSH_CONSTANT_SUN_RADIUS_OFFSET =
            PUSH_CONSTANT_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the count of light rays a pixel is in the push constants. */
    private static final int PUSH_CONSTANT_LIGHT_RAYS_OFFSET =
            PUSH_CONSTANT_SUN_RADIUS_OFFSET + Float.BYTES;

    /** Where the traced light's size is in the push constants. */
    private static final int PUSH_CONSTANT_HALF_SIZE_OFFSET =
            PUSH_CONSTANT_LIGHT_RAYS_OFFSET + Integer.BYTES;

    /** Where whether the diffuse light is traced is in the push constants. */
    private static final int PUSH_CONSTANT_DIFFUSE_TRACED_OFFSET =
            PUSH_CONSTANT_HALF_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where whether the reflections are traced is in the push constants. */
    private static final int PUSH_CONSTANT_SPECULAR_TRACED_OFFSET =
            PUSH_CONSTANT_DIFFUSE_TRACED_OFFSET + Integer.BYTES;

    /** Where which traced light is shown alone is in the push constants. */
    private static final int PUSH_CONSTANT_TRACED_VIEW_OFFSET =
            PUSH_CONSTANT_SPECULAR_TRACED_OFFSET + Integer.BYTES;

    /** Where the water caustics' clock is in the push constants. */
    private static final int PUSH_CONSTANT_CAUSTIC_CLOCK_OFFSET =
            PUSH_CONSTANT_TRACED_VIEW_OFFSET + Integer.BYTES;

    /**
     * How often the water caustics' pattern repeats, in seconds, CAUSTIC_PERIOD in {@code
     * lighting.glsl}: the clock wraps at it so it keeps its precision.
     */
    private static final double CAUSTIC_PERIOD = 32;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** Show the traced diffuse light alone, see ultra_light.comp. */
    public static final int VIEW_DIFFUSE = 1;

    /** Show the traced reflections alone. */
    public static final int VIEW_SPECULAR = 2;

    /**
     * The bindings of the image set: the scene color and the visibility filter's input, written,
     * and the traced diffuse light and reflections, read.
     */
    private static final int OUTPUT_BINDINGS = 4;

    /**
     * What was traced for the lighting pass to light with.
     *
     * @param diffuseView The traced diffuse light's image view, in the general layout.
     * @param specularView The traced reflections' image view, in the general layout.
     * @param width Their width.
     * @param height Their height.
     * @param diffuse Whether the diffuse light was traced this frame.
     * @param specular Whether the reflections were traced this frame.
     * @param view 0, or {@link #VIEW_DIFFUSE} or {@link #VIEW_SPECULAR} to show one alone.
     */
    public record Traced(
            long diffuseView,
            long specularView,
            int width,
            int height,
            boolean diffuse,
            boolean specular,
            int view) {}

    /** The sun's angular radius as seen from the ground, in radians. */
    public static final float SUN_RADIUS = 0.004_65f;

    /** The lighting shader. */
    private final ShaderVulkan shader;

    /** One output set per frame in flight. */
    private final DescriptorSets imageSets = new DescriptorSets();

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** The sets bound each frame, kept. */
    private final long[] boundSets = new long[6];

    /** When the caustics' clock started, from System.nanoTime. */
    private final long startNanos = System.nanoTime();

    /**
     * Set up.
     *
     * @param shader The lighting shader.
     */
    public UltraLighting(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    /**
     * Make the pipeline.
     *
     * @param state The Vulkan state.
     * @param lightSetLayout The light stage's per-frame set layout.
     */
    public void initialize(@NonNull VulkanState state, long lightSetLayout) {
        for (int i = 0; i < OUTPUT_BINDINGS; ++i) {
            imageSets.binding(i, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, VK_SHADER_STAGE_COMPUTE_BIT);
        }
        imageSets.create(state);
        compute.create(
                state,
                shader,
                PUSH_CONSTANTS_SIZE,
                lightSetLayout,
                state.bindlessTextures.getDescriptorSetLayout(),
                state.occupancy.getSetLayout(),
                state.environment.getSetLayout(),
                state.fogVolume.getReadSetLayout(),
                imageSets.getLayout());
    }

    /**
     * Write the scene geometry's addresses for ray queries, the {@code RtGeometry} struct.
     *
     * @param state The Vulkan state.
     * @param topLevel This frame's top level structure, 0 for none.
     * @param out Where to write, from offset 0.
     */
    public static void putGeometry(@NonNull VulkanState state, long topLevel, ByteBuffer out) {
        final GeometryArena baked = state.bakedGeometry;
        final GeometryArena standard = state.geometry;
        out.putLong(GEOMETRY_TOP_LEVEL_OFFSET, topLevel);
        out.putLong(
                GEOMETRY_MODEL_MESHES_OFFSET,
                state.instances.getModelMeshes().getBuffer().deviceAddress);
        out.putLong(
                GEOMETRY_BAKED_MESH_TABLE_OFFSET, baked.getMeshTable().getBuffer().deviceAddress);
        out.putLong(GEOMETRY_BAKED_VERTICES_OFFSET, baked.getVertices().deviceAddress);
        out.putLong(GEOMETRY_BAKED_INDICES_OFFSET, baked.getIndices().deviceAddress);
        out.putLong(
                GEOMETRY_STANDARD_MESH_TABLE_OFFSET,
                standard.getMeshTable().getBuffer().deviceAddress);
        out.putLong(GEOMETRY_STANDARD_VERTICES_OFFSET, standard.getVertices().deviceAddress);
        out.putLong(GEOMETRY_STANDARD_INDICES_OFFSET, standard.getIndices().deviceAddress);
        out.putLong(
                GEOMETRY_EXTRAS_OFFSET,
                state.ultra == null ? 0 : state.ultra.extras(state.frameIndex));
    }

    /**
     * Light the scene color.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     * @param lightSets The light stage's sets 0 to 4 for this frame.
     * @param topLevel This frame's top level structure, 0 for none.
     * @param width The width lit.
     * @param height The height lit.
     * @param split Whether the traced light is left out for the visibility filter, into its input.
     * @param traced What was traced to light with.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            long @NonNull [] lightSets,
            long topLevel,
            int width,
            int height,
            boolean split,
            @NonNull Traced traced) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final TextureInfoVulkan target = frameData.sceneColor;
        final TextureInfoVulkan visibility = frameData.visibilityInput;
        final long imageSet = imageSets.get(state.frameIndex);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes =
                    VkWriteDescriptorSet.calloc(OUTPUT_BINDINGS, stack);
            final long[] views = {
                target.view, visibility.view, traced.diffuseView(), traced.specularView()
            };
            for (int i = 0; i < OUTPUT_BINDINGS; ++i) {
                VkDescriptorImageInfo.Buffer image = VkDescriptorImageInfo.calloc(1, stack);
                image.get(0).imageView(views[i]).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
                writes.get(i)
                        .sType$Default()
                        .dstSet(imageSet)
                        .dstBinding(i)
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .pImageInfo(image);
            }
            vkUpdateDescriptorSets(state.device.logical, writes, null);

            // Last read by the tone map stage, a frame or more ago
            Commands.imageBarrier(
                    commandBuffer,
                    target.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_GENERAL);
            // Last read by this frame slot's visibility filter, a frame or more ago; in GENERAL
            // even when not written, as the set holds it so
            Commands.imageBarrier(
                    commandBuffer,
                    visibility.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_GENERAL);

            compute.bind(commandBuffer);
            System.arraycopy(lightSets, 0, boundSets, 0, 5);
            boundSets[5] = imageSet;
            compute.bindSets(commandBuffer, 0, boundSets);
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            putGeometry(state, topLevel, constants);
            constants.putInt(PUSH_CONSTANT_SIZE_OFFSET, width);
            constants.putInt(PUSH_CONSTANT_SIZE_OFFSET + Integer.BYTES, height);
            constants.putFloat(PUSH_CONSTANT_SUN_RADIUS_OFFSET, SUN_RADIUS);
            constants.putInt(
                    PUSH_CONSTANT_LIGHT_RAYS_OFFSET,
                    Math.max(1, GraphicsManager.getSettings().ultraLightRays));
            constants.putInt(PUSH_CONSTANT_HALF_SIZE_OFFSET, traced.width());
            constants.putInt(PUSH_CONSTANT_HALF_SIZE_OFFSET + Integer.BYTES, traced.height());
            constants.putInt(PUSH_CONSTANT_DIFFUSE_TRACED_OFFSET, traced.diffuse() ? 1 : 0);
            constants.putInt(PUSH_CONSTANT_SPECULAR_TRACED_OFFSET, traced.specular() ? 1 : 0);
            constants.putInt(PUSH_CONSTANT_TRACED_VIEW_OFFSET, traced.view());
            constants.putFloat(
                    PUSH_CONSTANT_CAUSTIC_CLOCK_OFFSET,
                    (float) ((System.nanoTime() - startNanos) / NANOS_PER_SECOND % CAUSTIC_PERIOD));
            compute.push(commandBuffer, constants);
            vkCmdDispatch(
                    commandBuffer, (width + GROUP - 1) / GROUP, (height + GROUP - 1) / GROUP, 1);

            // Left as the light stage's pass leaves it, for the sky to draw into
            Commands.imageBarrier(
                    commandBuffer,
                    target.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
                            | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
                            | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_GENERAL,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            if (split) {
                // As the light stage's pass leaves it, for the visibility filter to read
                Commands.imageBarrier(
                        commandBuffer,
                        visibility.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_GENERAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
        }
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
        imageSets.destroy(state);
    }
}
