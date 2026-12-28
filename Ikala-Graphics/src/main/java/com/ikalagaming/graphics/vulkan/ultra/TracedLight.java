package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.CameraHistory;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.DescriptorSets;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.graphics.vulkan.GBuffer;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.StorageImage;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.ByteBuffer;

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

    /** The push constant range every pass's layout has, in bytes, the least Vulkan guarantees. */
    private static final int PUSH_CONSTANTS_SIZE = 128;

    /** Where the size is in the trace pass's push constants. */
    private static final int TRACE_SIZE_OFFSET = UltraLighting.GEOMETRY_SIZE;

    /** Where the traced size is in the trace pass's push constants. */
    private static final int TRACE_HALF_SIZE_OFFSET = TRACE_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the sun's angular radius is in the trace pass's push constants. */
    private static final int TRACE_SUN_RADIUS_OFFSET = TRACE_HALF_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where whether there is a light tree is in the trace pass's push constants. */
    private static final int TRACE_LIGHT_TREE_BUILT_OFFSET = TRACE_SUN_RADIUS_OFFSET + Float.BYTES;

    /** Where the light tree's root is in the trace pass's push constants. */
    private static final int TRACE_LIGHT_ROOT_OFFSET =
            TRACE_LIGHT_TREE_BUILT_OFFSET + Integer.BYTES;

    /** Where whether the radiance cache is used is in the trace pass's push constants. */
    private static final int TRACE_CACHE_ENABLED_OFFSET = TRACE_LIGHT_ROOT_OFFSET + Integer.BYTES;

    /** Where the reprojection is in the temporal pass's push constants. */
    private static final int TEMPORAL_REPROJECTION_OFFSET = 0;

    /** Where the size is in the temporal pass's push constants. */
    private static final int TEMPORAL_SIZE_OFFSET = TEMPORAL_REPROJECTION_OFFSET + 16 * Float.BYTES;

    /** Where the traced size is in the temporal pass's push constants. */
    private static final int TEMPORAL_HALF_SIZE_OFFSET = TEMPORAL_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the last depth's index is in the temporal pass's push constants. */
    private static final int TEMPORAL_PREVIOUS_DEPTH_OFFSET =
            TEMPORAL_HALF_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the motion vectors' index is in the temporal pass's push constants. */
    private static final int TEMPORAL_MOTION_OFFSET =
            TEMPORAL_PREVIOUS_DEPTH_OFFSET + Integer.BYTES;

    /** Where the flags are in the temporal pass's push constants. */
    private static final int TEMPORAL_FLAGS_OFFSET = TEMPORAL_MOTION_OFFSET + Integer.BYTES;

    /** Where the kind of light is in the temporal pass's push constants. */
    private static final int TEMPORAL_MODE_OFFSET = TEMPORAL_FLAGS_OFFSET + Integer.BYTES;

    /** Where the size is in the smoothing passes' push constants. */
    private static final int SMOOTH_SIZE_OFFSET = 0;

    /** Where the traced size is in the smoothing passes' push constants. */
    private static final int SMOOTH_HALF_SIZE_OFFSET = SMOOTH_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the pass's number is in the smoothing passes' push constants. */
    private static final int SMOOTH_PASS_OFFSET = SMOOTH_HALF_SIZE_OFFSET + 2 * Integer.BYTES;

    /** Where the kind of light is in the smoothing passes' push constants. */
    private static final int SMOOTH_MODE_OFFSET = SMOOTH_PASS_OFFSET + Integer.BYTES;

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

    private final DescriptorSets sets = new DescriptorSets();

    /** The passes, which share the trace pass's layout, so their sets are bound once. */
    private final ComputePass tracePass = new ComputePass();

    private final ComputePass temporalPass = new ComputePass();

    private final ComputePass atrousPass = new ComputePass();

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

    /** The camera the history was drawn with. */
    private final CameraHistory cameraHistory = new CameraHistory();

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
        for (int i = 0; i < BINDINGS; ++i) {
            sets.binding(i, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, VK_SHADER_STAGE_COMPUTE_BIT);
        }
        sets.binding(BINDING_CACHE, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK_SHADER_STAGE_COMPUTE_BIT)
                .create(state);
        for (int frame = 0; frame < GraphicsManager.MAX_FRAMES_IN_FLIGHT; ++frame) {
            sets.write(state, frame, BINDING_CACHE, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, cacheTable);
        }
        tracePass.create(
                state,
                traceShader,
                PUSH_CONSTANTS_SIZE,
                lightSetLayout,
                state.bindlessTextures.getDescriptorSetLayout(),
                state.occupancy.getSetLayout(),
                state.environment.getSetLayout(),
                state.fogVolume.getReadSetLayout(),
                sets.getLayout());
        temporalPass.createSharing(state, temporalShader, tracePass);
        atrousPass.createSharing(state, atrousShader, tracePass);
    }

    /**
     * Make an image for the passes.
     *
     * @param state The Vulkan state.
     * @param format The format.
     * @return The image, in the undefined layout.
     */
    private Image createImage(@NonNull VulkanState state, int format) {
        final StorageImage.Made made =
                StorageImage.create2d(
                        state,
                        format,
                        imageWidth,
                        imageHeight,
                        1,
                        VK_IMAGE_USAGE_STORAGE_BIT,
                        false);
        return new Image(
                made.image(),
                made.allocation(),
                StorageImage.view(state, made.image(), VK_IMAGE_VIEW_TYPE_2D, format));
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
        cameraHistory.forget();
        log.debug("Ultra {} light images at {} x {}", kind, width, height);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes =
                    VkWriteDescriptorSet.calloc(
                            GraphicsManager.MAX_FRAMES_IN_FLIGHT * BINDINGS, stack);
            for (int frame = 0; frame < GraphicsManager.MAX_FRAMES_IN_FLIGHT; ++frame) {
                final int previous =
                        (frame + GraphicsManager.MAX_FRAMES_IN_FLIGHT - 1)
                                % GraphicsManager.MAX_FRAMES_IN_FLIGHT;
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
                            .dstSet(sets.get(frame))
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
        final boolean readHistory = cameraHistory.begin(scene, width, height);

        // Last frame's passes wrote the history this frame reads, and read what it writes
        computeToCompute(commandBuffer);

        System.arraycopy(lightSets, 0, boundSets, 0, 5);
        boundSets[5] = sets.get(state.frameIndex);
        tracePass.bindSets(commandBuffer, 0, boundSets);
        final int groupsX = (halfWidth + GROUP - 1) / GROUP;
        final int groupsY = (halfHeight + GROUP - 1) / GROUP;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);

            // Trace
            UltraLighting.putGeometry(state, topLevel, constants);
            constants.putInt(TRACE_SIZE_OFFSET, width);
            constants.putInt(TRACE_SIZE_OFFSET + Integer.BYTES, height);
            constants.putInt(TRACE_HALF_SIZE_OFFSET, halfWidth);
            constants.putInt(TRACE_HALF_SIZE_OFFSET + Integer.BYTES, halfHeight);
            constants.putFloat(TRACE_SUN_RADIUS_OFFSET, UltraLighting.SUN_RADIUS);
            // Lights lit what rays hit only through the light tree
            constants.putInt(TRACE_LIGHT_TREE_BUILT_OFFSET, frameData.lightTreeRoot != -1 ? 1 : 0);
            constants.putInt(TRACE_LIGHT_ROOT_OFFSET, frameData.lightTreeRoot);
            constants.putInt(TRACE_CACHE_ENABLED_OFFSET, useCache ? 1 : 0);
            tracePass.bind(commandBuffer);
            tracePass.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
            computeToCompute(commandBuffer);
            mark(commandBuffer, state, kind.traceTiming);

            // Blend over time
            Commands.cleared(constants);
            cameraHistory.putReprojection(constants, TEMPORAL_REPROJECTION_OFFSET);
            constants.putInt(TEMPORAL_SIZE_OFFSET, width);
            constants.putInt(TEMPORAL_SIZE_OFFSET + Integer.BYTES, height);
            constants.putInt(TEMPORAL_HALF_SIZE_OFFSET, halfWidth);
            constants.putInt(TEMPORAL_HALF_SIZE_OFFSET + Integer.BYTES, halfHeight);
            constants.putInt(
                    TEMPORAL_PREVIOUS_DEPTH_OFFSET, previousData.gBuffer.depth().bindlessIndex);
            constants.putInt(
                    TEMPORAL_MOTION_OFFSET,
                    frameData.gBuffer.textures()[GBuffer.MOTION].bindlessIndex);
            constants.putInt(
                    TEMPORAL_FLAGS_OFFSET,
                    (readHistory ? FLAG_HISTORY : 0)
                            | (GraphicsManager.getSettings().motionVectors ? FLAG_MOTION : 0));
            constants.putInt(TEMPORAL_MODE_OFFSET, kind.mode);
            temporalPass.bind(commandBuffer);
            temporalPass.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
            computeToCompute(commandBuffer);
            mark(commandBuffer, state, kind.temporalTiming);

            // Smooth
            atrousPass.bind(commandBuffer);
            for (int pass = 0; pass < ATROUS_PASSES; ++pass) {
                constants.putInt(SMOOTH_SIZE_OFFSET, width);
                constants.putInt(SMOOTH_SIZE_OFFSET + Integer.BYTES, height);
                constants.putInt(SMOOTH_HALF_SIZE_OFFSET, halfWidth);
                constants.putInt(SMOOTH_HALF_SIZE_OFFSET + Integer.BYTES, halfHeight);
                constants.putInt(SMOOTH_PASS_OFFSET, pass);
                constants.putInt(SMOOTH_MODE_OFFSET, kind.mode);
                atrousPass.push(commandBuffer, constants);
                vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);
                computeToCompute(commandBuffer);
            }
            mark(commandBuffer, state, kind.smoothTiming);
        }

        cameraHistory.keep();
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
        cameraHistory.forget();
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
        temporalPass.destroy(state);
        atrousPass.destroy(state);
        tracePass.destroy(state);
        sets.destroy(state);
    }
}
