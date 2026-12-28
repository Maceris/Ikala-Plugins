package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.*;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;

/**
 * Runs the animation compute shader, which applies each pose's animation frame to the mesh vertices
 * and writes the results to the mesh's animation target buffer. Entities on the same frame of the
 * same animation share a pose, so each pose is only skinned once. The scene and shadow stages draw
 * animated models from those buffers.
 */
@Slf4j
public class AnimationRender implements RenderStage {

    /** Floats per vertex in the mesh and animation target buffers. */
    private static final int VERTEX_SIZE_IN_FLOATS = 14;

    /**
     * Make sure each mesh's animation target buffer can hold a copy of the vertices for every pose,
     * growing the capacity by doubling like the OpenGL backend.
     *
     * @param state The Vulkan state.
     * @param model The model.
     * @param poseCount The number of distinct poses the model's entities are in.
     */
    private static void updateInstancedStorage(
            @NonNull VulkanState state, @NonNull Model model, int poseCount) {
        int poseCap = model.getMaxAnimatedBufferCapacity();
        if (poseCount <= poseCap) {
            return;
        }
        if (poseCap < 4) {
            poseCap = 4;
        }
        while (poseCount >= poseCap) {
            poseCap *= 2;
        }
        model.setMaxAnimatedBufferCapacity(poseCap);

        // The old buffers are freed once frames in flight are done with them
        for (MeshData meshData : model.getMeshDataList()) {
            var targetBuffer = meshData.getAnimationTargetBuffer();
            targetBuffer.ensureFits(
                    (long) poseCap
                            * meshData.getVertexCount()
                            * VERTEX_SIZE_IN_FLOATS
                            * Float.BYTES,
                    state);
        }
    }

    /** The shader to use for rendering. */
    @NonNull private ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the animation render stage.
     *
     * @param shader The shader to use for rendering.
     */
    public AnimationRender(final @NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    @Override
    public void initialize(@NonNull VulkanState vulkanState) {
        log.debug("Initializing animation render");
        // No descriptor sets, the buffers are all passed by device address
        compute.create(vulkanState, shader, ShaderBindings.Animation.PUSH_CONSTANTS_SIZE);
    }

    @Override
    public void cleanup(@NonNull VulkanState vulkanState) {
        compute.destroy(vulkanState);
    }

    /**
     * Compute animation transformations for all animated models in the scene.
     *
     * @param scene The scene we are rendering.
     */
    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState vulkanState,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer =
                vulkanState.commandBuffersGraphics[vulkanState.frameIndex];
        final PerFrameData frameData = vulkanState.perFrameData[vulkanState.frameIndex];

        // The model matrix stage already grouped the entities into poses and wrote the offsets
        boolean anyAnimated = false;
        for (var entry : frameData.modelDrawInfo.entrySet()) {
            if (entry.getKey().isAnimated()) {
                updateInstancedStorage(vulkanState, entry.getKey(), entry.getValue().poseCount());
                anyAnimated = true;
            }
        }
        if (!anyAnimated) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // An earlier frame may still be drawing from the animation targets
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);

            compute.bind(commandBuffer);

            ByteBuffer pushConstants = stack.calloc(ShaderBindings.Animation.PUSH_CONSTANTS_SIZE);
            pushConstants.putLong(
                    ShaderBindings.Animation.PUSH_CONSTANT_ANIMATION_OFFSETS_OFFSET,
                    frameData.animationOffsets.deviceAddress);

            for (var entry : frameData.modelDrawInfo.entrySet()) {
                final Model model = entry.getKey();
                if (!model.isAnimated()) {
                    continue;
                }
                final PerFrameData.ModelDrawInfo info = entry.getValue();
                pushConstants.putLong(
                        ShaderBindings.Animation.PUSH_CONSTANT_ANIMATION_DATA_OFFSET,
                        model.getAnimationBuffer().deviceAddress);
                pushConstants.putInt(
                        ShaderBindings.Animation.PUSH_CONSTANT_FIRST_POSE_OFFSET, info.firstPose());

                for (MeshData meshData : model.getMeshDataList()) {
                    final MeshRegistry.Location location =
                            vulkanState.geometry.getRegistry().locate(meshData.getMesh());
                    if (location == null) {
                        // Not uploaded yet, and its draws draw nothing until it is
                        continue;
                    }
                    final int vertexCount = meshData.getVertexCount();
                    pushConstants.putLong(
                            ShaderBindings.Animation.PUSH_CONSTANT_MODEL_DATA_OFFSET,
                            vulkanState.geometry.vertexAddress(location));
                    pushConstants.putLong(
                            ShaderBindings.Animation.PUSH_CONSTANT_BONE_WEIGHTS_OFFSET,
                            meshData.getBoneWeightBuffer().deviceAddress);
                    pushConstants.putLong(
                            ShaderBindings.Animation.PUSH_CONSTANT_ANIMATION_TARGET_OFFSET,
                            meshData.getAnimationTargetBuffer().deviceAddress);
                    pushConstants.putInt(
                            ShaderBindings.Animation.PUSH_CONSTANT_VERTEX_COUNT_OFFSET,
                            vertexCount);
                    compute.push(commandBuffer, pushConstants);

                    final int workgroups =
                            (vertexCount + ShaderBindings.Animation.WORKGROUP_SIZE - 1)
                                    / ShaderBindings.Animation.WORKGROUP_SIZE;
                    vkCmdDispatch(commandBuffer, workgroups, info.poseCount(), 1);
                }
            }

            // The scene and shadow stages read the results as vertices
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT,
                    VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT);
        }
    }
}
