package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.InstanceTable;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3dc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Turns every instance into a model matrix on the GPU, relative to the camera. Each slot of the
 * persistent {@link InstanceTable} gets its matrix at the same index of this frame's matrix buffer,
 * which the culling, scene, shadow and debug stages read. Where it was last frame, from the table's
 * motion history and relative to this frame's camera, goes at the same index of the previous matrix
 * buffer, for the scene's motion vectors.
 */
@Slf4j
public class InstanceTransform implements RenderStage {

    /** The shader to run. */
    @NonNull private final ShaderVulkan shader;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /**
     * Set up the stage.
     *
     * @param shader The instance transform compute shader.
     */
    public InstanceTransform(@NonNull ShaderVulkan shader) {
        this.shader = shader;
        pipelineLayout = VK_NULL_HANDLE;
        pipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing instance transforms");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(ShaderBindings.Instances.PUSH_CONSTANTS_SIZE);
            // No descriptor sets, the buffers are all passed by device address
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);

            VkComputePipelineCreateInfo.Buffer pipelineInfos =
                    VkComputePipelineCreateInfo.calloc(1, stack);
            pipelineInfos
                    .get(0)
                    .sType$Default()
                    .stage(shader.shaderStages.get(0))
                    .layout(pipelineLayout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, pipelineInfos, null, longOutput));
            pipeline = longOutput.get(0);
        }
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final int count = frameData.instanceCount;
        if (count == 0) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final Vector3dc camera = scene.getCamera().getPosition();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            ByteBuffer constants = stack.calloc(ShaderBindings.Instances.PUSH_CONSTANTS_SIZE);
            constants.putLong(
                    ShaderBindings.Instances.PUSH_CONSTANT_TABLE_OFFSET,
                    state.instances.getInstances().getBuffer().deviceAddress);
            constants.putLong(
                    ShaderBindings.Instances.PUSH_CONSTANT_MATRICES_OFFSET,
                    frameData.sceneModelMatrices.deviceAddress);
            constants.putLong(
                    ShaderBindings.Instances.PUSH_CONSTANT_PREVIOUS_MATRICES_OFFSET,
                    frameData.scenePreviousMatrices.deviceAddress);
            constants.putLong(
                    ShaderBindings.Instances.PUSH_CONSTANT_MOTION_OFFSET,
                    state.instances.getMotion().getBuffer().deviceAddress);
            final int high = ShaderBindings.Instances.PUSH_CONSTANT_CAMERA_HIGH_OFFSET;
            constants.putFloat(high, InstanceTable.high(camera.x()));
            constants.putFloat(high + Float.BYTES, InstanceTable.high(camera.y()));
            constants.putFloat(high + 2 * Float.BYTES, InstanceTable.high(camera.z()));
            final int low = ShaderBindings.Instances.PUSH_CONSTANT_CAMERA_LOW_OFFSET;
            constants.putFloat(low, InstanceTable.low(camera.x()));
            constants.putFloat(low + Float.BYTES, InstanceTable.low(camera.y()));
            constants.putFloat(low + 2 * Float.BYTES, InstanceTable.low(camera.z()));
            constants.putInt(ShaderBindings.Instances.PUSH_CONSTANT_COUNT_OFFSET, count);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
            // Last frame's dispatch wrote the motion history this one reads and rewrites
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            final int groups =
                    (count + ShaderBindings.Instances.WORKGROUP_SIZE - 1)
                            / ShaderBindings.Instances.WORKGROUP_SIZE;
            vkCmdDispatch(commandBuffer, groups, 1, 1);

            // The culling pass and the scene, shadow and debug stages read the matrices
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        }
    }
}
