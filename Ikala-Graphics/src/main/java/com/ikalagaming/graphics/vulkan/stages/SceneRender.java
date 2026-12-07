package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.MeshKind;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.bake.BakedVertex;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.graph.VolumeMath;
import com.ikalagaming.graphics.lod.LodVertex;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.*;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.TextureRegistry;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;

/**
 * Handles rendering of scene geometry to the g-buffer, in two halves around the depth pyramid. This
 * stage is the early half: it clears the g-buffer, draws what the early culling pass listed, and
 * leaves the depth readable for the pyramid. {@link #getLate()} is the late half: it draws what the
 * late culling pass found, and the animated models, on top, then leaves the g-buffer in the read
 * only layout for the light stage.
 */
@Slf4j
public class SceneRender implements RenderStage {

    /** The constant_id of {@code ALPHA_TEST} in {@code scene.frag}. */
    private static final int ALPHA_TEST_CONSTANT_ID = 0;

    /** The constant_id of {@code TRIPLANAR} in {@code scene.frag}. */
    private static final int TRIPLANAR_CONSTANT_ID = 1;

    /** The constant_id of {@code VOLUME_FADE} in {@code scene.frag}. */
    private static final int VOLUME_FADE_CONSTANT_ID = 2;

    /** The constant_id of {@code TINTED} in {@code scene.frag}. */
    private static final int TINTED_CONSTANT_ID = 3;

    /** The vertex formats the scene pipelines read. */
    private enum VertexFormat {
        /** The full format of models, MeshData. */
        STANDARD,
        /** Baked sections, BakedVertex. */
        BAKED,
        /** Level of detail clusters, LodVertex. */
        LOD,
        /** Coverage volume bricks' boxes, LodVertex as CoverageBricks writes it. */
        VOLUME,
        /** Skinned meshes, SkinnedVertex. */
        SKINNED,
        /** Displaced surface patches, with no vertex buffer: see surface_patch.glsl. */
        PATCH
    }

    /** The size of a material in the materials buffer, in bytes. */
    public static final int MATERIAL_SIZE = ShaderBindings.Scene.Material.SIZEOF;

    /** The storage buffer bindings in the descriptor set, in the order we update them. */
    private static final int[] STORAGE_BINDINGS = {
        ShaderBindings.Scene.MODEL_MATRICES_BINDING,
        ShaderBindings.Scene.MATERIALS_BINDING,
        ShaderBindings.Scene.VISIBLE_BINDING,
        ShaderBindings.Scene.PREVIOUS_MATRICES_BINDING
    };

    /**
     * Write every material in the cache into this frame's materials buffer, which the light stage
     * also reads. The cache only tracks one dirty flag, but each frame has its own buffer, so we
     * write them all every frame. There aren't many materials.
     *
     * @param scene The scene.
     * @param state The Vulkan state.
     * @param frameData The data for the current frame.
     */
    static void updateMaterials(
            @NonNull Scene scene, @NonNull VulkanState state, @NonNull PerFrameData frameData) {
        final MaterialCache cache = scene.getMaterialCache();
        final int materialCount = cache.getMaterialCount();
        frameData.materials.ensureCapacity((long) materialCount * MATERIAL_SIZE, state);
        if (materialCount <= 0) {
            return;
        }

        ByteBuffer materialData = frameData.materials.mapped(materialCount * MATERIAL_SIZE);

        for (int i = 0; i < materialCount; ++i) {
            writeMaterial(
                    materialData,
                    cache.getMaterial(i),
                    state.textureRegistry,
                    scene.getPreExposure());
        }
    }

    /**
     * Write a material as shaders read it, see {@code material.glsl}, at the buffer's position,
     * moving it past.
     *
     * @param materialData Where to write it.
     * @param material The material.
     * @param textures The texture registry, for the textures' bindless slots.
     * @param preExposure What its emission, in cd/m^2, is multiplied by, see LightUnits.
     */
    public static void writeMaterial(
            @NonNull ByteBuffer materialData,
            @NonNull Material material,
            @NonNull TextureRegistry textures,
            float preExposure) {
        Vector4f baseColor = material.getBaseColor();
        materialData.putFloat(baseColor.x);
        materialData.putFloat(baseColor.y);
        materialData.putFloat(baseColor.z);
        materialData.putFloat(baseColor.w);

        materialData.putFloat(material.getAnisotropic());
        materialData.putFloat(material.getClearcoat());
        materialData.putFloat(material.getClearcoatGloss());
        materialData.putFloat(material.getMetallic());

        materialData.putFloat(material.getRoughness());
        materialData.putFloat(material.getSheen());
        materialData.putFloat(material.getSheenTint());
        materialData.putFloat(material.getSpecular());

        materialData.putFloat(material.getSpecularTint());
        materialData.putFloat(material.getSubsurface());
        materialData.putInt(textures.slotOrDefault(material.getNormalMap()));
        materialData.putInt(textures.slotOrDefault(material.getTexture()));

        final Vector3f emissive = material.getEmissive();
        materialData.putFloat(emissive.x * preExposure);
        materialData.putFloat(emissive.y * preExposure);
        materialData.putFloat(emissive.z * preExposure);
        // Full ambient light, unless a pixel's occlusion texture says less
        materialData.putFloat(1.0f);
        materialData.putInt(textures.slotOrDefault(material.getOcclusionRoughnessMetal()));
        materialData.putInt(textures.slotOrDefault(material.getEmissiveMap()));
        materialData.putInt(
                (material.isNormalGreenDown()
                                ? ShaderBindings.Scene.Material.FLAG_NORMAL_GREEN_DOWN
                                : 0)
                        | (material.isPackedOcclusion()
                                ? ShaderBindings.Scene.Material.FLAG_PACKED_OCCLUSION
                                : 0)
                        | (material.isBakedData()
                                ? ShaderBindings.Scene.Material.FLAG_BAKED_DATA
                                : 0)
                        | (material.isIndexedBake()
                                ? ShaderBindings.Scene.Material.FLAG_INDEXED_BAKE
                                : 0)
                        | (material.isFiber() ? ShaderBindings.Scene.Material.FLAG_FIBER : 0));
        // Its average look, for far stand-ins that name it: its textures' averages, worked out
        // on the CPU as level of detail blends materials, or UNKNOWN for a texture whose average
        // couldn't be, like BC7's, which shaders then take from its smallest mip
        final float[][] kept = AVERAGES.get();
        final float[] texture = textures.average(material.getTexture(), kept[0]) ? kept[0] : null;
        final float[] packed =
                textures.average(material.getOcclusionRoughnessMetal(), kept[1]) ? kept[1] : null;
        final boolean packedUnknown =
                packed == null && material.getOcclusionRoughnessMetal() != null;
        final boolean colorUnknown = texture == null && material.getTexture() != null;
        materialData.putFloat(
                packed != null
                        ? packed[PACKED_METALLIC]
                        : packedUnknown ? UNKNOWN : material.getMetallic());
        final Vector3f stated = material.getAverageColor();
        for (int c = 0; c < COLORS; ++c) {
            final float color;
            if (stated != null) {
                // The part of a shared texture this surface shows
                color = stated.get(c);
            } else if (texture != null) {
                color = texture[c];
            } else {
                color = colorUnknown ? UNKNOWN : ToneMapMath.decode(baseColor.get(c));
            }
            materialData.putFloat(color);
        }
        materialData.putFloat(
                packed != null
                        ? packed[PACKED_ROUGHNESS]
                        : packedUnknown ? UNKNOWN : material.getRoughness());
        final Vector3f pressedTint = material.getPressedTint();
        materialData.putFloat(pressedTint.x);
        materialData.putFloat(pressedTint.y);
        materialData.putFloat(pressedTint.z);
        materialData.putFloat(material.getPressedSmoothing());
        materialData.putFloat(material.getPressedDepth());
        materialData.putFloat(material.getGlint());
        materialData.putFloat(material.getGlintDensity());
        materialData.putFloat(material.getFurLength());
        materialData.putFloat(material.getFurDensity());
        materialData.putFloat(material.getFurThickness());
        materialData.putFloat(material.getFurLean());
        materialData.putInt(textures.slotOrDefault(material.getFurMap()));
        final Vector3f furRootTint = material.getFurRootTint();
        materialData.putFloat(furRootTint.x);
        materialData.putFloat(furRootTint.y);
        materialData.putFloat(furRootTint.z);
        // Padding to the struct's size
        materialData.putFloat(0);
    }

    /**
     * Each thread's arrays the texture and packed averages are read into: materials are written
     * every frame, and a copy of each average was most of what that made.
     */
    private static final ThreadLocal<float[][]> AVERAGES =
            ThreadLocal.withInitial(() -> new float[2][SceneRender.COLORS + 1]);

    /** An average the CPU couldn't work out, see {@code material_average.glsl}. */
    private static final float UNKNOWN = -1;

    /** Color channels in an average. */
    private static final int COLORS = 3;

    /** Where roughness is in a packed texture's average: its green. */
    private static final int PACKED_ROUGHNESS = 1;

    /** Where metalness is in a packed texture's average: its blue. */
    private static final int PACKED_METALLIC = 2;

    /** The buffers {@link #updateBindings} points the descriptors at, refilled each frame. */
    private final SharedBuffer[] bindingBuffers = new SharedBuffer[STORAGE_BINDINGS.length];

    /** Last frame's projection, without jitter, for motion vectors. */
    private final Matrix4f previousProjection = new Matrix4f();

    /** Last frame's view matrix. */
    private final Matrix4f previousView = new Matrix4f();

    /** Where the camera was last frame. */
    private final Vector3d previousCamera = new Vector3d();

    /** How far the camera moved since last frame, worked out each frame. */
    private final Vector3d cameraMove = new Vector3d();

    /** Last frame's projection and view from this frame's render space, worked out each frame. */
    private final Matrix4d previousViewProjection = new Matrix4d();

    /** The same in floats, for the uniforms: Matrix4d.get would write doubles. */
    private final Matrix4f previousViewProjectionFloat = new Matrix4f();

    /** The view last drawn, whose camera the previous matrices are; -1 before the first frame. */
    private int previousViewID = -1;

    /** The shader to use for rendering. */
    @NonNull @Setter private ShaderVulkan shader;

    /** The shader for baked sections, in the baked vertex format. */
    @NonNull private final ShaderVulkan bakedShader;

    /** The shader for level of detail clusters, in their vertex format. */
    @NonNull private final ShaderVulkan lodShader;

    /** VkPipeline for level of detail clusters, opaque and textured by projection. */
    private long lodPipeline;

    /** The pipeline for level of detail clusters with cut out materials, alpha tested. */
    private long lodCutOutPipeline;

    /** The shader for coverage volumes' bricks. */
    @NonNull private final ShaderVulkan volumeShader;

    /** The pipeline for coverage volumes' bricks, walked from their boxes' back faces. */
    private long volumePipeline;

    /** VkPipeline for level of detail clusters as wireframes. */
    private long lodWireframe;

    /** VkPipeline for baked opaque sections, with no alpha test so depth is tested early. */
    private long bakedPipeline;

    /** VkPipeline for baked sections with cut out or see-through textures. */
    private long bakedAlphaPipeline;

    /** VkPipeline for drawing baked sections as wireframes. */
    private long bakedWireframe;

    /** The shader for skinned meshes. */
    @NonNull private final ShaderVulkan skinnedShader;

    /** The shader for standard meshes' fur layers. */
    @NonNull private final ShaderVulkan furShader;

    /** The shader for skinned meshes' fur layers. */
    @NonNull private final ShaderVulkan skinnedFurShader;

    /** VkPipeline for standard meshes' fur layers, see {@code scene_fur.frag}. */
    private long furPipeline;

    /** VkPipeline for skinned meshes' fur layers. */
    private long skinnedFurPipeline;

    /** VkPipeline for skinned meshes, alpha tested like standard meshes. */
    private long skinnedPipeline;

    /** The shader for displaced surface patches. */
    @NonNull private final ShaderVulkan patchShader;

    /** VkPipeline for displaced surface patches. */
    private long patchPipeline;

    /**
     * The late half of the scene pass, which shares this stage's pipelines and descriptor sets, so
     * it is only initialized and cleaned up through this stage. -- GETTER -- The late half.
     *
     * @return The stage that draws the late half.
     */
    @Getter private final RenderStage late = new LateHalf();

    /** The late half of the scene pass, see {@link #getLate()}. */
    private final class LateHalf implements RenderStage {
        @Override
        public void render(
                Scene scene,
                @NonNull SceneTarget sceneTarget,
                @NonNull VulkanState state,
                RenderConfig renderConfig) {
            renderLate(scene, sceneTarget, state, renderConfig);
        }

        @Override
        public String name() {
            return "SceneRender (late)";
        }
    }

    /** VkDescriptorSetLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long descriptorSetLayout;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /** VkPipeline pointer for drawing wireframes, will be VK_NULL_HANDLE if not set up. */
    private long pipelineWireframe;

    /** VkDescriptorPool pointer, will be VK_NULL_HANDLE if not set up. */
    private long descriptorPool;

    /** The VkDescriptorSet for each frame in flight, VK_NULL_HANDLE if not set up. */
    private final long[] descriptorSets;

    /**
     * The VkBuffer each storage binding of each frame's descriptor set points at, so we know when
     * to rewrite them.
     */
    private final long[][] writtenBuffers;

    /**
     * Set up the scene render stage.
     *
     * @param shader The shader to use for rendering.
     * @param bakedShader The shader for baked sections.
     * @param lodShader The shader for level of detail clusters.
     * @param volumeShader The shader for coverage volumes' bricks.
     * @param skinnedShader The shader for skinned meshes.
     * @param patchShader The shader for displaced surface patches.
     * @param furShader The shader for standard meshes' fur layers.
     * @param skinnedFurShader The shader for skinned meshes' fur layers.
     */
    public SceneRender(
            final @NonNull ShaderVulkan shader,
            final @NonNull ShaderVulkan bakedShader,
            final @NonNull ShaderVulkan lodShader,
            final @NonNull ShaderVulkan volumeShader,
            final @NonNull ShaderVulkan skinnedShader,
            final @NonNull ShaderVulkan patchShader,
            final @NonNull ShaderVulkan furShader,
            final @NonNull ShaderVulkan skinnedFurShader) {
        this.furShader = furShader;
        this.skinnedFurShader = skinnedFurShader;
        this.furPipeline = VK_NULL_HANDLE;
        this.skinnedFurPipeline = VK_NULL_HANDLE;
        this.patchShader = patchShader;
        this.patchPipeline = VK_NULL_HANDLE;
        this.skinnedShader = skinnedShader;
        this.skinnedPipeline = VK_NULL_HANDLE;
        this.shader = shader;
        this.bakedShader = bakedShader;
        this.lodShader = lodShader;
        this.lodPipeline = VK_NULL_HANDLE;
        this.lodCutOutPipeline = VK_NULL_HANDLE;
        this.volumeShader = volumeShader;
        this.volumePipeline = VK_NULL_HANDLE;
        this.lodWireframe = VK_NULL_HANDLE;
        this.bakedPipeline = VK_NULL_HANDLE;
        this.bakedAlphaPipeline = VK_NULL_HANDLE;
        this.bakedWireframe = VK_NULL_HANDLE;
        this.descriptorSetLayout = VK_NULL_HANDLE;
        this.pipelineLayout = VK_NULL_HANDLE;
        this.pipeline = VK_NULL_HANDLE;
        this.pipelineWireframe = VK_NULL_HANDLE;
        this.descriptorPool = VK_NULL_HANDLE;
        this.descriptorSets = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        this.writtenBuffers =
                new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT][STORAGE_BINDINGS.length];
    }

    @Override
    public void initialize(@NonNull VulkanState vulkanState) {
        log.debug("Initializing scene render");
        createPipelineLayout(vulkanState);
        this.pipeline = createPipeline(vulkanState, shader, VertexFormat.STANDARD, false, true);
        this.pipelineWireframe =
                createPipeline(vulkanState, shader, VertexFormat.STANDARD, true, true);
        this.bakedPipeline =
                createPipeline(vulkanState, bakedShader, VertexFormat.BAKED, false, false);
        this.bakedAlphaPipeline =
                createPipeline(vulkanState, bakedShader, VertexFormat.BAKED, false, true);
        this.bakedWireframe =
                createPipeline(vulkanState, bakedShader, VertexFormat.BAKED, true, true);
        this.lodPipeline = createPipeline(vulkanState, lodShader, VertexFormat.LOD, false, false);
        this.lodCutOutPipeline =
                createPipeline(vulkanState, lodShader, VertexFormat.LOD, false, true);
        this.volumePipeline =
                createPipeline(vulkanState, volumeShader, VertexFormat.VOLUME, false, false);
        this.lodWireframe = createPipeline(vulkanState, lodShader, VertexFormat.LOD, true, false);
        this.skinnedPipeline =
                createPipeline(vulkanState, skinnedShader, VertexFormat.SKINNED, false, true);
        this.patchPipeline =
                createPipeline(vulkanState, patchShader, VertexFormat.PATCH, false, false);
        this.furPipeline =
                createPipeline(vulkanState, furShader, VertexFormat.STANDARD, false, false);
        this.skinnedFurPipeline =
                createPipeline(vulkanState, skinnedFurShader, VertexFormat.SKINNED, false, false);
    }

    @Override
    public void cleanup(@NonNull VulkanState vulkanState) {
        // Freed along with the pool
        Arrays.fill(descriptorSets, VK_NULL_HANDLE);
        vkDestroyDescriptorPool(vulkanState.device.logical, descriptorPool, null);
        descriptorPool = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, pipelineWireframe, null);
        pipelineWireframe = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, bakedPipeline, null);
        bakedPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, bakedAlphaPipeline, null);
        bakedAlphaPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, bakedWireframe, null);
        bakedWireframe = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, lodPipeline, null);
        lodPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, lodCutOutPipeline, null);
        lodCutOutPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, volumePipeline, null);
        volumePipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, lodWireframe, null);
        lodWireframe = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, skinnedPipeline, null);
        skinnedPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, patchPipeline, null);
        patchPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, furPipeline, null);
        furPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, skinnedFurPipeline, null);
        skinnedFurPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(vulkanState.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
        vkDestroyDescriptorSetLayout(vulkanState.device.logical, descriptorSetLayout, null);
        descriptorSetLayout = VK_NULL_HANDLE;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState vulkanState,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer =
                vulkanState.commandBuffersGraphics[vulkanState.frameIndex];
        final PerFrameData frameData = vulkanState.perFrameData[vulkanState.frameIndex];
        final GBuffer gBuffer = frameData.gBuffer;

        updateMaterials(scene, vulkanState, frameData);
        updateUniforms(scene, frameData);
        updateBindings(vulkanState, frameData);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            transitionForRendering(commandBuffer, gBuffer, stack);
            // Cleared to zero like OpenGL, the material index clears to the default material
            drawList(
                    commandBuffer,
                    sceneTarget,
                    vulkanState,
                    renderConfig,
                    VK_ATTACHMENT_LOAD_OP_CLEAR,
                    InstanceDrawUpdate.LIST_SCENE_EARLY,
                    false,
                    stack);
            transitionForPyramid(commandBuffer, gBuffer, stack);
        }
    }

    /**
     * Draw the late half of the scene pass on top of the early half, then leave the g-buffer ready
     * for the light stage.
     *
     * @param scene The scene.
     * @param sceneTarget What the scene is drawn into.
     * @param vulkanState The Vulkan state.
     * @param renderConfig The render configuration.
     */
    private void renderLate(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState vulkanState,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer =
                vulkanState.commandBuffersGraphics[vulkanState.frameIndex];
        final GBuffer gBuffer = vulkanState.perFrameData[vulkanState.frameIndex].gBuffer;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transitionForLate(commandBuffer, gBuffer, stack);
            drawList(
                    commandBuffer,
                    sceneTarget,
                    vulkanState,
                    renderConfig,
                    VK_ATTACHMENT_LOAD_OP_LOAD,
                    InstanceDrawUpdate.LIST_SCENE_LATE,
                    true,
                    stack);
            transitionForReading(commandBuffer, gBuffer, stack);
        }
    }

    /**
     * Draw one of the scene's visible lists into the g-buffer, in its own rendering scope.
     *
     * @param commandBuffer The command buffer to record into.
     * @param sceneTarget What the scene is drawn into, to find the size to render at.
     * @param state The Vulkan state.
     * @param renderConfig The render configuration, to pick wireframe or not.
     * @param loadOp The VkAttachmentLoadOp: clear for the early half, load for the late one.
     * @param list Which visible list to draw.
     * @param listedModels Whether to also draw the animated models.
     * @param stack The stack to allocate on.
     */
    private void drawList(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig,
            int loadOp,
            int list,
            boolean listedModels,
            @NonNull MemoryStack stack) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final GBuffer gBuffer = frameData.gBuffer;
        // The g-buffer can be bigger than the window, but not smaller
        final int width = Math.min(sceneTarget.width(), gBuffer.width());
        final int height = Math.min(sceneTarget.height(), gBuffer.height());

        VkRenderingAttachmentInfo.Buffer colorAttachments =
                VkRenderingAttachmentInfo.calloc(GBuffer.TEXTURE_COUNT, stack);
        for (int i = 0; i < GBuffer.TEXTURE_COUNT; i++) {
            colorAttachments
                    .get(i)
                    .sType$Default()
                    .imageView(gBuffer.textures()[i].view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(loadOp)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        }
        VkRenderingAttachmentInfo depthAttachment =
                VkRenderingAttachmentInfo.calloc(stack)
                        .sType$Default()
                        .imageView(gBuffer.depth().view)
                        .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL)
                        .loadOp(loadOp)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        depthAttachment.clearValue().depthStencil().depth(1.0f);

        VkRenderingInfo renderingInfo =
                Commands.renderArea(VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                        .layerCount(1)
                        .pColorAttachments(colorAttachments)
                        .pDepthAttachment(depthAttachment);
        vkCmdBeginRendering(commandBuffer, renderingInfo);

        final boolean anyListed = listedModels && !frameData.modelDrawInfo.isEmpty();
        final boolean anyCulled = frameData.meshSlotCount + frameData.bakedSlotCount > 0;
        final boolean anyLod = LodRenderer.hasDraws(frameData);
        // Skinned instances in the early half, so they are in the depth the pyramid is built from
        final boolean anySkinned =
                list == InstanceDrawUpdate.LIST_SCENE_EARLY
                        && state.skins.hasSceneDraws(state.frameIndex);
        final boolean anyFur = list == InstanceDrawUpdate.LIST_SCENE_LATE && hasFur(state);
        if ((anyCulled || anyListed || anyLod || anySkinned || anyFur)
                && width > 0
                && height > 0) {
            drawModels(
                    commandBuffer,
                    state,
                    renderConfig,
                    width,
                    height,
                    list,
                    anyListed,
                    anySkinned,
                    stack);
        }

        vkCmdEndRendering(commandBuffer);
    }

    /**
     * Record one visible list's draws: one indirect draw for everything culling handled, then the
     * animated models if asked.
     *
     * @param commandBuffer The command buffer to record into.
     * @param state The Vulkan state.
     * @param renderConfig The render configuration, to pick wireframe or not.
     * @param width The width to render in pixels.
     * @param height The height to render in pixels.
     * @param list Which visible list to draw.
     * @param listedModels Whether to also draw the animated models.
     * @param skinned Whether to also draw the skinned instances.
     * @param stack The stack to allocate on.
     */
    private void drawModels(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            RenderConfig renderConfig,
            int width,
            int height,
            int list,
            boolean listedModels,
            boolean skinned,
            @NonNull MemoryStack stack) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final boolean wireframe = GraphicsManager.getScene().getDebugVisualizers().isWireframe();

        // A negative height flips y so the projection matrices work the same as in OpenGL
        Commands.viewport(commandBuffer, 0, height, width, -height);
        Commands.scissor(commandBuffer, 0, 0, width, height);

        Commands.bindDescriptorSets(
                commandBuffer,
                VK_PIPELINE_BIND_POINT_GRAPHICS,
                pipelineLayout,
                0,
                descriptorSets[state.frameIndex],
                state.bindlessTextures.getDescriptorSet());
        // Where sections' cut out blocks hand over to their volume bricks
        final ByteBuffer fade = Commands.cleared(KEPT_FADE);
        fade.putFloat(0, VolumeMath.fadeStart(GraphicsManager.getSettings().volumeDistance));
        fade.putFloat(Float.BYTES, (float) VolumeMath.FADE_LENGTH);
        fade.putInt(2 * Float.BYTES, (int) state.frameNumber);
        fade.putInt(
                3 * Float.BYTES,
                GraphicsManager.getScene().getDebugVisualizers().isVolumeSources() ? 1 : 0);
        vkCmdPushConstants(
                commandBuffer,
                pipelineLayout,
                VK_SHADER_STAGE_FRAGMENT_BIT,
                ShaderBindings.Scene.PUSH_CONSTANT_VOLUME_FADE_OFFSET,
                fade);

        final LongBuffer vertexBuffers = KEPT_VERTEX_BUFFERS;
        org.lwjgl.system.MemoryUtil.memSet(vertexBuffers.clear(), 0);
        final LongBuffer vertexOffsets = KEPT_VERTEX_OFFSETS;
        org.lwjgl.system.MemoryUtil.memSet(vertexOffsets.clear(), 0);

        // Level of detail clusters, the list's share of the cut, as many as culling counted: the
        // opaque ones, then those with cut out materials, alpha tested
        if (LodRenderer.hasDraws(frameData)) {
            vkCmdBindPipeline(
                    commandBuffer,
                    VK_PIPELINE_BIND_POINT_GRAPHICS,
                    wireframe ? lodWireframe : lodPipeline);
            state.lods.draw(
                    commandBuffer,
                    frameData,
                    pipelineLayout,
                    ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET,
                    list);
            if (!wireframe) {
                vkCmdBindPipeline(
                        commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, lodCutOutPipeline);
            }
            state.lods.draw(
                    commandBuffer,
                    frameData,
                    pipelineLayout,
                    ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET,
                    LodRenderer.CUT_OUT_LISTS + list);
            // Coverage volumes, walked from their bricks' boxes
            if (!wireframe) {
                vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, volumePipeline);
                final ByteBuffer brickTable = stack.malloc(Long.BYTES);
                brickTable.putLong(0, state.lods.getBricks().getBuffer().deviceAddress);
                vkCmdPushConstants(
                        commandBuffer,
                        pipelineLayout,
                        VK_SHADER_STAGE_FRAGMENT_BIT,
                        ShaderBindings.Scene.PUSH_CONSTANT_BRICKS_OFFSET,
                        brickTable);
                state.lods.draw(
                        commandBuffer,
                        frameData,
                        pipelineLayout,
                        ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET,
                        LodRenderer.VOLUME_LISTS + list);
            }
        }

        // Everything culling handled: the list's commands for each kind, one per mesh slot, from
        // that kind's buffers with its pipeline. Standard last, which the listed models need.
        for (int k = MeshKind.ALL.length - 1; k >= 0; --k) {
            final MeshKind kind = MeshKind.ALL[k];
            final int slots =
                    InstanceDrawUpdate.slotsOf(
                            kind, frameData.meshSlotCount, frameData.bakedSlotCount);
            if (slots == 0 && kind != MeshKind.STANDARD) {
                continue;
            }
            vkCmdBindPipeline(
                    commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineFor(kind, wireframe));
            if (kind.isBaked()) {
                // Which flat tops the patches draw instead, where level of detail's tables went
                pushPatches(commandBuffer, state, stack);
            }
            // Every mesh's indices are in the shared index buffer, found by each command's first
            // index
            final GeometryArena arena = state.arenaFor(kind);
            vkCmdBindIndexBuffer(commandBuffer, arena.getIndices().buffer, 0, VK_INDEX_TYPE_UINT32);
            vertexBuffers.put(0, arena.getVertices().buffer);
            vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, vertexOffsets);
            if (slots == 0) {
                continue;
            }
            vkCmdDrawIndexedIndirect(
                    commandBuffer,
                    frameData.sceneDrawCommands.buffer,
                    (long)
                                    InstanceDrawUpdate.commandIndex(
                                            kind,
                                            list,
                                            0,
                                            frameData.meshSlotCount,
                                            frameData.bakedSlotCount)
                            * InstanceDrawUpdate.DRAW_COMMAND_SIZE,
                    slots,
                    InstanceDrawUpdate.DRAW_COMMAND_SIZE);
        }
        if (listedModels) {
            drawListedModels(commandBuffer, state, frameData, vertexBuffers, vertexOffsets);
        }
        // Displaced surface patches, once, in the early half
        if (list == InstanceDrawUpdate.LIST_SCENE_EARLY && !wireframe) {
            drawPatches(commandBuffer, state, stack);
        }

        // Skinned instances, culled on the CPU, from their own geometry buffers; their buffers'
        // addresses go where level of detail's tables do. Never wireframe.
        if (skinned) {
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, skinnedPipeline);
            state.skins.drawScene(
                    commandBuffer,
                    state.frameIndex,
                    pipelineLayout,
                    ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET);
        }

        // Fur layers last, over everything the scene drew, so their marches stop at what is in
        // front. Never wireframe.
        if (list == InstanceDrawUpdate.LIST_SCENE_LATE && !wireframe) {
            drawFur(commandBuffer, state, frameData, vertexBuffers, vertexOffsets);
        }
    }

    /**
     * Whether this frame draws any fur layer.
     *
     * @param state The Vulkan state.
     * @return True if a standard mesh's material or a skinned draw has fur.
     */
    private static boolean hasFur(@NonNull VulkanState state) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        return (frameData.anyFur && frameData.meshSlotCount > 0)
                || state.skins.hasFurDraws(state.frameIndex);
    }

    /**
     * Draw the fur layers: standard meshes from the fur list culling filled, then skinned meshes
     * from the commands their packer wrote. Animated models drawn from the CPU's commands have
     * none.
     *
     * @param commandBuffer The command buffer to record into.
     * @param state The Vulkan state.
     * @param frameData This frame's data.
     * @param vertexBuffers Scratch for the vertex buffer to bind.
     * @param vertexOffsets Scratch for its offset.
     */
    private void drawFur(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull PerFrameData frameData,
            @NonNull LongBuffer vertexBuffers,
            @NonNull LongBuffer vertexOffsets) {
        if (frameData.anyFur && frameData.meshSlotCount > 0) {
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, furPipeline);
            final GeometryArena arena = state.arenaFor(MeshKind.STANDARD);
            vkCmdBindIndexBuffer(commandBuffer, arena.getIndices().buffer, 0, VK_INDEX_TYPE_UINT32);
            vertexBuffers.put(0, arena.getVertices().buffer);
            vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, vertexOffsets);
            vkCmdDrawIndexedIndirect(
                    commandBuffer,
                    frameData.sceneDrawCommands.buffer,
                    (long)
                                    InstanceDrawUpdate.commandIndex(
                                            MeshKind.STANDARD,
                                            InstanceDrawUpdate.LIST_FUR,
                                            0,
                                            frameData.meshSlotCount,
                                            frameData.bakedSlotCount)
                            * InstanceDrawUpdate.DRAW_COMMAND_SIZE,
                    frameData.meshSlotCount,
                    InstanceDrawUpdate.DRAW_COMMAND_SIZE);
        }
        if (state.skins.hasFurDraws(state.frameIndex)) {
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, skinnedFurPipeline);
            state.skins.drawFur(
                    commandBuffer,
                    state.frameIndex,
                    pipelineLayout,
                    ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET);
        }
    }

    /**
     * Push the frame's patches for the baked shader, which hides the flat tops they draw instead.
     *
     * @param commandBuffer The command buffer to record into.
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     */
    private void pushPatches(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull MemoryStack stack) {
        if (state.deformation == null) {
            return;
        }
        final ByteBuffer patches = stack.malloc(Long.BYTES);
        patches.putLong(0, state.deformation.patchAddress(state.frameIndex));
        vkCmdPushConstants(
                commandBuffer,
                pipelineLayout,
                VK_SHADER_STAGE_VERTEX_BIT,
                ShaderBindings.Scene.PUSH_CONSTANT_LOD_WORLDS_OFFSET,
                patches);
    }

    /**
     * Draw the frame's displaced surface patches, a draw for each level of detail, if anything has
     * been pressed.
     *
     * @param commandBuffer The command buffer to record into.
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     */
    private void drawPatches(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull MemoryStack stack) {
        final DeformationField field = state.deformation;
        if (field == null) {
            return;
        }
        int first = 0;
        boolean bound = false;
        for (int level = 0; level < DeformationField.PATCH_LEVELS; ++level) {
            final int count = field.patchCount(state.frameIndex, level);
            if (count > 0) {
                if (!bound) {
                    vkCmdBindPipeline(
                            commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, patchPipeline);
                    pushPatches(commandBuffer, state, stack);
                    bound = true;
                }
                vkCmdDraw(commandBuffer, DeformationField.patchVertexCount(level), count, 0, first);
            }
            first += count;
        }
    }

    /**
     * The pipeline a kind of mesh is drawn with.
     *
     * @param kind The kind.
     * @param wireframe Whether to draw wireframes.
     * @return The VkPipeline.
     */
    private long pipelineFor(@NonNull MeshKind kind, boolean wireframe) {
        if (!kind.isBaked()) {
            return wireframe ? pipelineWireframe : pipeline;
        }
        if (wireframe) {
            return bakedWireframe;
        }
        // See-through sections are in the translucent list instead, which the transparent stage
        // draws, so these commands draw nothing
        return kind == MeshKind.BAKED_OPAQUE ? bakedPipeline : bakedAlphaPipeline;
    }

    /**
     * Draw the animated models from their CPU-written commands, which culling doesn't handle. The
     * shared vertex buffer must already be bound, and is bound again afterward.
     *
     * @param commandBuffer The command buffer, inside the rendering.
     * @param state The Vulkan state.
     * @param frameData This frame's data.
     * @param vertexBuffers A buffer to put the vertex buffer handle in.
     * @param vertexOffsets The vertex buffer offsets, zero.
     */
    static void drawListedModels(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull PerFrameData frameData,
            @NonNull LongBuffer vertexBuffers,
            @NonNull LongBuffer vertexOffsets) {
        boolean rebound = false;
        for (var entry : frameData.modelDrawInfo.entrySet()) {
            final Model model = entry.getKey();
            if (!model.isAnimated()) {
                // Only listed for the normal and tangent lines
                continue;
            }
            final PerFrameData.ModelDrawInfo info = entry.getValue();
            int meshIndex = 0;
            for (MeshData mesh : model.getMeshDataList()) {
                final long vertexSource = SceneRender.vertexSource(state, model, mesh);
                if (vertexSource == VK_NULL_HANDLE) {
                    // The animation stage has not run for it yet
                    meshIndex += 1;
                    continue;
                }
                vertexBuffers.put(0, vertexSource);
                vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, vertexOffsets);
                rebound = true;
                final long commandOffset =
                        (long) (info.firstCommand() + meshIndex * info.commandCount())
                                * InstanceDrawUpdate.DRAW_COMMAND_SIZE;
                vkCmdDrawIndexedIndirect(
                        commandBuffer,
                        frameData.sceneDrawCommands.buffer,
                        commandOffset,
                        info.commandCount(),
                        InstanceDrawUpdate.DRAW_COMMAND_SIZE);
                meshIndex += 1;
            }
        }
        if (rebound) {
            vertexBuffers.put(0, state.geometry.getVertices().buffer);
            vkCmdBindVertexBuffers(commandBuffer, 0, vertexBuffers, vertexOffsets);
        }
    }

    /**
     * Find the buffer to read a mesh's vertices from. Most meshes draw from the shared vertex
     * buffer, at the offset in their draw commands. Animated models draw from the animation output,
     * which has a copy of the vertices for each pose.
     *
     * @param state The Vulkan state.
     * @param model The model the mesh belongs to.
     * @param mesh The mesh.
     * @return The VkBuffer, or VK_NULL_HANDLE if an animated model has no output yet.
     */
    static long vertexSource(
            @NonNull VulkanState state, @NonNull Model model, @NonNull MeshData mesh) {
        if (!model.isAnimated()) {
            return state.geometry.getVertices().buffer;
        }
        final SharedBuffer target = mesh.getAnimationTargetBuffer();
        return target == null ? VK_NULL_HANDLE : target.buffer;
    }

    /**
     * Move the g-buffer to the attachment layouts, discarding the old contents since we clear it.
     *
     * @param commandBuffer The command buffer to record into.
     * @param gBuffer The g-buffer.
     * @param stack The stack to allocate on.
     */
    private static void transitionForRendering(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull GBuffer gBuffer,
            @NonNull MemoryStack stack) {
        VkImageMemoryBarrier2.Buffer barriers =
                VkImageMemoryBarrier2.calloc(GBuffer.TEXTURE_COUNT + 1, stack);
        // Last read by the light stage, a frame or more ago
        for (int i = 0; i < GBuffer.TEXTURE_COUNT; i++) {
            imageBarrier(
                    barriers.get(i),
                    gBuffer.textures()[i].texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        }
        imageBarrier(
                barriers.get(GBuffer.TEXTURE_COUNT),
                gBuffer.depth().texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                        | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_IMAGE_LAYOUT_UNDEFINED,
                VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
        VkDependencyInfo dependencyInfo =
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barriers);
        vkCmdPipelineBarrier2(commandBuffer, dependencyInfo);
    }

    /**
     * Move the depth to the read only layout after the early half, so the depth pyramid can be
     * built from it. The bindless descriptor it is read through expects that layout.
     *
     * @param commandBuffer The command buffer to record into.
     * @param gBuffer The g-buffer.
     * @param stack The stack to allocate on.
     */
    private static void transitionForPyramid(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull GBuffer gBuffer,
            @NonNull MemoryStack stack) {
        VkImageMemoryBarrier2.Buffer barriers = VkImageMemoryBarrier2.calloc(1, stack);
        imageBarrier(
                barriers.get(0),
                gBuffer.depth().texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        vkCmdPipelineBarrier2(
                commandBuffer,
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barriers));
    }

    /**
     * Get the g-buffer ready for the late half to draw on top of the early half: the depth goes
     * back to being an attachment once the pyramid is built, and the colors are kept.
     *
     * @param commandBuffer The command buffer to record into.
     * @param gBuffer The g-buffer.
     * @param stack The stack to allocate on.
     */
    private static void transitionForLate(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull GBuffer gBuffer,
            @NonNull MemoryStack stack) {
        VkImageMemoryBarrier2.Buffer barriers =
                VkImageMemoryBarrier2.calloc(GBuffer.TEXTURE_COUNT + 1, stack);
        for (int i = 0; i < GBuffer.TEXTURE_COUNT; i++) {
            imageBarrier(
                    barriers.get(i),
                    gBuffer.textures()[i].texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        }
        imageBarrier(
                barriers.get(GBuffer.TEXTURE_COUNT),
                gBuffer.depth().texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                        | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL,
                VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
        vkCmdPipelineBarrier2(
                commandBuffer,
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barriers));
    }

    /**
     * Move the g-buffer to the read only layout so the light stage can sample it.
     *
     * @param commandBuffer The command buffer to record into.
     * @param gBuffer The g-buffer.
     * @param stack The stack to allocate on.
     */
    private static void transitionForReading(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull GBuffer gBuffer,
            @NonNull MemoryStack stack) {
        VkImageMemoryBarrier2.Buffer barriers =
                VkImageMemoryBarrier2.calloc(GBuffer.TEXTURE_COUNT + 1, stack);
        for (int i = 0; i < GBuffer.TEXTURE_COUNT; i++) {
            imageBarrier(
                    barriers.get(i),
                    gBuffer.textures()[i].texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        }
        imageBarrier(
                barriers.get(GBuffer.TEXTURE_COUNT),
                gBuffer.depth().texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        VkDependencyInfo dependencyInfo =
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barriers);
        vkCmdPipelineBarrier2(commandBuffer, dependencyInfo);
    }

    /**
     * Fill out an image barrier for a single mip level and layer.
     *
     * @param barrier The barrier to fill out.
     * @param image The VkImage.
     * @param aspect The VkImageAspectFlags.
     * @param srcStage The source VkPipelineStageFlags2.
     * @param srcAccess The source VkAccessFlags2.
     * @param dstStage The destination VkPipelineStageFlags2.
     * @param dstAccess The destination VkAccessFlags2.
     * @param oldLayout The layout to transition from.
     * @param newLayout The layout to transition to.
     */
    static void imageBarrier(
            long barrier,
            long image,
            int aspect,
            long srcStage,
            long srcAccess,
            long dstStage,
            long dstAccess,
            int oldLayout,
            int newLayout) {
        // All by address, so recording makes no wrapper objects; the memory starts zeroed
        VkImageMemoryBarrier2.nsType(barrier, VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2);
        VkImageMemoryBarrier2.nsrcStageMask(barrier, srcStage);
        VkImageMemoryBarrier2.nsrcAccessMask(barrier, srcAccess);
        VkImageMemoryBarrier2.ndstStageMask(barrier, dstStage);
        VkImageMemoryBarrier2.ndstAccessMask(barrier, dstAccess);
        VkImageMemoryBarrier2.noldLayout(barrier, oldLayout);
        VkImageMemoryBarrier2.nnewLayout(barrier, newLayout);
        VkImageMemoryBarrier2.nsrcQueueFamilyIndex(barrier, VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.ndstQueueFamilyIndex(barrier, VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.nimage(barrier, image);
        Commands.wholeRange(barrier + VkImageMemoryBarrier2.SUBRESOURCERANGE, aspect);
    }

    /**
     * Fill in an image barrier, through its wrapper.
     *
     * @param barrier The barrier.
     * @param image The image.
     * @param aspect Its aspects.
     * @param srcStage The stages to wait for.
     * @param srcAccess The writes to make available.
     * @param dstStage The stages that wait.
     * @param dstAccess The accesses to make them visible to.
     * @param oldLayout The layout it is in.
     * @param newLayout The layout to move it to.
     */
    static void imageBarrier(
            @NonNull VkImageMemoryBarrier2 barrier,
            long image,
            int aspect,
            long srcStage,
            long srcAccess,
            long dstStage,
            long dstAccess,
            int oldLayout,
            int newLayout) {
        barrier.sType$Default()
                .srcStageMask(srcStage)
                .srcAccessMask(srcAccess)
                .dstStageMask(dstStage)
                .dstAccessMask(dstAccess)
                .oldLayout(oldLayout)
                .newLayout(newLayout)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image);
        // By address: subresourceRange(...) makes a view object, or a lambda capturing the aspect
        Commands.wholeRange(barrier.address() + VkImageMemoryBarrier2.SUBRESOURCERANGE, aspect);
    }

    /**
     * Write the camera matrices for the current frame.
     *
     * @param scene The scene.
     * @param frameData The data for the current frame.
     */
    private void updateUniforms(@NonNull Scene scene, @NonNull PerFrameData frameData) {
        ByteBuffer uniformData =
                frameData.sceneUniforms.mapped(ShaderBindings.Scene.UNIFORMS_BUFFER_SIZE);
        // Jittered for temporal anti-aliasing, so each frame samples the pixels a little apart
        scene.getProjection()
                .getJitteredProjectionMatrix()
                .get(ShaderBindings.Scene.PROJECTION_MATRIX_OFFSET, uniformData);
        final Matrix4f view = scene.getCamera().getViewMatrix();
        view.get(ShaderBindings.Scene.VIEW_MATRIX_OFFSET, uniformData);

        // Where last frame's camera saw things, for motion vectors. A view drawn for the first
        // time, or after another view, has no last frame: its own camera stands in
        final Matrix4f projection = scene.getProjection().getProjectionMatrix();
        final Vector3dc camera = scene.getCamera().getPosition();
        if (scene.getViewID() != previousViewID) {
            previousProjection.set(projection);
            previousView.set(view);
            previousCamera.set(camera);
            previousViewID = scene.getViewID();
        }
        previousViewProjectionFloat
                .set(
                        TaaMath.previousViewProjection(
                                previousProjection,
                                previousView,
                                cameraMove.set(camera).sub(previousCamera),
                                previousViewProjection))
                .get(ShaderBindings.Scene.PREVIOUS_VIEW_PROJECTION_OFFSET, uniformData);
        previousProjection.set(projection);
        previousView.set(view);
        previousCamera.set(camera);
    }

    /**
     * Point the descriptors at any storage buffers that were reallocated. This frame's set is not
     * in use by the GPU, so it can be updated directly.
     *
     * @param state The Vulkan state.
     * @param frameData The data for the current frame.
     */
    private void updateBindings(@NonNull VulkanState state, @NonNull PerFrameData frameData) {
        final SharedBuffer[] buffers = bindingBuffers;
        buffers[0] = frameData.sceneModelMatrices;
        buffers[1] = frameData.materials;
        buffers[2] = frameData.visibleInstances;
        buffers[3] = frameData.scenePreviousMatrices;
        writeStorageBindings(
                state,
                descriptorSets[state.frameIndex],
                buffers,
                STORAGE_BINDINGS,
                writtenBuffers[state.frameIndex]);
    }

    /**
     * Write storage buffer descriptors for any of the buffers that changed since they were last
     * written into this set. We track the handles per set rather than using {@link
     * SharedBuffer#updated}, since buffers like the materials are bound by more than one stage.
     *
     * @param state The Vulkan state.
     * @param descriptorSet The VkDescriptorSet to update, which must not be in use by the GPU.
     * @param buffers The buffers.
     * @param bindings The binding of each buffer.
     * @param written The VkBuffer each binding currently points at, updated as we write.
     */
    static void writeStorageBindings(
            @NonNull VulkanState state,
            long descriptorSet,
            @NonNull SharedBuffer[] buffers,
            int @NonNull [] bindings,
            long @NonNull [] written) {
        int updateCount = 0;
        for (int i = 0; i < buffers.length; ++i) {
            if (buffers[i].buffer != written[i] && buffers[i].buffer != VK_NULL_HANDLE) {
                updateCount += 1;
            }
        }
        if (updateCount == 0) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(updateCount, stack);
            int index = 0;
            for (int i = 0; i < buffers.length; ++i) {
                SharedBuffer buffer = buffers[i];
                if (buffer.buffer == written[i] || buffer.buffer == VK_NULL_HANDLE) {
                    continue;
                }
                VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
                bufferInfo.get(0).buffer(buffer.buffer).offset(0).range(VK_WHOLE_SIZE);
                writes.get(index)
                        .sType$Default()
                        .dstSet(descriptorSet)
                        .dstBinding(bindings[i])
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .pBufferInfo(bufferInfo);
                index += 1;
                written[i] = buffer.buffer;
            }
            vkUpdateDescriptorSets(state.device.logical, writes, null);
        }
    }

    private void createPipelineLayout(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);

            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(5, stack);
            bindings.get(0)
                    .binding(ShaderBindings.Scene.UNIFORMS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1)
                    // Coverage volumes' fragments project where they stop light, for its depth
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT);
            bindings.get(1)
                    .binding(ShaderBindings.Scene.MODEL_MATRICES_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT);
            bindings.get(2)
                    .binding(ShaderBindings.Scene.MATERIALS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT);
            bindings.get(3)
                    .binding(ShaderBindings.Scene.VISIBLE_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT);
            bindings.get(4)
                    .binding(ShaderBindings.Scene.PREVIOUS_MATRICES_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT);

            // Each frame has its own set, only updated once the GPU is done with that frame
            VkDescriptorSetLayoutCreateInfo descriptorSetLayoutCreateInfo =
                    VkDescriptorSetLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pBindings(bindings);
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical, descriptorSetLayoutCreateInfo, null, longOutput));
            descriptorSetLayout = longOutput.get(0);

            // Only level of detail clusters read the first: where the camera is for each world.
            // Sections' cut out blocks read the second: their hand over to volume bricks.
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(2, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT)
                    .offset(0)
                    .size(ShaderBindings.Scene.LOD_PUSH_CONSTANTS_SIZE);
            pushConstantRanges
                    .get(1)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(ShaderBindings.Scene.PUSH_CONSTANT_VOLUME_FADE_OFFSET)
                    .size(
                            ShaderBindings.Scene.PUSH_CONSTANTS_SIZE
                                    - ShaderBindings.Scene.PUSH_CONSTANT_VOLUME_FADE_OFFSET);
            VkPipelineLayoutCreateInfo pipelineLayoutCreateInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(
                                            descriptorSetLayout,
                                            state.bindlessTextures.getDescriptorSetLayout()))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical, pipelineLayoutCreateInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);

            createDescriptorSets(state, stack);
        }
    }

    /**
     * Create the descriptor pool and a set per frame, and point the sets at the uniform buffers,
     * which never change.
     *
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     */
    private void createDescriptorSets(@NonNull VulkanState state, @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);

        VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
        poolSizes
                .get(0)
                .type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                .descriptorCount(GraphicsManager.MAX_FRAMES_IN_FLIGHT);
        poolSizes
                .get(1)
                .type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                .descriptorCount(STORAGE_BINDINGS.length * GraphicsManager.MAX_FRAMES_IN_FLIGHT);
        VkDescriptorPoolCreateInfo descriptorPoolCreateInfo =
                VkDescriptorPoolCreateInfo.calloc(stack)
                        .sType$Default()
                        .maxSets(GraphicsManager.MAX_FRAMES_IN_FLIGHT)
                        .pPoolSizes(poolSizes);
        checkError(
                vkCreateDescriptorPool(
                        state.device.logical, descriptorPoolCreateInfo, null, longOutput));
        descriptorPool = longOutput.get(0);

        LongBuffer setLayouts = stack.callocLong(GraphicsManager.MAX_FRAMES_IN_FLIGHT);
        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            setLayouts.put(i, descriptorSetLayout);
        }
        VkDescriptorSetAllocateInfo descriptorSetAlloc =
                VkDescriptorSetAllocateInfo.calloc(stack)
                        .sType$Default()
                        .descriptorPool(descriptorPool)
                        .pSetLayouts(setLayouts);
        checkError(
                vkAllocateDescriptorSets(state.device.logical, descriptorSetAlloc, descriptorSets));

        VkWriteDescriptorSet.Buffer writes =
                VkWriteDescriptorSet.calloc(GraphicsManager.MAX_FRAMES_IN_FLIGHT, stack);
        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
            bufferInfo
                    .get(0)
                    .buffer(state.perFrameData[i].sceneUniforms.buffer)
                    .offset(0)
                    .range(VK_WHOLE_SIZE);
            writes.get(i)
                    .sType$Default()
                    .dstSet(descriptorSets[i])
                    .dstBinding(ShaderBindings.Scene.UNIFORMS_BINDING)
                    .descriptorCount(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .pBufferInfo(bufferInfo);
        }
        vkUpdateDescriptorSets(state.device.logical, writes, null);
    }

    /**
     * Describe the vertex format a pipeline reads.
     *
     * @param baked Whether it is the baked format rather than the full one.
     * @param stack The stack to allocate on.
     * @return The attributes, read from binding 0.
     */
    static VkVertexInputAttributeDescription.Buffer skinnedVertexAttributes(
            @NonNull MemoryStack stack) {
        VkVertexInputAttributeDescription.Buffer standard = vertexAttributes(false, stack);
        VkVertexInputAttributeDescription.Buffer attributes =
                VkVertexInputAttributeDescription.calloc(standard.capacity() + 3, stack);
        for (int i = 0; i < standard.capacity(); ++i) {
            attributes.get(i).set(standard.get(i));
        }
        // See skinning.glsl: bones, weights and region, at locations 5 to 7
        final int[] formats = {
            VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R32_UINT
        };
        final int[] offsets = {
            SkinnedVertex.JOINTS_OFFSET, SkinnedVertex.WEIGHTS_OFFSET, SkinnedVertex.REGION_OFFSET
        };
        for (int i = 0; i < formats.length; ++i) {
            attributes
                    .get(standard.capacity() + i)
                    .binding(0)
                    .location(SKINNED_FIRST_LOCATION + i)
                    .format(formats[i])
                    .offset(offsets[i]);
        }
        return attributes;
    }

    /** The location of the first skinning attribute, the bones, see skinning.glsl. */
    static final int SKINNED_FIRST_LOCATION = 5;

    /**
     * The vertex attributes of the standard or baked vertex format.
     *
     * @param baked Whether it is the baked format.
     * @param stack The stack to allocate on.
     * @return The attributes.
     */
    static VkVertexInputAttributeDescription.Buffer vertexAttributes(
            boolean baked, @NonNull MemoryStack stack) {
        if (baked) {
            // See BakedVertex: steps and user data, octahedral normal and tangent, half UV,
            // material and flags
            final int[] formats = {
                VK_FORMAT_R16G16B16A16_SINT,
                VK_FORMAT_R16G16_SNORM,
                VK_FORMAT_R16G16_SNORM,
                VK_FORMAT_R16G16_SFLOAT,
                VK_FORMAT_R16G16_UINT
            };
            final int[] offsets = {
                BakedVertex.POSITION_OFFSET,
                BakedVertex.NORMAL_OFFSET,
                BakedVertex.TANGENT_OFFSET,
                BakedVertex.UV_OFFSET,
                BakedVertex.MATERIAL_OFFSET
            };
            VkVertexInputAttributeDescription.Buffer attributes =
                    VkVertexInputAttributeDescription.calloc(formats.length, stack);
            for (int i = 0; i < formats.length; i++) {
                attributes.get(i).binding(0).location(i).format(formats[i]).offset(offsets[i]);
            }
            return attributes;
        }
        // Position, normal, tangent, bitangent, texture coordinates
        final int[] componentCounts = {3, 3, 3, 3, 2};
        VkVertexInputAttributeDescription.Buffer attributes =
                VkVertexInputAttributeDescription.calloc(componentCounts.length, stack);
        int offset = 0;
        for (int i = 0; i < componentCounts.length; i++) {
            attributes
                    .get(i)
                    .binding(0)
                    .location(i)
                    .format(
                            componentCounts[i] == 3
                                    ? VK_FORMAT_R32G32B32_SFLOAT
                                    : VK_FORMAT_R32G32_SFLOAT)
                    .offset(offset);
            offset += componentCounts[i] * Float.BYTES;
        }
        return attributes;
    }

    /**
     * Describe a coverage volume brick box's corners, see LodVertex#putVolume: grid position, the
     * brick's voxel size, which corner, the brick's slot.
     *
     * @param stack The stack to allocate on.
     * @return The attributes, read from binding 0.
     */
    static VkVertexInputAttributeDescription.Buffer volumeVertexAttributes(
            @NonNull MemoryStack stack) {
        final int[] formats = {
            VK_FORMAT_R32G32B32_SINT, VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32_UINT, VK_FORMAT_R32_UINT
        };
        final int[] offsets = {
            LodVertex.POSITION_OFFSET,
            LodVertex.NORMAL_OFFSET,
            LodVertex.TANGENT_OFFSET,
            LodVertex.UV_OFFSET
        };
        VkVertexInputAttributeDescription.Buffer attributes =
                VkVertexInputAttributeDescription.calloc(formats.length, stack);
        for (int i = 0; i < formats.length; ++i) {
            attributes.get(i).binding(0).location(i).format(formats[i]).offset(offsets[i]);
        }
        return attributes;
    }

    /**
     * Describe the level of detail vertex format, see LodVertex: grid position, material and flags,
     * then a textured triangle's normal, tangent and texture coordinates.
     *
     * @param stack The stack to allocate on.
     * @return The attributes, read from binding 0.
     */
    static VkVertexInputAttributeDescription.Buffer lodVertexAttributes(
            @NonNull MemoryStack stack) {
        final int[] formats = {
            VK_FORMAT_R32G32B32_SINT,
            VK_FORMAT_R16G16_UINT,
            VK_FORMAT_R16G16_SNORM,
            VK_FORMAT_R16G16_SNORM,
            VK_FORMAT_R16G16_SFLOAT,
            // The same bytes whole, for an averaged vertex's color and values
            VK_FORMAT_R32_UINT,
            VK_FORMAT_R32_UINT
        };
        final int[] offsets = {
            LodVertex.POSITION_OFFSET,
            LodVertex.MATERIAL_OFFSET,
            LodVertex.NORMAL_OFFSET,
            LodVertex.TANGENT_OFFSET,
            LodVertex.UV_OFFSET,
            LodVertex.TANGENT_OFFSET,
            LodVertex.UV_OFFSET
        };
        VkVertexInputAttributeDescription.Buffer attributes =
                VkVertexInputAttributeDescription.calloc(formats.length, stack);
        for (int i = 0; i < formats.length; i++) {
            attributes.get(i).binding(0).location(i).format(formats[i]).offset(offsets[i]);
        }
        return attributes;
    }

    /**
     * Copy a shader's stages, setting the fragment shader's {@code ALPHA_TEST}, {@code TRIPLANAR}
     * and {@code VOLUME_FADE} specialization constants.
     *
     * @param shader The shader.
     * @param alphaTest Whether to drop pixels the texture's alpha cuts out.
     * @param triplanar Whether its texture coordinates are unwrapped projections.
     * @param volumeFade Whether it draws sections' cut out blocks, which hand over to volume
     *     bricks.
     * @param stack The stack to allocate on.
     * @return The stages for the pipeline.
     */
    private static VkPipelineShaderStageCreateInfo.Buffer stages(
            @NonNull ShaderVulkan shader,
            boolean alphaTest,
            boolean triplanar,
            boolean volumeFade,
            boolean tinted,
            @NonNull MemoryStack stack) {
        final int count = shader.shaderModules.length;
        VkPipelineShaderStageCreateInfo.Buffer stages =
                VkPipelineShaderStageCreateInfo.calloc(count, stack);
        for (int i = 0; i < count; ++i) {
            stages.get(i).set(shader.shaderStages.get(i));
        }
        VkSpecializationMapEntry.Buffer entries = VkSpecializationMapEntry.calloc(4, stack);
        entries.get(0).constantID(ALPHA_TEST_CONSTANT_ID).offset(0).size(Integer.BYTES);
        entries.get(1).constantID(TRIPLANAR_CONSTANT_ID).offset(Integer.BYTES).size(Integer.BYTES);
        entries.get(2)
                .constantID(VOLUME_FADE_CONSTANT_ID)
                .offset(2 * Integer.BYTES)
                .size(Integer.BYTES);
        entries.get(3).constantID(TINTED_CONSTANT_ID).offset(3 * Integer.BYTES).size(Integer.BYTES);
        final ByteBuffer data = stack.malloc(4 * Integer.BYTES);
        data.putInt(0, alphaTest ? 1 : 0);
        data.putInt(Integer.BYTES, triplanar ? 1 : 0);
        data.putInt(2 * Integer.BYTES, volumeFade ? 1 : 0);
        data.putInt(3 * Integer.BYTES, tinted ? 1 : 0);
        VkSpecializationInfo specialization =
                VkSpecializationInfo.calloc(stack).pMapEntries(entries).pData(data);
        for (int i = 0; i < count; ++i) {
            if (stages.get(i).stage() == VK_SHADER_STAGE_FRAGMENT_BIT) {
                stages.get(i).pSpecializationInfo(specialization);
            }
        }
        return stages;
    }

    /**
     * Create one of the scene pipelines.
     *
     * @param state The Vulkan state.
     * @param shader The shader.
     * @param format The vertex format it reads.
     * @param wireframe Whether to draw wireframes.
     * @param alphaTest Whether to drop pixels the texture's alpha cuts out.
     * @return The VkPipeline.
     */
    private long createPipeline(
            @NonNull VulkanState state,
            @NonNull ShaderVulkan shader,
            @NonNull VertexFormat format,
            boolean wireframe,
            boolean alphaTest) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);

            VkVertexInputAttributeDescription.Buffer vertexAttributes =
                    switch (format) {
                        case LOD -> lodVertexAttributes(stack);
                        case VOLUME -> volumeVertexAttributes(stack);
                        case SKINNED -> skinnedVertexAttributes(stack);
                        case PATCH -> VkVertexInputAttributeDescription.calloc(0, stack);
                        default -> vertexAttributes(format == VertexFormat.BAKED, stack);
                    };
            VkVertexInputBindingDescription.Buffer vertexBindings =
                    VkVertexInputBindingDescription.calloc(1, stack);
            vertexBindings
                    .get(0)
                    .binding(0)
                    .stride(
                            switch (format) {
                                case STANDARD -> MeshData.VERTEX_SIZE_IN_BYTES;
                                case BAKED -> BakedVertex.SIZE;
                                case LOD, VOLUME -> LodVertex.SIZE;
                                case SKINNED -> SkinnedVertex.SIZE;
                                case PATCH -> 0;
                            })
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

            // A patch makes its vertices from its indices, and reads no buffer
            VkPipelineVertexInputStateCreateInfo vertexInputStateCreateInfo =
                    VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            if (format != VertexFormat.PATCH) {
                vertexInputStateCreateInfo
                        .pVertexBindingDescriptions(vertexBindings)
                        .pVertexAttributeDescriptions(vertexAttributes);
            }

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

            // OpenGL's default depth function
            VkPipelineDepthStencilStateCreateInfo depthStencilState =
                    VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .depthTestEnable(true)
                            .depthWriteEnable(true)
                            .depthCompareOp(VK_COMPARE_OP_LESS);

            VkPipelineRenderingCreateInfo renderingCreateInfo =
                    VkPipelineRenderingCreateInfo.calloc(stack)
                            .sType$Default()
                            .pColorAttachmentFormats(
                                    stack.ints(
                                            PipelineManagerVulkan.GBUFFER_COLOR_FORMAT,
                                            PipelineManagerVulkan.GBUFFER_COLOR_FORMAT,
                                            PipelineManagerVulkan.GBUFFER_COLOR_FORMAT,
                                            PipelineManagerVulkan.GBUFFER_MATERIAL_FORMAT,
                                            PipelineManagerVulkan.GBUFFER_EMISSION_FORMAT,
                                            PipelineManagerVulkan.GBUFFER_MOTION_FORMAT))
                            .depthAttachmentFormat(PipelineManagerVulkan.DEPTH_FORMAT);

            // No blending, like OpenGL during the scene pass
            VkPipelineColorBlendAttachmentState.Buffer blendAttachments =
                    VkPipelineColorBlendAttachmentState.calloc(GBuffer.TEXTURE_COUNT, stack);
            // Only meshes that can move write motion; the rest leave it cleared to still
            final boolean moves = format == VertexFormat.STANDARD || format == VertexFormat.SKINNED;
            for (int i = 0; i < GBuffer.TEXTURE_COUNT; i++) {
                blendAttachments
                        .get(i)
                        .colorWriteMask(
                                i == GBuffer.MOTION && !moves
                                        ? 0
                                        : VK_COLOR_COMPONENT_R_BIT
                                                | VK_COLOR_COMPONENT_G_BIT
                                                | VK_COLOR_COMPONENT_B_BIT
                                                | VK_COLOR_COMPONENT_A_BIT);
            }
            VkPipelineColorBlendStateCreateInfo colorBlendState =
                    VkPipelineColorBlendStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .pAttachments(blendAttachments);

            // Back face culling with counter-clockwise front faces like OpenGL. The flipped
            // viewport keeps the winding the same as OpenGL.
            VkPipelineRasterizationStateCreateInfo rasterizationState =
                    VkPipelineRasterizationStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .polygonMode(wireframe ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL)
                            // A volume's boxes by their front faces too: they are only drawn far
                            // off, so the camera is never inside one, and the walk's depth is
                            // then never in front of the face's, which lets the depth test drop
                            // boxes behind what is drawn before their walks run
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
                    .pStages(
                            stages(
                                    shader,
                                    alphaTest,
                                    format == VertexFormat.LOD,
                                    alphaTest && format == VertexFormat.BAKED,
                                    format == VertexFormat.SKINNED,
                                    stack))
                    .pVertexInputState(vertexInputStateCreateInfo)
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

    /**
     * The layout of this stage's per-frame descriptor set, for stages that read the same inputs.
     *
     * @return The VkDescriptorSetLayout.
     */
    public long getDescriptorSetLayout() {
        return descriptorSetLayout;
    }

    /**
     * This stage's descriptor set for a frame, written when the stage renders that frame.
     *
     * @param frameIndex The frame in flight.
     * @return The VkDescriptorSet.
     */
    public long getDescriptorSet(int frameIndex) {
        return descriptorSets[frameIndex];
    }

    /** Kept for vertexOffsets, zeroed each use; only read while recording. */
    private static final LongBuffer KEPT_VERTEX_OFFSETS = org.lwjgl.BufferUtils.createLongBuffer(1);

    /** Kept for vertexBuffers, zeroed each use; only read while recording. */
    private static final LongBuffer KEPT_VERTEX_BUFFERS = org.lwjgl.BufferUtils.createLongBuffer(1);

    /** Kept for fade: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_FADE = Commands.keptBuffer(4 * Float.BYTES);
}
