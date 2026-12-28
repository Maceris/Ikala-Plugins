package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.AtmosphereMath;
import com.ikalagaming.graphics.vulkan.CloudDrift;
import com.ikalagaming.graphics.vulkan.CloudMath;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.Environment;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector2dc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

/**
 * Works out the light the sky gives, see {@link Environment}, when the sky changed: captures the
 * skybox into the source cube, fills in its levels, prefilters each level of the environment cube
 * and takes the harmonics. Costs nothing on frames the sky stays the same.
 *
 * <p>With a physical sky, it also fills the atmosphere's tables (see {@code atmosphere.comp}): the
 * transmittance and multiple scattering ones once, and the sky view one every frame, which the
 * skybox stage draws the sky from. The cubes follow the physical sky a step of the sun's direction
 * and the camera's height at a time, see {@link AtmosphereMath#steps}.
 */
@Slf4j
public class EnvironmentUpdate implements RenderStage {

    /** The shader to run. */
    @NonNull private final ShaderVulkan shader;

    /** The shader that fills the physical sky's tables. */
    @NonNull private final ShaderVulkan atmosphereShader;

    /** The shader that fills the clouds' noise. */
    @NonNull private final ShaderVulkan cloudNoiseShader;

    /** Fills the clouds' noise, with the capture's layout. */
    private final ComputePass cloudNoisePass = new ComputePass();

    /** Fills the atmosphere's tables, with the capture's layout. */
    private final ComputePass atmospherePass = new ComputePass();

    /** Captures and filters the sky. */
    private final ComputePass capturePass = new ComputePass();

    /** The cloud noise shader's workgroup size along each side. Match cloud_noise.comp. */
    private static final int CLOUD_NOISE_GROUP = 4;

    /** How many steps {@link Environment#takeChange} compares. */
    private static final int STEP_COUNT = 3;

    /**
     * Set up the stage.
     *
     * @param shader The environment compute shader.
     * @param atmosphereShader The atmosphere compute shader.
     * @param cloudNoiseShader The cloud noise compute shader.
     */
    public EnvironmentUpdate(
            @NonNull ShaderVulkan shader,
            @NonNull ShaderVulkan atmosphereShader,
            @NonNull ShaderVulkan cloudNoiseShader) {
        this.shader = shader;
        this.atmosphereShader = atmosphereShader;
        this.cloudNoiseShader = cloudNoiseShader;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing the environment update");
        capturePass.create(
                state,
                shader,
                ShaderBindings.Environment.PUSH_CONSTANTS_SIZE,
                state.environment.getSetLayout(),
                state.bindlessTextures.getDescriptorSetLayout());
        atmospherePass.createSharing(state, atmosphereShader, capturePass);
        cloudNoisePass.createSharing(state, cloudNoiseShader, capturePass);
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        atmospherePass.destroy(state);
        cloudNoisePass.destroy(state);
        capturePass.destroy(state);
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        if (scene == null || state.environment == null) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final PhysicalSky physical = scene.getPhysicalSky();
        final int skyTexture;
        int generation = 0;
        final int[] steps;
        final Vector3f sun;
        final double radius;
        if (physical != null) {
            sun =
                    AtmosphereMath.towardSun(
                            physical, scene.getSceneLights().getDirLight().getDirection());
            radius = AtmosphereMath.cameraRadius(physical, scene.getCamera().getPosition().y());
            fillTables(commandBuffer, state, physical, sun, radius);
            skyTexture = Environment.PHYSICAL_SKY;
            steps = AtmosphereMath.steps(sun, radius);
        } else {
            sun = new Vector3f(0, 1, 0);
            radius = AtmosphereMath.BOTTOM_RADIUS;
            final TextureHandle texture = scene.getSkyboxTexture();
            // Not until it is uploaded, or the default texture would be captured
            final boolean textured =
                    state.textureRegistry.isValid(texture)
                            && state.textureRegistry.isResident(texture);
            skyTexture = textured ? state.textureRegistry.slotOrDefault(texture) : -1;
            // A slot freed and used by another texture is another sky
            generation = textured ? texture.generation() : 0;
            // Kept: the environment reads them in the call below
            steps = stepScratch;
            java.util.Arrays.fill(steps, 0);
            steps[0] = scene.getSkyboxLayout().ordinal();
        }
        final Clouds clouds = physical != null ? scene.getClouds() : null;
        final boolean cloudy = clouds != null && clouds.visible();
        if (cloudy && !state.environment.isCloudsFilled()) {
            fillCloudNoise(commandBuffer, state);
        }
        final Vector2dc drift = CloudDrift.now(clouds);
        if (!state.environment.takeChange(
                skyTexture,
                generation,
                scene.getSkyboxDiffuse(),
                steps,
                CloudMath.captureKey(clouds, scene.getCamera().getPosition(), drift))) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Earlier frames' lighting may still be reading the cubes
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            capturePass.bind(commandBuffer);
            capturePass.bindSets(
                    commandBuffer,
                    0,
                    state.environment.getSet(),
                    state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.Environment.PUSH_CONSTANTS_SIZE);
            scene.getSkyboxDiffuse().get(ShaderBindings.Environment.SKY_COLOR_OFFSET, constants);
            constants.putInt(ShaderBindings.Environment.SKY_TEXTURE_OFFSET, skyTexture);
            new Vector4f(sun, (float) radius)
                    .get(ShaderBindings.Environment.SUN_AND_RADIUS_OFFSET, constants);
            constants.putInt(
                    ShaderBindings.Environment.LAYOUT_OFFSET, scene.getSkyboxLayout().ordinal());
            CloudMath.putLayer(
                    constants,
                    ShaderBindings.Environment.CLOUDS_OFFSET,
                    clouds,
                    scene.getCamera().getPosition(),
                    drift);
            if (cloudy) {
                // The sky is per unit of the sun's light times its strength
                constants.putFloat(
                        ShaderBindings.Environment.CLOUD_SUN_OFFSET,
                        1 / Math.max(physical.getStrength(), 1e-6f));
                constants.putFloat(
                        ShaderBindings.Environment.CLOUD_SUN_OFFSET + Float.BYTES,
                        1 / Math.max(physical.getStrength(), 1e-6f));
                constants.putFloat(
                        ShaderBindings.Environment.CLOUD_SUN_OFFSET + 2 * Float.BYTES,
                        1 / Math.max(physical.getStrength(), 1e-6f));
            }

            // The sky into the first level, then each level from the one before
            for (int level = 0; level < Environment.SOURCE_LEVELS; ++level) {
                dispatch(
                        commandBuffer,
                        constants,
                        level == 0
                                ? ShaderBindings.Environment.MODE_CAPTURE
                                : ShaderBindings.Environment.MODE_DOWNSAMPLE,
                        level,
                        0);
                Commands.memoryBarrier(
                        commandBuffer,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            }

            // Every level of the environment and the harmonics read only the finished source
            for (int level = 0; level < Environment.ENVIRONMENT_LEVELS; ++level) {
                dispatch(
                        commandBuffer,
                        constants,
                        ShaderBindings.Environment.MODE_PREFILTER,
                        level,
                        (float) level / (Environment.ENVIRONMENT_LEVELS - 1));
            }
            constants.putInt(
                    ShaderBindings.Environment.MODE_OFFSET,
                    ShaderBindings.Environment.MODE_HARMONICS);
            capturePass.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, 1, 1, 1);

            // The lighting reads them from here on
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        }
    }

    /**
     * Fill the physical sky's tables: the transmittance and multiple scattering ones the first
     * time, the sky view one every frame, for where the sun and the camera are now.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param physical The physical sky.
     * @param sun Toward the sun.
     * @param radius The camera's distance from the planet's center, in kilometers.
     */
    private void fillTables(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull PhysicalSky physical,
            @NonNull Vector3f sun,
            double radius) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Last frame's sky may still be drawing from the sky view table
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            atmospherePass.bind(commandBuffer);
            atmospherePass.bindSets(
                    commandBuffer,
                    0,
                    state.environment.getSet(),
                    state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.Environment.PUSH_CONSTANTS_SIZE);
            new Vector4f(sun, (float) radius)
                    .get(ShaderBindings.Atmosphere.SUN_AND_RADIUS_OFFSET, constants);
            new Vector4f(physical.getGroundAlbedo(), 1)
                    .get(ShaderBindings.Atmosphere.GROUND_ALBEDO_OFFSET, constants);
            if (!state.environment.isTablesFilled()) {
                // The multiple scattering table reads the transmittance one
                dispatchTable(
                        commandBuffer,
                        constants,
                        ShaderBindings.Atmosphere.MODE_TRANSMITTANCE,
                        Environment.TRANSMITTANCE);
                Commands.memoryBarrier(
                        commandBuffer,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
                dispatchTable(
                        commandBuffer,
                        constants,
                        ShaderBindings.Atmosphere.MODE_MULTIPLE_SCATTERING,
                        Environment.MULTIPLE_SCATTERING);
                Commands.memoryBarrier(
                        commandBuffer,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                        VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
                state.environment.setTablesFilled(true);
            }
            dispatchTable(
                    commandBuffer,
                    constants,
                    ShaderBindings.Atmosphere.MODE_SKY_VIEW,
                    Environment.SKY_VIEW);
            // The capture and the skybox read it
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        }
    }

    /**
     * Fill the clouds' noises, once: the shape, detail and weather noise, see {@code
     * cloud_noise.comp}.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     */
    private void fillCloudNoise(
            @NonNull VkCommandBuffer commandBuffer, @NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            cloudNoisePass.bind(commandBuffer);
            cloudNoisePass.bindSets(
                    commandBuffer,
                    0,
                    state.environment.getSet(),
                    state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.Environment.PUSH_CONSTANTS_SIZE);
            for (int noise = 0; noise < Environment.CLOUD_SIZES.length; ++noise) {
                constants.putInt(0, noise);
                cloudNoisePass.push(commandBuffer, constants);
                final int groups = Environment.CLOUD_SIZES[noise] / CLOUD_NOISE_GROUP;
                vkCmdDispatch(
                        commandBuffer,
                        groups,
                        groups,
                        noise == Environment.CLOUD_WEATHER ? 1 : groups);
            }
            // Everything that sees clouds samples them from here on
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        }
        state.environment.setCloudsFilled(true);
    }

    /**
     * Fill one of the physical sky's tables.
     *
     * @param commandBuffer The command buffer.
     * @param constants The push constants, with the sun and ground filled in.
     * @param mode Which table.
     * @param table The table's index in {@link Environment#TABLE_WIDTHS}.
     */
    private void dispatchTable(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull ByteBuffer constants,
            int mode,
            int table) {
        constants.putInt(ShaderBindings.Atmosphere.MODE_OFFSET, mode);
        atmospherePass.push(commandBuffer, constants);
        final int group = ShaderBindings.Environment.WORKGROUP_SIZE;
        vkCmdDispatch(
                commandBuffer,
                (Environment.TABLE_WIDTHS[table] + group - 1) / group,
                (Environment.TABLE_HEIGHTS[table] + group - 1) / group,
                1);
    }

    /**
     * Run one pass over one level of a cube, each workgroup a block of one face.
     *
     * @param commandBuffer The command buffer.
     * @param constants The push constants, with the sky filled in.
     * @param mode Which pass.
     * @param level The level written.
     * @param roughness The roughness of that level, for prefiltering.
     */
    private void dispatch(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull ByteBuffer constants,
            int mode,
            int level,
            float roughness) {
        constants.putInt(ShaderBindings.Environment.MODE_OFFSET, mode);
        constants.putInt(ShaderBindings.Environment.LEVEL_OFFSET, level);
        constants.putFloat(ShaderBindings.Environment.ROUGHNESS_OFFSET, roughness);
        capturePass.push(commandBuffer, constants);
        final int size = Math.max(Environment.SIZE >> level, 1);
        final int groups =
                (size + ShaderBindings.Environment.WORKGROUP_SIZE - 1)
                        / ShaderBindings.Environment.WORKGROUP_SIZE;
        vkCmdDispatch(commandBuffer, groups, groups, Environment.FACES);
    }

    /** The steps of a sky without a physical sky, kept. Render thread. */
    private final int[] stepScratch = new int[STEP_COUNT];
}
