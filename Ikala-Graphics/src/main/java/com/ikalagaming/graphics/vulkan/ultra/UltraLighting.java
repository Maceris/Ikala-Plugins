package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.GeometryArena;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Ultra quality's lighting of the g-buffer, {@code ultra/ultra_light.comp}, recorded by the light
 * stage in place of its full screen pass, with the light stage's own sets (uniforms, bindless
 * textures, occupancy, environment, fog) and a set of its own for the scene color as a storage
 * image. It leaves the scene color as the light stage's pass would, ready to draw the sky into.
 */
public class UltraLighting {

    /** Threads a side of a group. */
    private static final int GROUP = 8;

    /** The size of the {@code RtGeometry} struct in {@code rt_scene.glsl}: nine addresses. */
    public static final int GEOMETRY_SIZE = 9 * Long.BYTES;

    /** The push constants' size: the geometry, the size, the sun's radius and the rest. */
    static final int PUSH_CONSTANTS_SIZE = GEOMETRY_SIZE + 10 * Integer.BYTES;

    /** Where the size starts in the push constants. */
    private static final int SIZE_OFFSET = GEOMETRY_SIZE;

    /** Where the sun's angular radius is in the push constants. */
    private static final int SUN_RADIUS_OFFSET = SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the count of light rays a pixel is in the push constants. */
    private static final int LIGHT_RAYS_OFFSET = SUN_RADIUS_OFFSET + Float.BYTES;

    /**
     * Where the traced light's size is in the push constants, then whether the diffuse light and
     * reflections are traced and which is shown alone.
     */
    private static final int TRACED_OFFSET = LIGHT_RAYS_OFFSET + Integer.BYTES;

    /** Where the water caustics' clock is in the push constants, after the traced light's. */
    private static final int CAUSTIC_CLOCK_OFFSET = TRACED_OFFSET + 5 * Integer.BYTES;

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

    /** The layout of the set holding the output image. */
    private long imageSetLayout = VK_NULL_HANDLE;

    /** The pool the output sets come from. */
    private long descriptorPool = VK_NULL_HANDLE;

    /** One output set per frame in flight. */
    private final long[] imageSets = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** VkPipelineLayout. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** VkPipeline. */
    private long pipeline = VK_NULL_HANDLE;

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
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer out = stack.callocLong(1);
            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(OUTPUT_BINDINGS, stack);
            for (int i = 0; i < OUTPUT_BINDINGS; ++i) {
                bindings.get(i)
                        .binding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical,
                            VkDescriptorSetLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pBindings(bindings),
                            null,
                            out));
            imageSetLayout = out.get(0);

            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(1, stack);
            sizes.get(0)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(imageSets.length * OUTPUT_BINDINGS);
            checkError(
                    vkCreateDescriptorPool(
                            state.device.logical,
                            VkDescriptorPoolCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .maxSets(imageSets.length)
                                    .pPoolSizes(sizes),
                            null,
                            out));
            descriptorPool = out.get(0);
            LongBuffer layouts = stack.mallocLong(imageSets.length);
            for (int i = 0; i < imageSets.length; ++i) {
                layouts.put(i, imageSetLayout);
            }
            LongBuffer sets = stack.mallocLong(imageSets.length);
            checkError(
                    vkAllocateDescriptorSets(
                            state.device.logical,
                            VkDescriptorSetAllocateInfo.calloc(stack)
                                    .sType$Default()
                                    .descriptorPool(descriptorPool)
                                    .pSetLayouts(layouts),
                            sets));
            sets.get(imageSets);

            VkPushConstantRange.Buffer ranges = VkPushConstantRange.calloc(1, stack);
            ranges.get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(PUSH_CONSTANTS_SIZE);
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical,
                            VkPipelineLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pSetLayouts(
                                            stack.longs(
                                                    lightSetLayout,
                                                    state.bindlessTextures.getDescriptorSetLayout(),
                                                    state.occupancy.getSetLayout(),
                                                    state.environment.getSetLayout(),
                                                    state.fogVolume.getReadSetLayout(),
                                                    imageSetLayout))
                                    .pPushConstantRanges(ranges),
                            null,
                            out));
            pipelineLayout = out.get(0);
            VkComputePipelineCreateInfo.Buffer infos = VkComputePipelineCreateInfo.calloc(1, stack);
            infos.get(0).sType$Default().stage(shader.shaderStages.get(0)).layout(pipelineLayout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, infos, null, out));
            pipeline = out.get(0);
        }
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
        out.putLong(0, topLevel);
        out.putLong(8, state.instances.getModelMeshes().getBuffer().deviceAddress);
        out.putLong(16, baked.getMeshTable().getBuffer().deviceAddress);
        out.putLong(24, baked.getVertices().deviceAddress);
        out.putLong(32, baked.getIndices().deviceAddress);
        out.putLong(40, standard.getMeshTable().getBuffer().deviceAddress);
        out.putLong(48, standard.getVertices().deviceAddress);
        out.putLong(56, standard.getIndices().deviceAddress);
        out.putLong(64, state.ultra == null ? 0 : state.ultra.skinnedHits(state.frameIndex));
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
        final long imageSet = imageSets[state.frameIndex];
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

            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            System.arraycopy(lightSets, 0, boundSets, 0, 5);
            boundSets[5] = imageSet;
            Commands.bindDescriptorSets(
                    commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, boundSets);
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            putGeometry(state, topLevel, constants);
            constants.putInt(SIZE_OFFSET, width);
            constants.putInt(SIZE_OFFSET + Integer.BYTES, height);
            constants.putFloat(SUN_RADIUS_OFFSET, SUN_RADIUS);
            constants.putInt(
                    LIGHT_RAYS_OFFSET, Math.max(1, GraphicsManager.getSettings().ultraLightRays));
            constants.putInt(TRACED_OFFSET, traced.width());
            constants.putInt(TRACED_OFFSET + Integer.BYTES, traced.height());
            constants.putInt(TRACED_OFFSET + 2 * Integer.BYTES, traced.diffuse() ? 1 : 0);
            constants.putInt(TRACED_OFFSET + 3 * Integer.BYTES, traced.specular() ? 1 : 0);
            constants.putInt(TRACED_OFFSET + 4 * Integer.BYTES, traced.view());
            constants.putFloat(
                    CAUSTIC_CLOCK_OFFSET,
                    (float) ((System.nanoTime() - startNanos) / NANOS_PER_SECOND % CAUSTIC_PERIOD));
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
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
        vkDestroyPipeline(state.device.logical, pipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        vkDestroyDescriptorPool(state.device.logical, descriptorPool, null);
        vkDestroyDescriptorSetLayout(state.device.logical, imageSetLayout, null);
        pipeline = VK_NULL_HANDLE;
        pipelineLayout = VK_NULL_HANDLE;
        descriptorPool = VK_NULL_HANDLE;
        imageSetLayout = VK_NULL_HANDLE;
    }
}
