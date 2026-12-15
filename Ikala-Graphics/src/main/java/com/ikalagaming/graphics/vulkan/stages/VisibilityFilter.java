package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsSettings;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.FullScreenPass;
import com.ikalagaming.graphics.vulkan.GBuffer;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.QuadMesh;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Smooths the share of the sampled lights' light that gets through, which the light stage leaves
 * out when {@link GraphicsSettings#visibilitySampling} and {@link
 * GraphicsSettings#visibilityFilter} are on (see {@link PerFrameData#visibilityInput}), and adds
 * that light back to the scene color.
 *
 * <ol>
 *   <li>A temporal pass blends each pixel's share into its history from the frames before, see
 *       {@code visibility_temporal.frag}, into {@link PerFrameData#visibilityHistory}, which the
 *       next frame reads.
 *   <li>Edge-avoiding spatial passes, taps 1, 2, 4 and 8 pixels apart, smooth it across the screen
 *       by how noisy it still is, see {@code visibility_atrous.frag}. The last multiplies the
 *       sampled light by it and adds that to the scene color.
 * </ol>
 *
 * <p>Separating the light from its share means the filter only blurs the share, which changes
 * slowly across a surface, and never the surface's texture or the light's falloff.
 *
 * <p>History starts over when there is none to read: the first frame, after the screen is resized,
 * after the filter is turned back on, when the camera jumps, or for another view.
 */
@Slf4j
public class VisibilityFilter implements RenderStage {

    /** How far the camera may move in a frame, in meters, before the history starts over. */
    private static final double MAX_CAMERA_MOVE = 2;

    /** The spatial passes' tap spacing, in pixels, in order. */
    private static final int[] STEPS = {1, 2, 4, 8};

    /** The temporal pass's shaders. */
    @NonNull private final ShaderVulkan temporalShader;

    /** The spatial passes' shaders. */
    @NonNull private final ShaderVulkan atrousShader;

    /** A mesh for rendering onto. */
    @NonNull private final QuadMesh quadMesh;

    /** VkPipelineLayout for the temporal pass, VK_NULL_HANDLE if not set up. */
    private long temporalLayout;

    /** VkPipelineLayout for the spatial passes, VK_NULL_HANDLE if not set up. */
    private long atrousLayout;

    /** VkPipeline for the temporal pass, writing why the history started over too. */
    private long temporalPipeline;

    /**
     * VkPipeline for the temporal pass into the history alone, when the history view is off. A
     * missing attachment needs the pipeline made without it, unless the device enables
     * dynamicRenderingUnusedAttachments.
     */
    private long temporalHistoryPipeline;

    /** VkPipeline for the spatial passes into the filter targets. */
    private long atrousPipeline;

    /** VkPipeline for the last spatial pass, which adds onto the scene color. */
    private long compositePipeline;

    /** Last frame's projection, without jitter. */
    private final Matrix4f previousProjection = new Matrix4f();

    /** Last frame's view matrix. */
    private final Matrix4f previousView = new Matrix4f();

    /** Where the camera was last frame. */
    private final Vector3d previousCamera = new Vector3d();

    /** The camera's position this frame, kept. Render thread. */
    private final Vector3d cameraScratch = new Vector3d();

    /** How far the camera moved since last frame, worked out each frame. */
    private final Vector3d cameraMove = new Vector3d();

    /** The reprojection matrix, worked out each frame, see {@link TaaMath#reprojection}. */
    private final Matrix4d reprojection = new Matrix4d();

    /** A matrix the reprojection is worked out in. */
    private final Matrix4d reprojectionTemp = new Matrix4d();

    /** The reprojection matrix in floats, for the push constants. */
    private final Matrix4f reprojectionFloat = new Matrix4f();

    /** Whether last frame wrote a history this one can read. */
    private boolean historyValid;

    /** The size drawn last frame, in pixels. */
    private int previousWidth;

    private int previousHeight;

    /** The view the history was drawn from, 0 for the world. */
    private int previousViewID;

    /**
     * Set up the stage.
     *
     * @param temporalShader The temporal pass's shaders.
     * @param atrousShader The spatial passes' shaders.
     * @param quadMesh The mesh to draw over the screen.
     */
    public VisibilityFilter(
            @NonNull ShaderVulkan temporalShader,
            @NonNull ShaderVulkan atrousShader,
            @NonNull QuadMesh quadMesh) {
        this.temporalShader = temporalShader;
        this.atrousShader = atrousShader;
        this.quadMesh = quadMesh;
        temporalLayout = VK_NULL_HANDLE;
        atrousLayout = VK_NULL_HANDLE;
        temporalPipeline = VK_NULL_HANDLE;
        temporalHistoryPipeline = VK_NULL_HANDLE;
        atrousPipeline = VK_NULL_HANDLE;
        compositePipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing the visibility filter");
        temporalLayout = createLayout(state, ShaderBindings.VisibilityTemporal.PUSH_CONSTANTS_SIZE);
        atrousLayout = createLayout(state, ShaderBindings.VisibilityAtrous.PUSH_CONSTANTS_SIZE);
        temporalPipeline =
                FullScreenPass.createPipeline(
                        state,
                        temporalShader,
                        temporalLayout,
                        new int[] {
                            PipelineManagerVulkan.VISIBILITY_HISTORY_FORMAT,
                            PipelineManagerVulkan.VISIBILITY_REASON_FORMAT
                        },
                        null);
        temporalHistoryPipeline =
                FullScreenPass.createPipeline(
                        state,
                        temporalShader,
                        temporalLayout,
                        PipelineManagerVulkan.VISIBILITY_HISTORY_FORMAT,
                        null);
        atrousPipeline =
                FullScreenPass.createPipeline(
                        state,
                        atrousShader,
                        atrousLayout,
                        PipelineManagerVulkan.VISIBILITY_FILTER_FORMAT,
                        null);
        compositePipeline =
                FullScreenPass.createPipeline(
                        state,
                        atrousShader,
                        atrousLayout,
                        PipelineManagerVulkan.SCENE_COLOR_FORMAT,
                        new FullScreenPass.Blend(VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE));
    }

    /**
     * A pipeline layout with the bindless textures and fragment push constants.
     *
     * @param state The Vulkan state.
     * @param constantsSize The size of the push constants, in bytes.
     * @return The VkPipelineLayout.
     */
    private static long createLayout(@NonNull VulkanState state, int constantsSize) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(constantsSize);
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(state.bindlessTextures.getDescriptorSetLayout()))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            return longOutput.get(0);
        }
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, temporalPipeline, null);
        temporalPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(state.device.logical, temporalHistoryPipeline, null);
        temporalHistoryPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(state.device.logical, atrousPipeline, null);
        atrousPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(state.device.logical, compositePipeline, null);
        compositePipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, temporalLayout, null);
        temporalLayout = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, atrousLayout, null);
        atrousLayout = VK_NULL_HANDLE;
    }

    /**
     * Whether the light stage leaves the sampled light out for this stage this frame.
     *
     * @param renderConfig What is drawn.
     * @return Whether this stage runs.
     */
    public static boolean splits(RenderConfig renderConfig) {
        final GraphicsSettings settings = GraphicsManager.getSettings();
        return renderConfig != null
                && renderConfig.world()
                && !renderConfig.preview()
                && settings.occupancy
                && settings.visibilitySampling
                && settings.visibilityFilter;
    }

    /**
     * Whether the light stage leaves Ultra quality's traced light out for the filter: in the world,
     * with the filter on. Ultra traces its rays without the occupancy volume or the visibility
     * sampling setting, which only choose how the other qualities' rays go.
     *
     * @param renderConfig What is being drawn.
     * @return True if the traced light is split out.
     */
    public static boolean splitsUltra(RenderConfig renderConfig) {
        return renderConfig != null
                && renderConfig.world()
                && !renderConfig.preview()
                && GraphicsManager.getSettings().visibilityFilter;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        if (scene == null || !frameData.visibilitySplit || width <= 0 || height <= 0) {
            historyValid = false;
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final PerFrameData previousData =
                state.perFrameData[
                        (state.frameIndex + GraphicsManager.MAX_FRAMES_IN_FLIGHT - 1)
                                % GraphicsManager.MAX_FRAMES_IN_FLIGHT];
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
        final GBuffer gBuffer = frameData.gBuffer;
        final boolean showHistory = scene.getDebugVisualizers().isVisibilityHistoryView();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // The light stage wrote the sampled light; this frame slot's history was last read by
            // the next frame, a frame ago
            readAfterWrite(commandBuffer, frameData.visibilityInput);
            Commands.imageBarrier(
                    commandBuffer,
                    frameData.visibilityHistory.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            if (showHistory) {
                // Last read by this frame slot's history view
                Commands.imageBarrier(
                        commandBuffer,
                        frameData.visibilityReason.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                        VK_ACCESS_2_NONE,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_UNDEFINED,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }

            // Temporal, and why the history started over only for the history view
            beginTemporal(commandBuffer, frameData, showHistory, width, height, stack);
            vkCmdBindPipeline(
                    commandBuffer,
                    VK_PIPELINE_BIND_POINT_GRAPHICS,
                    showHistory ? temporalPipeline : temporalHistoryPipeline);
            Commands.bindDescriptorSets(
                    commandBuffer,
                    VK_PIPELINE_BIND_POINT_GRAPHICS,
                    temporalLayout,
                    0,
                    state.bindlessTextures.getDescriptorSet());
            final ByteBuffer temporal = Commands.cleared(KEPT_TEMPORAL);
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
                    .get(
                            ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_REPROJECTION_OFFSET,
                            temporal);
            temporal.putFloat(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_SCREEN_SIZE_OFFSET, width);
            temporal.putFloat(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_SCREEN_SIZE_OFFSET
                            + Float.BYTES,
                    height);
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_INPUT_INDEX_OFFSET,
                    frameData.visibilityInput.bindlessIndex);
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_HISTORY_INDEX_OFFSET,
                    previousData.visibilityHistory.bindlessIndex);
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_DEPTH_INDEX_OFFSET,
                    gBuffer.depth().bindlessIndex);
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_PREVIOUS_DEPTH_INDEX_OFFSET,
                    previousData.gBuffer.depth().bindlessIndex);
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_FLAGS_OFFSET,
                    (readHistory ? ShaderBindings.VisibilityTemporal.FLAG_HISTORY : 0)
                            | (GraphicsManager.getSettings().motionVectors
                                    ? ShaderBindings.VisibilityTemporal.FLAG_MOTION
                                    : 0));
            temporal.putInt(
                    ShaderBindings.VisibilityTemporal.PUSH_CONSTANT_MOTION_INDEX_OFFSET,
                    gBuffer.textures()[GBuffer.MOTION].bindlessIndex);
            vkCmdPushConstants(
                    commandBuffer, temporalLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, temporal);
            FullScreenPass.draw(commandBuffer, quadMesh, width, height, stack);
            vkCmdEndRendering(commandBuffer);
            readAfterWrite(commandBuffer, frameData.visibilityHistory);
            if (showHistory) {
                readAfterWrite(commandBuffer, frameData.visibilityReason);
            }

            // Spatial: history -> ping -> pong -> ping -> scene color
            final boolean showView = scene.getDebugVisualizers().isOccupancyRayView();
            TextureInfoVulkan source = frameData.visibilityHistory;
            for (int pass = 0; pass < STEPS.length; ++pass) {
                final boolean composite = pass == STEPS.length - 1;
                final TextureInfoVulkan target =
                        composite
                                ? frameData.sceneColor
                                : pass % 2 == 0
                                        ? frameData.visibilityPing
                                        : frameData.visibilityPong;
                if (composite) {
                    // The light stage wrote the scene color, which this blends onto
                    Commands.imageBarrier(
                            commandBuffer,
                            target.texture,
                            VK_IMAGE_ASPECT_COLOR_BIT,
                            VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                            VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                            VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                            VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
                                    | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                } else {
                    // Last read by this frame slot's previous filter
                    Commands.imageBarrier(
                            commandBuffer,
                            target.texture,
                            VK_IMAGE_ASPECT_COLOR_BIT,
                            VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                            VK_ACCESS_2_NONE,
                            VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                            VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                            VK_IMAGE_LAYOUT_UNDEFINED,
                            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                }
                beginRendering(commandBuffer, target, composite, width, height, stack);
                vkCmdBindPipeline(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        composite ? compositePipeline : atrousPipeline);
                Commands.bindDescriptorSets(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        atrousLayout,
                        0,
                        state.bindlessTextures.getDescriptorSet());
                final ByteBuffer atrous = Commands.cleared(KEPT_ATROUS);
                scene.getProjection()
                        .getInverseJitteredProjectionMatrix()
                        .get(
                                ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_INV_PROJECTION_OFFSET,
                                atrous);
                atrous.putFloat(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_SCREEN_SIZE_OFFSET, width);
                atrous.putFloat(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_SCREEN_SIZE_OFFSET
                                + Float.BYTES,
                        height);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_INPUT_INDEX_OFFSET,
                        source.bindlessIndex);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_LIGHT_INDEX_OFFSET,
                        frameData.visibilityInput.bindlessIndex);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_DEPTH_INDEX_OFFSET,
                        gBuffer.depth().bindlessIndex);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_NORMAL_INDEX_OFFSET,
                        gBuffer.textures()[GBuffer.NORMAL].bindlessIndex);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_STEP_OFFSET, STEPS[pass]);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_MODE_OFFSET,
                        pass == 0
                                ? ShaderBindings.VisibilityAtrous.MODE_HISTORY
                                : composite
                                        ? ShaderBindings.VisibilityAtrous.MODE_COMPOSITE
                                        : ShaderBindings.VisibilityAtrous.MODE_MIDDLE);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_FLAGS_OFFSET,
                        (showView ? ShaderBindings.VisibilityAtrous.FLAG_VIEW : 0)
                                | (showHistory
                                        ? ShaderBindings.VisibilityAtrous.FLAG_HISTORY_VIEW
                                        : 0));
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_HISTORY_INDEX_OFFSET,
                        frameData.visibilityHistory.bindlessIndex);
                atrous.putInt(
                        ShaderBindings.VisibilityAtrous.PUSH_CONSTANT_REASON_INDEX_OFFSET,
                        frameData.visibilityReason.bindlessIndex);
                vkCmdPushConstants(
                        commandBuffer, atrousLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, atrous);
                FullScreenPass.draw(commandBuffer, quadMesh, width, height, stack);
                vkCmdEndRendering(commandBuffer);
                if (!composite) {
                    readAfterWrite(commandBuffer, target);
                    source = target;
                }
            }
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
     * Wait for a target's drawing to finish before the passes after read it.
     *
     * @param commandBuffer The command buffer.
     * @param target The target just drawn.
     */
    private static void readAfterWrite(
            @NonNull VkCommandBuffer commandBuffer, @NonNull TextureInfoVulkan target) {
        Commands.imageBarrier(
                commandBuffer,
                target.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
    }

    /**
     * Begin the temporal pass, into the history and, for the history view, why it started over.
     *
     * @param commandBuffer The command buffer.
     * @param frameData This frame's data.
     * @param showHistory Whether the history view is on.
     * @param width The width drawn, in pixels.
     * @param height The height drawn, in pixels.
     * @param stack The stack to allocate on.
     */
    private static void beginTemporal(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PerFrameData frameData,
            boolean showHistory,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        VkRenderingAttachmentInfo.Buffer colorAttachments =
                VkRenderingAttachmentInfo.calloc(showHistory ? 2 : 1, stack);
        colorAttachments
                .get(0)
                .sType$Default()
                .imageView(frameData.visibilityHistory.view)
                .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        if (showHistory) {
            colorAttachments
                    .get(1)
                    .sType$Default()
                    .imageView(frameData.visibilityReason.view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        }
        VkRenderingInfo renderingInfo =
                Commands.renderArea(VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                        .layerCount(1)
                        .pColorAttachments(colorAttachments);
        vkCmdBeginRendering(commandBuffer, renderingInfo);
    }

    /**
     * Begin drawing into one color target.
     *
     * @param commandBuffer The command buffer.
     * @param target The target.
     * @param keep Whether to keep and blend onto what is there, rather than replace it.
     * @param width The width drawn, in pixels.
     * @param height The height drawn, in pixels.
     * @param stack The stack to allocate on.
     */
    private static void beginRendering(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull TextureInfoVulkan target,
            boolean keep,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        VkRenderingAttachmentInfo.Buffer colorAttachments =
                VkRenderingAttachmentInfo.calloc(1, stack);
        colorAttachments
                .get(0)
                .sType$Default()
                .imageView(target.view)
                .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .loadOp(keep ? VK_ATTACHMENT_LOAD_OP_LOAD : VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        VkRenderingInfo renderingInfo =
                Commands.renderArea(VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                        .layerCount(1)
                        .pColorAttachments(colorAttachments);
        vkCmdBeginRendering(commandBuffer, renderingInfo);
    }

    /** Kept for the temporal pass's constants: recording copies it. */
    private static final ByteBuffer KEPT_TEMPORAL =
            Commands.keptBuffer(ShaderBindings.VisibilityTemporal.PUSH_CONSTANTS_SIZE);

    /** Kept for the spatial passes' constants: recording copies it. */
    private static final ByteBuffer KEPT_ATROUS =
            Commands.keptBuffer(ShaderBindings.VisibilityAtrous.PUSH_CONSTANTS_SIZE);
}
