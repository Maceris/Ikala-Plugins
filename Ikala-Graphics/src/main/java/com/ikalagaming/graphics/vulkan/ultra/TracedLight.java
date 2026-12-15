package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.graphics.vulkan.GBuffer;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Ultra quality's traced diffuse light or reflections: one ray a pixel at half the resolution
 * ({@code ultra/gi_trace.comp} or {@code ultra/gi_reflect.comp}), blended over time ({@code
 * ultra/gi_temporal.comp}) and smoothed across the screen by edge-avoiding passes ({@code
 * ultra/gi_atrous.comp}), for the lighting pass to upsample and light surfaces with. The two kinds
 * share the temporal and smoothing shaders, which smooth reflections less the smoother the surface.
 * Recorded by {@link UltraRenderer} inside the light stage, with the light stage's sets, so the
 * light uniforms are this frame's.
 *
 * <p>Its images stay in the general layout. The history and moments are kept twice, this frame's
 * and last frame's, swapped by frame slot, so with two frames in flight the history a frame reads
 * is the one the frame before wrote.
 */
@Slf4j
public class TracedLight {

    /** What is traced. */
    @RequiredArgsConstructor
    public enum Kind {
        /** The light from everything around, over the hemisphere. */
        DIFFUSE(0, "UltraDiffuseTrace", "UltraDiffuseTemporal", "UltraDiffuseSmooth"),
        /** The light the specular lobe gathers, for smooth surfaces. */
        SPECULAR(1, "UltraSpecularTrace", "UltraSpecularTemporal", "UltraSpecularSmooth");

        /** The shaders' mode, MODE_DIFFUSE or MODE_SPECULAR. */
        private final int mode;

        /** The frame timing names of the passes, see {@link FrameTimings}. */
        private final String traceTiming;

        private final String temporalTiming;
        private final String smoothTiming;
    }

    /** Threads a side of a group. */
    private static final int GROUP = 8;

    /** How many smoothing passes run, the last at a step of 2 to one less than this. */
    private static final int ATROUS_PASSES = 4;

    /** How far the camera may move in a frame and keep the history, in meters. */
    private static final double MAX_CAMERA_MOVE = 2;

    /** The push constant range every pass's layout has, in bytes, the least Vulkan guarantees. */
    private static final int PUSH_CONSTANTS_SIZE = 128;

    /** The trace pass's push constants: where the size starts, after the geometry's addresses. */
    private static final int TRACE_SIZE_OFFSET = UltraLighting.GEOMETRY_SIZE;

    /** The temporal pass's push constants: where the sizes start, after the reprojection. */
    private static final int TEMPORAL_SIZE_OFFSET = 16 * Float.BYTES;

    /** The temporal pass's flag that the history can be read. */
    private static final int FLAG_HISTORY = 1;

    /** The temporal pass's flag that the g-buffer's motion vectors are followed. */
    private static final int FLAG_MOTION = 2;

    /** The bindings of the images set, see the shaders. */
    private static final int BINDING_TRACED = 0;

    private static final int BINDING_PREVIOUS_HISTORY = 1;
    private static final int BINDING_HISTORY = 2;
    private static final int BINDING_PREVIOUS_MOMENTS = 3;
    private static final int BINDING_MOMENTS = 4;
    private static final int BINDING_PING = 5;
    private static final int BINDING_PONG = 6;
    private static final int BINDING_GUIDE = 7;
    private static final int BINDINGS = 8;

    /** The binding of the radiance cache's table, after the images. */
    private static final int BINDING_CACHE = BINDINGS;

    /** A storage image of the pass, with its memory. */
    private record Image(long image, long allocation, long view) {}

    private final ShaderVulkan traceShader;
    private final ShaderVulkan temporalShader;
    private final ShaderVulkan atrousShader;

    private long setLayout = VK_NULL_HANDLE;
    private long descriptorPool = VK_NULL_HANDLE;
    private final long[] sets = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
    private long pipelineLayout = VK_NULL_HANDLE;
    private long tracePipeline = VK_NULL_HANDLE;
    private long temporalPipeline = VK_NULL_HANDLE;
    private long atrousPipeline = VK_NULL_HANDLE;

    /** The images, null until the first frame that needs them or after a resize. */
    private Image traced;

    private final Image[] history = new Image[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
    private final Image[] moments = new Image[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
    private Image ping;
    private Image pong;
    private Image guide;

    /** The size the images were made for, the half of the real size rounded up. */
    private int imageWidth;

    private int imageHeight;

    /** Whether the images were just made and are still in the undefined layout. */
    private boolean fresh;

    /** Whether last frame's history holds anything. */
    private boolean historyValid;

    private int previousWidth;
    private int previousHeight;
    private int previousViewID;
    private final Matrix4f previousProjection = new Matrix4f();
    private final Matrix4f previousView = new Matrix4f();
    private final Vector3d previousCamera = new Vector3d();
    private final Vector3d cameraScratch = new Vector3d();
    private final Vector3d cameraMove = new Vector3d();
    private final Matrix4d reprojection = new Matrix4d();
    private final Matrix4d reprojectionTemp = new Matrix4d();
    private final Matrix4f reprojectionFloat = new Matrix4f();
    private final long[] boundSets = new long[6];

    /** What is traced. */
    private final Kind kind;

    /**
     * Set up.
     *
     * @param kind What is traced.
     * @param traceShader The trace pass.
     * @param temporalShader The temporal pass.
     * @param atrousShader The smoothing passes.
     */
    public TracedLight(
            @NonNull Kind kind,
            @NonNull ShaderVulkan traceShader,
            @NonNull ShaderVulkan temporalShader,
            @NonNull ShaderVulkan atrousShader) {
        this.kind = kind;
        this.traceShader = traceShader;
        this.temporalShader = temporalShader;
        this.atrousShader = atrousShader;
    }

    /**
     * Make the pipelines.
     *
     * @param state The Vulkan state.
     * @param lightSetLayout The light stage's per-frame set layout.
     * @param cacheTable The radiance cache's table, see {@link RadianceCache#buffer()}.
     */
    public void initialize(@NonNull VulkanState state, long lightSetLayout, long cacheTable) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer out = stack.callocLong(1);
            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(BINDINGS + 1, stack);
            for (int i = 0; i <= BINDINGS; ++i) {
                bindings.get(i)
                        .binding(i)
                        .descriptorType(
                                i == BINDING_CACHE
                                        ? VK_DESCRIPTOR_TYPE_STORAGE_BUFFER
                                        : VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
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
            setLayout = out.get(0);

            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(2, stack);
            sizes.get(0)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(sets.length * BINDINGS);
            sizes.get(1).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(sets.length);
            checkError(
                    vkCreateDescriptorPool(
                            state.device.logical,
                            VkDescriptorPoolCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .maxSets(sets.length)
                                    .pPoolSizes(sizes),
                            null,
                            out));
            descriptorPool = out.get(0);
            LongBuffer layouts = stack.mallocLong(sets.length);
            for (int i = 0; i < sets.length; ++i) {
                layouts.put(i, setLayout);
            }
            LongBuffer allocated = stack.mallocLong(sets.length);
            checkError(
                    vkAllocateDescriptorSets(
                            state.device.logical,
                            VkDescriptorSetAllocateInfo.calloc(stack)
                                    .sType$Default()
                                    .descriptorPool(descriptorPool)
                                    .pSetLayouts(layouts),
                            allocated));
            allocated.get(sets);
            VkWriteDescriptorSet.Buffer cacheWrites =
                    VkWriteDescriptorSet.calloc(sets.length, stack);
            for (int frame = 0; frame < sets.length; ++frame) {
                VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
                info.get(0).buffer(cacheTable).offset(0).range(VK_WHOLE_SIZE);
                cacheWrites
                        .get(frame)
                        .sType$Default()
                        .dstSet(sets[frame])
                        .dstBinding(BINDING_CACHE)
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .pBufferInfo(info);
            }
            vkUpdateDescriptorSets(state.device.logical, cacheWrites, null);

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
                                                    setLayout))
                                    .pPushConstantRanges(ranges),
                            null,
                            out));
            pipelineLayout = out.get(0);
            tracePipeline = pipeline(state, traceShader, stack);
            temporalPipeline = pipeline(state, temporalShader, stack);
            atrousPipeline = pipeline(state, atrousShader, stack);
        }
    }

    /**
     * Make a compute pipeline in the shared layout.
     *
     * @param state The Vulkan state.
     * @param shader The shader.
     * @param stack The stack to allocate on.
     * @return The VkPipeline.
     */
    private long pipeline(
            @NonNull VulkanState state, @NonNull ShaderVulkan shader, @NonNull MemoryStack stack) {
        LongBuffer out = stack.callocLong(1);
        VkComputePipelineCreateInfo.Buffer infos = VkComputePipelineCreateInfo.calloc(1, stack);
        infos.get(0).sType$Default().stage(shader.shaderStages.get(0)).layout(pipelineLayout);
        checkError(
                vkCreateComputePipelines(state.device.logical, VK_NULL_HANDLE, infos, null, out));
        return out.get(0);
    }

    /**
     * Make an image for the passes.
     *
     * @param state The Vulkan state.
     * @param format The format.
     * @return The image, in the undefined layout.
     */
    private Image createImage(@NonNull VulkanState state, int format) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer out = stack.callocLong(1);
            PointerBuffer allocationOut = stack.callocPointer(1);
            checkError(
                    vmaCreateImage(
                            state.vmaAllocator,
                            VkImageCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .imageType(VK_IMAGE_TYPE_2D)
                                    .format(format)
                                    .extent(e -> e.set(imageWidth, imageHeight, 1))
                                    .mipLevels(1)
                                    .arrayLayers(1)
                                    .samples(VK_SAMPLE_COUNT_1_BIT)
                                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                                    .usage(VK_IMAGE_USAGE_STORAGE_BIT)
                                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED),
                            VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO),
                            out,
                            allocationOut,
                            null));
            final long image = out.get(0);
            final long allocation = allocationOut.get(0);
            checkError(
                    vkCreateImageView(
                            state.device.logical,
                            VkImageViewCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .image(image)
                                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                                    .format(format)
                                    .subresourceRange(
                                            range ->
                                                    range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                            .levelCount(1)
                                                            .layerCount(1)),
                            null,
                            out));
            return new Image(image, allocation, out.get(0));
        }
    }

    /**
     * Free an image once the frames using it are done.
     *
     * @param state The Vulkan state.
     * @param image The image, or null.
     */
    private static void release(@NonNull VulkanState state, Image image) {
        if (image == null) {
            return;
        }
        state.deferFree(
                () -> {
                    vkDestroyImageView(state.device.logical, image.view(), null);
                    vmaDestroyImage(state.vmaAllocator, image.image(), image.allocation());
                });
    }

    /** Every image, for barriers and freeing. */
    private Image[] allImages() {
        return new Image[] {
            traced, history[0], history[1], moments[0], moments[1], ping, pong, guide
        };
    }

    /**
     * Make the images for the real size if they were made for another, and point the sets at them.
     *
     * @param state The Vulkan state.
     */
    private void ensureImages(@NonNull VulkanState state) {
        final int width = (state.realSize.width() + 1) / 2;
        final int height = (state.realSize.height() + 1) / 2;
        if (traced != null && width == imageWidth && height == imageHeight) {
            return;
        }
        for (Image image : allImages()) {
            release(state, image);
        }
        imageWidth = width;
        imageHeight = height;
        traced = createImage(state, VK_FORMAT_R16G16B16A16_SFLOAT);
        for (int i = 0; i < history.length; ++i) {
            history[i] = createImage(state, VK_FORMAT_R16G16B16A16_SFLOAT);
            moments[i] = createImage(state, VK_FORMAT_R16G16_SFLOAT);
        }
        ping = createImage(state, VK_FORMAT_R16G16B16A16_SFLOAT);
        pong = createImage(state, VK_FORMAT_R16G16B16A16_SFLOAT);
        guide = createImage(state, VK_FORMAT_R32G32B32A32_SFLOAT);
        fresh = true;
        historyValid = false;
        log.debug("Ultra {} light images at {} x {}", kind, width, height);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes =
                    VkWriteDescriptorSet.calloc(sets.length * BINDINGS, stack);
            for (int frame = 0; frame < sets.length; ++frame) {
                final int previous = (frame + sets.length - 1) % sets.length;
                final Image[] bound = new Image[BINDINGS];
                bound[BINDING_TRACED] = traced;
                bound[BINDING_PREVIOUS_HISTORY] = history[previous];
                bound[BINDING_HISTORY] = history[frame];
                bound[BINDING_PREVIOUS_MOMENTS] = moments[previous];
                bound[BINDING_MOMENTS] = moments[frame];
                bound[BINDING_PING] = ping;
                bound[BINDING_PONG] = pong;
                bound[BINDING_GUIDE] = guide;
                for (int binding = 0; binding < BINDINGS; ++binding) {
                    VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack);
                    info.get(0)
                            .imageView(bound[binding].view())
                            .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
                    writes.get(frame * BINDINGS + binding)
                            .sType$Default()
                            .dstSet(sets[frame])
                            .dstBinding(binding)
                            .descriptorCount(1)
                            .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                            .pImageInfo(info);
                }
            }
            // The sets were last used by frames that have finished, see VulkanInstance.setQuality
            // and the frame fences; a resize waits for the device too
            vkUpdateDescriptorSets(state.device.logical, writes, null);
        }
    }

    /**
     * The smoothed diffuse light's image view, in the general layout once {@link #record} has run
     * this frame.
     *
     * @return The VkImageView.
     */
    public long resultView() {
        return pong.view();
    }

    /**
     * The size of the light, half the real size rounded up.
     *
     * @param width The width drawn.
     * @return The half width.
     */
    public static int halfOf(int width) {
        return (width + 1) / 2;
    }

    /**
     * Make the images if the size changed and move new ones to the general layout, every frame
     * Ultra lights, traced or not, since the lighting pass reads the result's image either way.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     */
    public void prepare(@NonNull VkCommandBuffer commandBuffer, @NonNull VulkanState state) {
        ensureImages(state);
        if (!fresh) {
            return;
        }
        for (Image image : allImages()) {
            Commands.imageBarrier(
                    commandBuffer,
                    image.image(),
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_NONE,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_GENERAL);
        }
        fresh = false;
    }

    /**
     * Trace, blend and smooth this frame's light, after {@link #prepare}.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     * @param scene The scene drawn.
     * @param lightSets The light stage's sets 0 to 4.
     * @param topLevel This frame's top level structure.
     * @param width The width drawn.
     * @param height The height drawn.
     * @param useCache Whether to read and add to the radiance cache, which must be resolved.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull Scene scene,
            long @NonNull [] lightSets,
            long topLevel,
            int width,
            int height,
            boolean useCache) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final PerFrameData previousData =
                state.perFrameData[
                        (state.frameIndex + GraphicsManager.MAX_FRAMES_IN_FLIGHT - 1)
                                % GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        final int halfWidth = halfOf(width);
        final int halfHeight = halfOf(height);
        final Matrix4f projection = scene.getProjection().getProjectionMatrix();
        final Matrix4f view = scene.getCamera().getViewMatrix();
        final Vector3d camera = cameraScratch.set(scene.getCamera().getPosition());
        final Vector3d move = cameraMove.set(camera).sub(previousCamera);
        final boolean readHistory =
                historyValid
                        && width == previousWidth
                        && height == previousHeight
                        && scene.getViewID() == previousViewID
                        && move.length() <= MAX_CAMERA_MOVE;

        // Last frame's passes wrote the history this frame reads, and read what it writes
        computeToCompute(commandBuffer);

        System.arraycopy(lightSets, 0, boundSets, 0, 5);
        boundSets[5] = sets[state.frameIndex];
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, boundSets);
        final int groupsX = (halfWidth + GROUP - 1) / GROUP;
        final int groupsY = (halfHeight + GROUP - 1) / GROUP;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);

            // Trace
            UltraLighting.putGeometry(state, topLevel, constants);
            constants.putInt(TRACE_SIZE_OFFSET, width);
            constants.putInt(TRACE_SIZE_OFFSET + 4, height);
            constants.putInt(TRACE_SIZE_OFFSET + 8, halfWidth);
            constants.putInt(TRACE_SIZE_OFFSET + 12, halfHeight);
            constants.putFloat(TRACE_SIZE_OFFSET + 16, UltraLighting.SUN_RADIUS);
            // Lights lit what rays hit only through the light tree
            constants.putInt(TRACE_SIZE_OFFSET + 20, frameData.lightTreeRoot != -1 ? 1 : 0);
            constants.putInt(TRACE_SIZE_OFFSET + 24, frameData.lightTreeRoot);
            constants.putInt(TRACE_SIZE_OFFSET + 28, useCache ? 1 : 0);
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, tracePipeline);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
            vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
            computeToCompute(commandBuffer);
            mark(commandBuffer, state, kind.traceTiming);

            // Blend over time
            Commands.cleared(constants);
            reprojectionFloat
                    .set(
                            TaaMath.reprojection(
                                    projection,
                                    view,
                                    previousProjection,
                                    previousView,
                                    move,
                                    reprojection,
                                    reprojectionTemp))
                    .get(0, constants);
            constants.putInt(TEMPORAL_SIZE_OFFSET, width);
            constants.putInt(TEMPORAL_SIZE_OFFSET + 4, height);
            constants.putInt(TEMPORAL_SIZE_OFFSET + 8, halfWidth);
            constants.putInt(TEMPORAL_SIZE_OFFSET + 12, halfHeight);
            constants.putInt(TEMPORAL_SIZE_OFFSET + 16, previousData.gBuffer.depth().bindlessIndex);
            constants.putInt(
                    TEMPORAL_SIZE_OFFSET + 20,
                    frameData.gBuffer.textures()[GBuffer.MOTION].bindlessIndex);
            constants.putInt(
                    TEMPORAL_SIZE_OFFSET + 24,
                    (readHistory ? FLAG_HISTORY : 0)
                            | (GraphicsManager.getSettings().motionVectors ? FLAG_MOTION : 0));
            constants.putInt(TEMPORAL_SIZE_OFFSET + 28, kind.mode);
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, temporalPipeline);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
            vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
            computeToCompute(commandBuffer);
            mark(commandBuffer, state, kind.temporalTiming);

            // Smooth
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, atrousPipeline);
            for (int pass = 0; pass < ATROUS_PASSES; ++pass) {
                constants.putInt(0, width);
                constants.putInt(4, height);
                constants.putInt(8, halfWidth);
                constants.putInt(12, halfHeight);
                constants.putInt(16, pass);
                constants.putInt(20, kind.mode);
                vkCmdPushConstants(
                        commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
                vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
                computeToCompute(commandBuffer);
            }
            mark(commandBuffer, state, kind.smoothTiming);
        }

        historyValid = true;
        previousWidth = width;
        previousHeight = height;
        previousViewID = scene.getViewID();
        previousProjection.set(projection);
        previousView.set(view);
        previousCamera.set(camera);
    }

    /**
     * Note that a pass finished, for the frame timings.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     * @param name The pass's timing name.
     */
    private static void mark(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull String name) {
        state.frameTimings.mark(commandBuffer, state.frameIndex, name);
    }

    /**
     * A barrier between compute passes that write and read storage images.
     *
     * @param commandBuffer The command buffer.
     */
    private static void computeToCompute(@NonNull VkCommandBuffer commandBuffer) {
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
    }

    /** Forget the history, as when the light isn't traced for a while. */
    public void forget() {
        historyValid = false;
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (Image image : allImages()) {
            if (image != null) {
                vkDestroyImageView(state.device.logical, image.view(), null);
                vmaDestroyImage(state.vmaAllocator, image.image(), image.allocation());
            }
        }
        traced = null;
        history[0] = null;
        history[1] = null;
        moments[0] = null;
        moments[1] = null;
        ping = null;
        pong = null;
        guide = null;
        vkDestroyPipeline(state.device.logical, tracePipeline, null);
        vkDestroyPipeline(state.device.logical, temporalPipeline, null);
        vkDestroyPipeline(state.device.logical, atrousPipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        vkDestroyDescriptorPool(state.device.logical, descriptorPool, null);
        vkDestroyDescriptorSetLayout(state.device.logical, setLayout, null);
    }
}
