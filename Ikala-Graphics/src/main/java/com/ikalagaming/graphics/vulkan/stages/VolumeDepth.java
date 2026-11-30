package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.graph.VolumeMath;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VolumeBricks;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Writes the depth of the first solid face the frame's volume bricks show at each pixel into the
 * scene's depth, depth tested against the opaque scene, see {@code volume_depth.frag}: TAA then
 * follows the blocks the bricks stand in for, and translucent surfaces behind them are hidden. Also
 * fills each pixel's nearest solid face's distance, which {@link VolumeSplat} and {@link
 * VolumeColor} stop at, so a brick behind another's solid face adds nothing.
 *
 * <p>Runs before the transparency stages. Its sets are the light stage's (set 0), the bindless
 * textures (set 1), the scene stage's (set 2) and the bricks (set 3).
 */
@Slf4j
public class VolumeDepth implements RenderStage {

    /** Where the hit buffer's address is in the push constants, after the draw list's. */
    private static final int HITS_OFFSET = Long.BYTES;

    /** Where the hit buffer's width is in the push constants. */
    private static final int HIT_WIDTH_OFFSET = HITS_OFFSET + Long.BYTES;

    /** Where the frame number is in the push constants. */
    private static final int FRAME_OFFSET = HIT_WIDTH_OFFSET + Integer.BYTES;

    /** Where the hand over's start and length are in the push constants. */
    private static final int FADE_OFFSET = FRAME_OFFSET + Integer.BYTES;

    /** Where the drawn area's height is in the push constants. */
    private static final int SCREEN_HEIGHT_OFFSET = FADE_OFFSET + 2 * Float.BYTES;

    /** The size of the push constants. */
    private static final int CONSTANTS_SIZE = SCREEN_HEIGHT_OFFSET + Float.BYTES;

    /** What the hits are cleared to: the largest float's bits, for no solid face. */
    private static final int NO_HIT = Float.floatToRawIntBits(Float.MAX_VALUE);

    /** The shaders. */
    @NonNull private final ShaderVulkan shader;

    /** The scene stage, whose descriptor sets hold the matrices. */
    @NonNull private final SceneRender sceneRender;

    /** The light stage, whose descriptor sets hold the view. */
    @NonNull private final LightRender lightRender;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /**
     * Set up the stage.
     *
     * @param shader The vertex and fragment shaders.
     * @param sceneRender The scene stage, whose descriptor sets this reads.
     * @param lightRender The light stage, whose descriptor sets this reads.
     */
    public VolumeDepth(
            @NonNull ShaderVulkan shader,
            @NonNull SceneRender sceneRender,
            @NonNull LightRender lightRender) {
        this.shader = shader;
        this.sceneRender = sceneRender;
        this.lightRender = lightRender;
        pipelineLayout = VK_NULL_HANDLE;
        pipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing volume depth");
        pipelineLayout =
                VolumeColor.createLayout(
                        state,
                        CONSTANTS_SIZE,
                        lightRender.getDescriptorSetLayout(),
                        state.bindlessTextures.getDescriptorSetLayout(),
                        sceneRender.getDescriptorSetLayout(),
                        state.volumeBricks.getSetLayout());
        pipeline = createPipeline(state);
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
        final VolumeBricks bricks = state.volumeBricks;
        final int count = bricks.drawCount(state.frameIndex);
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        if (scene == null || count == 0 || width <= 0 || height <= 0) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final SharedBuffer hits = bricks.hits(state.frameIndex, state, (long) width * height);
        final long depthImage = frameData.gBuffer.depth().texture;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // No solid face anywhere yet
            // Barriers by address, so recording makes no wrapper objects
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                    VK_PIPELINE_STAGE_2_CLEAR_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT);
            vkCmdFillBuffer(
                    commandBuffer, hits.buffer, 0, (long) width * height * Integer.BYTES, NO_HIT);
            final long memory = stack.ncalloc(VkMemoryBarrier2.ALIGNOF, 1, VkMemoryBarrier2.SIZEOF);
            memoryBarrier(
                    memory,
                    VK_PIPELINE_STAGE_2_CLEAR_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            // The depth, read only since the light stage, is written again
            final long image = Commands.imageBarriers(stack, 1);
            SceneRender.imageBarrier(
                    image,
                    depthImage,
                    VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT
                            | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT,
                    VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                            | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL,
                    VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
            bothBarriers(commandBuffer, memory, image, stack);

            VkRenderingAttachmentInfo depthAttachment =
                    VkRenderingAttachmentInfo.calloc(stack)
                            .sType$Default()
                            .imageView(frameData.gBuffer.depth().view)
                            .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL)
                            .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                            .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                            .layerCount(1)
                            .pDepthAttachment(depthAttachment);
            vkCmdBeginRendering(commandBuffer, renderingInfo);
            TranslucentRender.setViewport(commandBuffer, width, height, stack);
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            KEPT_SETS[0] = lightRender.getDescriptorSet(state.frameIndex);
            KEPT_SETS[1] = state.bindlessTextures.getDescriptorSet();
            KEPT_SETS[2] = sceneRender.getDescriptorSet(state.frameIndex);
            KEPT_SETS[3] = bricks.getSet();
            Commands.bindDescriptorSets(
                    commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, KEPT_SETS);
            final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS);
            constants.putLong(0, bricks.drawList(state.frameIndex));
            constants.putLong(HITS_OFFSET, hits.deviceAddress);
            constants.putInt(HIT_WIDTH_OFFSET, width);
            constants.putInt(FRAME_OFFSET, (int) state.frameNumber);
            constants.putFloat(
                    FADE_OFFSET,
                    VolumeMath.fadeStart(GraphicsManager.getSettings().volumeDistance));
            constants.putFloat(FADE_OFFSET + Float.BYTES, (float) VolumeMath.FADE_LENGTH);
            constants.putFloat(SCREEN_HEIGHT_OFFSET, height);
            vkCmdPushConstants(
                    commandBuffer,
                    pipelineLayout,
                    VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
                    0,
                    constants);
            vkCmdDraw(commandBuffer, VolumeColor.BOX_VERTICES, count, 0, 0);
            vkCmdEndRendering(commandBuffer);

            // Read only again for the stages after, and the hits for the splat and color passes
            memoryBarrier(
                    memory,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
            SceneRender.imageBarrier(
                    image,
                    depthImage,
                    VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT
                            | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT,
                    VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
            bothBarriers(commandBuffer, memory, image, stack);
        }
    }

    /**
     * Fill in a memory barrier by address.
     *
     * @param barrier Its address.
     * @param srcStage The stages to wait for.
     * @param srcAccess The writes to make available.
     * @param dstStage The stages that wait.
     * @param dstAccess The accesses to make them visible to.
     */
    private static void memoryBarrier(
            long barrier, long srcStage, long srcAccess, long dstStage, long dstAccess) {
        VkMemoryBarrier2.nsType(barrier, VK_STRUCTURE_TYPE_MEMORY_BARRIER_2);
        VkMemoryBarrier2.nsrcStageMask(barrier, srcStage);
        VkMemoryBarrier2.nsrcAccessMask(barrier, srcAccess);
        VkMemoryBarrier2.ndstStageMask(barrier, dstStage);
        VkMemoryBarrier2.ndstAccessMask(barrier, dstAccess);
    }

    /**
     * Record one memory barrier and one image barrier, both written by address.
     *
     * @param commandBuffer The command buffer.
     * @param memory The memory barrier's address.
     * @param image The image barrier's address.
     * @param stack The stack.
     */
    private static void bothBarriers(
            @NonNull VkCommandBuffer commandBuffer, long memory, long image, MemoryStack stack) {
        final long dependency = stack.ncalloc(VkDependencyInfo.ALIGNOF, 1, VkDependencyInfo.SIZEOF);
        VkDependencyInfo.nsType(dependency, VK_STRUCTURE_TYPE_DEPENDENCY_INFO);
        VkDependencyInfo.nmemoryBarrierCount(dependency, 1);
        org.lwjgl.system.MemoryUtil.memPutAddress(
                dependency + VkDependencyInfo.PMEMORYBARRIERS, memory);
        VkDependencyInfo.nimageMemoryBarrierCount(dependency, 1);
        org.lwjgl.system.MemoryUtil.memPutAddress(
                dependency + VkDependencyInfo.PIMAGEMEMORYBARRIERS, image);
        nvkCmdPipelineBarrier2(commandBuffer, dependency);
    }

    /**
     * Create the pipeline: bricks' boxes from the front, no vertex input, depth tested and written
     * with the depth the shader finds, no color.
     *
     * @param state The Vulkan state.
     * @return The VkPipeline.
     */
    private long createPipeline(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPipelineVertexInputStateCreateInfo vertexInputState =
                    VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            VkPipelineInputAssemblyStateCreateInfo inputAssemblyState =
                    VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
            VkPipelineViewportStateCreateInfo viewportState =
                    VkPipelineViewportStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .viewportCount(1)
                            .scissorCount(1);
            VkPipelineDynamicStateCreateInfo dynamicState =
                    VkPipelineDynamicStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .pDynamicStates(
                                    stack.ints(
                                            VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkPipelineDepthStencilStateCreateInfo depthStencilState =
                    VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .depthTestEnable(true)
                            .depthWriteEnable(true)
                            .depthCompareOp(VK_COMPARE_OP_LESS);
            VkPipelineRenderingCreateInfo renderingCreateInfo =
                    VkPipelineRenderingCreateInfo.calloc(stack)
                            .sType$Default()
                            .depthAttachmentFormat(PipelineManagerVulkan.DEPTH_FORMAT);
            VkPipelineColorBlendStateCreateInfo colorBlendState =
                    VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default();
            // Only the front of each box, so each pixel walks it once, and the depth test can drop
            // boxes hidden before the shader runs: bricks are never around the camera
            VkPipelineRasterizationStateCreateInfo rasterizationState =
                    VkPipelineRasterizationStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .polygonMode(VK_POLYGON_MODE_FILL)
                            .cullMode(VK_CULL_MODE_BACK_BIT)
                            .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                            .lineWidth(1.0f);
            VkPipelineMultisampleStateCreateInfo multisampleState =
                    VkPipelineMultisampleStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
            VkGraphicsPipelineCreateInfo.Buffer pipelineCreateInfos =
                    VkGraphicsPipelineCreateInfo.calloc(1, stack);
            pipelineCreateInfos
                    .get(0)
                    .sType$Default()
                    .pNext(renderingCreateInfo)
                    .stageCount(shader.shaderModules.length)
                    .pStages(shader.shaderStages)
                    .pVertexInputState(vertexInputState)
                    .pInputAssemblyState(inputAssemblyState)
                    .pViewportState(viewportState)
                    .pRasterizationState(rasterizationState)
                    .pMultisampleState(multisampleState)
                    .pDepthStencilState(depthStencilState)
                    .pColorBlendState(colorBlendState)
                    .pDynamicState(dynamicState)
                    .layout(pipelineLayout)
                    .renderPass(VK_NULL_HANDLE);
            checkError(
                    vkCreateGraphicsPipelines(
                            state.device.logical,
                            VK_NULL_HANDLE,
                            pipelineCreateInfos,
                            null,
                            longOutput));
            return longOutput.get(0);
        }
    }

    /** Kept descriptor sets, filled each frame; only read while recording. */
    private static final long[] KEPT_SETS = new long[4];

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS = Commands.keptBuffer(CONSTANTS_SIZE);
}
