package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.ExposureMath;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

/**
 * Automatic exposure, for the tone map stage: meters the scene color before tone mapping and adapts
 * to it over time, see {@code auto_exposure.comp} and {@link ExposureMath}. The exposure stays on
 * the GPU, in a small state buffer the tone map reads by its address; it is host visible so the
 * debug window can show it, and so the pre-exposure can follow what was adapted to, a frame or two
 * late, see {@link #nextPreExposure}.
 */
public class AutoExposure {

    /** The size of the histogram, a uint a bin. */
    private static final int HISTOGRAM_SIZE = ExposureMath.HISTOGRAM_BINS * Integer.BYTES;

    /** The size of the state: adapted, exposure, valid, target. */
    private static final int STATE_SIZE = 4 * Float.BYTES;

    /** Where the exposure is in the state. */
    private static final int STATE_EXPOSURE_OFFSET = Float.BYTES;

    /** Where whether the state is valid is in it. */
    private static final int STATE_VALID_OFFSET = 2 * Float.BYTES;

    /** Where this frame's target is in the state. */
    private static final int STATE_TARGET_OFFSET = 3 * Float.BYTES;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** The longest frame adapted over, so a stall doesn't jump the exposure. */
    private static final double MAX_FRAME_SECONDS = 0.1;

    /** The shader. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** The histogram, device local, cleared by the adapt pass. */
    private SharedBuffer histogram;

    /** The adapted state, host visible. */
    private SharedBuffer exposureState;

    /** When the last frame metered, from {@link System#nanoTime()}, or 0 for none yet. */
    private long lastNanos;

    /** How long the last frame metered took, in seconds. */
    private double lastSeconds;

    /**
     * Set up the helper.
     *
     * @param shader The auto exposure compute shader.
     */
    public AutoExposure(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    /**
     * Make the pipeline and buffers.
     *
     * @param state The Vulkan state.
     */
    public void initialize(@NonNull VulkanState state) {
        compute.create(
                state,
                shader,
                ShaderBindings.AutoExposure.PUSH_CONSTANTS_SIZE,
                state.bindlessTextures.getDescriptorSetLayout());
        histogram =
                SharedBuffer.allocateDeviceLocal(
                        HISTOGRAM_SIZE, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        exposureState =
                SharedBuffer.allocate(STATE_SIZE, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        MemoryUtil.memSet(exposureState.allocationInfo.pMappedData(), 0, STATE_SIZE);
        state.immediateCommands.submit(
                state,
                commandBuffer ->
                        vkCmdFillBuffer(commandBuffer, histogram.buffer, 0, HISTOGRAM_SIZE, 0));
    }

    /**
     * Free the pipeline and buffers. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
        SharedBuffer.free(histogram, state);
        SharedBuffer.free(exposureState, state);
    }

    /**
     * The state buffer's address, for the tone map to read the exposure from.
     *
     * @return The device address.
     */
    public long getStateAddress() {
        return exposureState.deviceAddress;
    }

    /**
     * The exposure last worked out, for the debug window.
     *
     * @return The exposure, before compensation, or NaN before any.
     */
    public float getExposure() {
        final long base = exposureState.allocationInfo.pMappedData();
        return MemoryUtil.memGetInt(base + STATE_VALID_OFFSET) != 0
                ? MemoryUtil.memGetFloat(base + STATE_EXPOSURE_OFFSET)
                : Float.NaN;
    }

    /**
     * The pre-exposure for the next frame: following what the eye adapted to, no faster than {@link
     * ExposureMath#PRE_EXPOSURE_STOPS_PER_SECOND}, or at once when there was none.
     *
     * @param current The automatic pre-exposure now, or NaN for none.
     * @param directionalLux The scene's directional light, in lux, 0 for none.
     * @return The pre-exposure, or NaN until something was adapted to.
     */
    public float nextPreExposure(float current, float directionalLux) {
        final long base = exposureState.allocationInfo.pMappedData();
        if (MemoryUtil.memGetInt(base + STATE_VALID_OFFSET) == 0) {
            return Float.NaN;
        }
        final float wanted = ExposureMath.preExposure(MemoryUtil.memGetFloat(base), directionalLux);
        return ExposureMath.followPreExposure(current, wanted, lastSeconds);
    }

    /**
     * The average log2 luminance metered last, for the debug window.
     *
     * @return The log2 luminance, in cd/m^2, or NaN before any.
     */
    public float getMetered() {
        final long base = exposureState.allocationInfo.pMappedData();
        return MemoryUtil.memGetInt(base + STATE_VALID_OFFSET) != 0
                ? MemoryUtil.memGetFloat(base + STATE_TARGET_OFFSET)
                : Float.NaN;
    }

    /**
     * Forget what was adapted to, while automatic exposure is off, so it starts at once from the
     * scene when it is turned on.
     */
    public void reset() {
        MemoryUtil.memPutInt(exposureState.allocationInfo.pMappedData() + STATE_VALID_OFFSET, 0);
        lastNanos = 0;
    }

    /**
     * Meter the scene color and adapt to it. The color must be readable by compute shaders.
     *
     * @param commandBuffer The command buffer, outside a render pass.
     * @param state The Vulkan state.
     * @param source The scene color.
     * @param width Its width to meter.
     * @param height Its height to meter.
     * @param preExposure What every light was multiplied by this frame.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull TextureInfoVulkan source,
            int width,
            int height,
            float preExposure) {
        final long now = System.nanoTime();
        final double seconds =
                lastNanos == 0
                        ? 0
                        : Math.min((now - lastNanos) / NANOS_PER_SECOND, MAX_FRAME_SECONDS);
        lastNanos = now;
        lastSeconds = seconds;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Last frame's tone map read the state, and its adapt pass cleared the histogram
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            compute.bind(commandBuffer);
            compute.bindSets(commandBuffer, 0, state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.AutoExposure.PUSH_CONSTANTS_SIZE);
            constants.putLong(
                    ShaderBindings.AutoExposure.HISTOGRAM_OFFSET, histogram.deviceAddress);
            constants.putLong(
                    ShaderBindings.AutoExposure.STATE_OFFSET, exposureState.deviceAddress);
            constants.putInt(
                    ShaderBindings.AutoExposure.SCENE_COLOR_INDEX_OFFSET, source.bindlessIndex);
            constants.putInt(ShaderBindings.AutoExposure.WIDTH_OFFSET, width);
            constants.putInt(ShaderBindings.AutoExposure.HEIGHT_OFFSET, height);
            constants.putFloat(ShaderBindings.AutoExposure.DELTA_SECONDS_OFFSET, (float) seconds);
            constants.putFloat(ShaderBindings.AutoExposure.SPEED_UP_OFFSET, ExposureMath.SPEED_UP);
            constants.putFloat(
                    ShaderBindings.AutoExposure.SPEED_DOWN_OFFSET, ExposureMath.SPEED_DOWN);
            constants.putFloat(ShaderBindings.AutoExposure.PRE_EXPOSURE_OFFSET, preExposure);
            constants.putFloat(
                    ShaderBindings.AutoExposure.FULL_LUMINANCE_OFFSET, ExposureMath.FULL_LUMINANCE);
            constants.putFloat(
                    ShaderBindings.AutoExposure.FULL_EXPOSURE_OFFSET,
                    (float) ExposureMath.exposure(ExposureMath.FULL_LUMINANCE));

            constants.putInt(
                    ShaderBindings.AutoExposure.MODE_OFFSET,
                    ShaderBindings.AutoExposure.MODE_HISTOGRAM);
            compute.push(commandBuffer, constants);
            final int group = ShaderBindings.AutoExposure.WORKGROUP_SIZE;
            vkCmdDispatch(
                    commandBuffer, (width + group - 1) / group, (height + group - 1) / group, 1);
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);

            constants.putInt(
                    ShaderBindings.AutoExposure.MODE_OFFSET,
                    ShaderBindings.AutoExposure.MODE_ADAPT);
            compute.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, 1, 1, 1);
            // The tone map reads the exposure
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_2_HOST_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_HOST_READ_BIT);
        }
    }
}
