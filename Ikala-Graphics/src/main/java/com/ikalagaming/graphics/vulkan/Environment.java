package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import org.joml.Vector4fc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

/**
 * The light the sky gives, for image-based lighting: the sky captured into a cube map, its GGX
 * prefiltered levels for specular reflections by roughness, and its first 9 spherical harmonics
 * coefficients for diffuse light. The sky is at infinity, so none of it depends on where a view's
 * camera is, only on its sky: each view drawn recently keeps its own set, worked out again only
 * when its sky changes (see {@code EnvironmentUpdate}), so previews with different skies don't
 * recompute the sky each time the drawn view changes. {@link #takeChange} picks the drawn view's
 * slot: views with the same sky share one.
 *
 * <p>Everything is the sky's own radiance in linear light. The light stage scales it so its average
 * matches the ambient light's color times its intensity: a sky of one color lights as the ambient
 * light alone did, and a textured one sends more light from where it is brighter.
 *
 * <p>Two cube images, each {@link #SIZE} texels a face: the source, the sky as captured with a mip
 * chain to filter from, and the environment, whose level {@code m} is the source convolved with the
 * GGX lobe of roughness {@code m / (ENVIRONMENT_LEVELS - 1)}. Both stay in the general layout,
 * written through storage views of each level and read through cube views, in one set the compute
 * passes and the lighting share.
 *
 * <p>The sky is the skybox, its texture or its color, or a physical sky (see {@link
 * com.ikalagaming.graphics.scene.PhysicalSky}), whose three tables live here too: transmittance
 * through the atmosphere, its multiple scattering, both filled once, and the sky's light toward
 * every direction from the camera, filled every frame the physical sky is on, see {@code
 * atmosphere.comp}. Render thread only.
 *
 * <p>The clouds' noise lives here too, filled once by {@code cloud_noise.comp} the first time
 * clouds are drawn (see {@link com.ikalagaming.graphics.scene.Clouds}), and read through the same
 * set by everything that sees clouds: the sky, its capture here, their shadow and the fog.
 */
public class Environment {

    /** The width and height of each face of both cubes, in texels. */
    public static final int SIZE = 128;

    /** The source cube's levels, down to one texel. Mirrors environment.comp. */
    public static final int SOURCE_LEVELS = 8;

    /**
     * The environment cube's levels, from mirror to fully rough. Mirrors environment.comp and
     * {@code ENVIRONMENT_LEVELS} in lighting.glsl.
     */
    public static final int ENVIRONMENT_LEVELS = 6;

    /**
     * The source level the harmonics are taken from, 16 texels a face. Mirrors environment.comp.
     */
    public static final int HARMONICS_LEVEL = 3;

    /** How many spherical harmonics coefficients there are, up to the second band. */
    public static final int HARMONICS_COUNT = 9;

    /** The format of both cubes. */
    public static final int FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /** Faces of a cube. */
    public static final int FACES = 6;

    /** The binding of the source's levels, as storage images. */
    public static final int SOURCE_LEVELS_BINDING = 0;

    /** The binding of the environment's levels, as storage images. */
    public static final int ENVIRONMENT_LEVELS_BINDING = 1;

    /** The binding of the source cube, sampled. */
    public static final int SOURCE_CUBE_BINDING = 2;

    /** The binding of the environment cube, sampled. */
    public static final int ENVIRONMENT_CUBE_BINDING = 3;

    /** The binding of the harmonics coefficients, a vec4 each. */
    public static final int HARMONICS_BINDING = 4;

    /** The first binding of the physical sky's tables as storage images, one each. */
    public static final int TABLES_STORAGE_BINDING = 5;

    /** The first binding of the physical sky's tables, sampled, one each. */
    public static final int TABLES_SAMPLED_BINDING = 8;

    /** The transmittance table, among the tables. */
    public static final int TRANSMITTANCE = 0;

    /** The multiple scattering table, among the tables. */
    public static final int MULTIPLE_SCATTERING = 1;

    /** The sky view table, among the tables. */
    public static final int SKY_VIEW = 2;

    /** Each table's width, by table. Mirrors atmosphere.glsl. */
    public static final int[] TABLE_WIDTHS = {256, 32, 192};

    /** Each table's height, by table. Mirrors atmosphere.glsl. */
    public static final int[] TABLE_HEIGHTS = {64, 32, 108};

    /** The first binding of the clouds' noise as storage images: shape, detail and weather. */
    public static final int CLOUD_STORAGE_BINDING = 11;

    /** The first binding of the clouds' noise, sampled, repeating. */
    public static final int CLOUD_SAMPLED_BINDING = 14;

    /** The clouds' shape noise, among their noises, a 3D image. */
    public static final int CLOUD_SHAPE = 0;

    /** The clouds' detail noise, among their noises, a 3D image. */
    public static final int CLOUD_DETAIL = 1;

    /** The clouds' weather noise, among their noises, a 2D image. */
    public static final int CLOUD_WEATHER = 2;

    /** Each cloud noise's size along each side. Mirrors cloud_noise.comp. */
    public static final int[] CLOUD_SIZES = {128, 32, 256};

    /** The clouds' noises' format. */
    public static final int CLOUD_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;

    /** The sky texture slot that stands for the physical sky. */
    public static final int PHYSICAL_SKY = -2;

    /** How many views keep sky lighting of their own at once. */
    public static final int SLOTS = 4;

    /** How many tables there are. */
    private static final int TABLES = 3;

    /** The size of the harmonics buffer. */
    private static final int HARMONICS_SIZE = HARMONICS_COUNT * 4 * Float.BYTES;

    /** How many cloud noises there are. */
    private static final int CLOUD_NOISES = 3;

    /** Bindings in the set. */
    private static final int BINDINGS = 5 + 2 * TABLES + 2 * CLOUD_NOISES;

    /** The clouds' noises. */
    private final long[] cloudImages = new long[CLOUD_NOISES];

    /** Their allocations. */
    private final long[] cloudAllocations = new long[CLOUD_NOISES];

    /** Their views. */
    private final long[] cloudViews = new long[CLOUD_NOISES];

    /** Filters between the clouds' noise's texels, repeating across its edges. */
    private final long cloudSampler;

    /**
     * Whether the clouds' noise is filled, which only has to happen once. -- GETTER -- Whether it
     * is filled. -- SETTER -- Note it filled.
     *
     * @param cloudsFilled Whether it is filled.
     * @return Whether it is filled.
     */
    @Getter @Setter private boolean cloudsFilled;

    /** The physical sky's tables, shared by every view: two filled once, one every frame. */
    private final long[] tableImages = new long[TABLES];

    /** Their allocations. */
    private final long[] tableAllocations = new long[TABLES];

    /** Their views. */
    private final long[] tableViews = new long[TABLES];

    /**
     * Whether the transmittance and multiple scattering tables are filled, which only has to happen
     * once. -- GETTER -- Whether they are filled. -- SETTER -- Note them filled.
     *
     * @param tablesFilled Whether they are filled.
     * @return Whether they are filled.
     */
    @Getter @Setter private boolean tablesFilled;

    /** Filters between texels and levels. */
    private final long sampler;

    /**
     * The set's layout, the same for every view's set. -- GETTER -- The set's layout.
     *
     * @return The VkDescriptorSetLayout.
     */
    @Getter private final long setLayout;

    /** Where the sets come from. */
    private final long descriptorPool;

    /**
     * Each view's sky lighting, kept for the views drawn most recently, so switching between
     * previews with different skies doesn't capture and filter the sky again.
     */
    private final Slot[] slots = new Slot[SLOTS];

    /** The view being drawn's slot. */
    private Slot selected;

    /** Which slot each sky uses. */
    private final ViewSlots<SkyKey> assignment = new ViewSlots<>(SLOTS);

    /**
     * A sky a slot's cubes are made from: views with the same sky share them.
     *
     * @param texture The skybox texture's bindless slot, -1 for its color, or {@link
     *     #PHYSICAL_SKY}.
     * @param generation The texture's generation, as a slot is used again by another texture.
     * @param red The skybox color's red, when it has no texture.
     * @param green Its green.
     * @param blue Its blue.
     * @param alpha Its alpha.
     * @param step0 The physical sky's first step, or the skybox layout.
     * @param step1 Its second step.
     * @param step2 Its third step.
     * @param clouds The clouds' key, see {@code CloudMath#captureKey}, 0 for none.
     */
    private record SkyKey(
            int texture,
            int generation,
            float red,
            float green,
            float blue,
            float alpha,
            int step0,
            int step1,
            int step2,
            int clouds) {}

    /**
     * Times the sky was captured and filtered, in any view. -- GETTER -- Times the sky was
     * captured.
     *
     * @return The count.
     */
    @Getter private long updates;

    /** One view's sky lighting: its cubes, harmonics and set, and which sky they hold. */
    private static final class Slot {
        /** The source cube. */
        long sourceImage;

        /** Its allocation. */
        long sourceAllocation;

        /** The environment cube. */
        long environmentImage;

        /** Its allocation. */
        long environmentAllocation;

        /** A cube view of each, all levels: source, then environment. */
        final long[] cubeViews = new long[2];

        /** A view of each level of the source, as an array of its faces. */
        final long[] sourceLevelViews = new long[SOURCE_LEVELS];

        /** A view of each level of the environment, as an array of its faces. */
        final long[] environmentLevelViews = new long[ENVIRONMENT_LEVELS];

        /** The harmonics coefficients. */
        SharedBuffer harmonics;

        /** The set, for the compute passes and the lighting. */
        long set;
    }

    /**
     * Make the cubes, empty, and their set.
     *
     * @param state The Vulkan state.
     */
    public Environment(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            for (int table = 0; table < TABLES; ++table) {
                tableImages[table] =
                        createTable(
                                state,
                                TABLE_WIDTHS[table],
                                TABLE_HEIGHTS[table],
                                longOutput,
                                stack);
                tableAllocations[table] = longOutput.get(0);
                tableViews[table] = createTableView(state, tableImages[table], stack);
            }
            for (int noise = 0; noise < CLOUD_NOISES; ++noise) {
                cloudImages[noise] = createCloudNoise(state, noise, longOutput, stack);
                cloudAllocations[noise] = longOutput.get(0);
                cloudViews[noise] = createCloudView(state, noise, cloudImages[noise], stack);
            }
            for (int i = 0; i < SLOTS; ++i) {
                slots[i] = createSlot(state, longOutput, stack);
            }

            VkSamplerCreateInfo samplerInfo =
                    VkSamplerCreateInfo.calloc(stack)
                            .sType$Default()
                            .magFilter(VK_FILTER_LINEAR)
                            .minFilter(VK_FILTER_LINEAR)
                            .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                            .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .minLod(0)
                            .maxLod(SOURCE_LEVELS);
            checkError(vkCreateSampler(state.device.logical, samplerInfo, null, longOutput));
            sampler = longOutput.get(0);
            samplerInfo
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .maxLod(0);
            checkError(vkCreateSampler(state.device.logical, samplerInfo, null, longOutput));
            cloudSampler = longOutput.get(0);

            final int stages = VK_SHADER_STAGE_COMPUTE_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(BINDINGS, stack);
            bindings.get(0)
                    .binding(SOURCE_LEVELS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(SOURCE_LEVELS)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            bindings.get(1)
                    .binding(ENVIRONMENT_LEVELS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(ENVIRONMENT_LEVELS)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            bindings.get(2)
                    .binding(SOURCE_CUBE_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .stageFlags(stages);
            bindings.get(3)
                    .binding(ENVIRONMENT_CUBE_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .stageFlags(stages);
            bindings.get(4)
                    .binding(HARMONICS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(stages);
            for (int table = 0; table < TABLES; ++table) {
                bindings.get(5 + table)
                        .binding(TABLES_STORAGE_BINDING + table)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                bindings.get(5 + TABLES + table)
                        .binding(TABLES_SAMPLED_BINDING + table)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(stages);
            }
            for (int noise = 0; noise < CLOUD_NOISES; ++noise) {
                bindings.get(5 + 2 * TABLES + noise)
                        .binding(CLOUD_STORAGE_BINDING + noise)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                bindings.get(5 + 2 * TABLES + CLOUD_NOISES + noise)
                        .binding(CLOUD_SAMPLED_BINDING + noise)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(stages);
            }
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical,
                            VkDescriptorSetLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pBindings(bindings),
                            null,
                            longOutput));
            setLayout = longOutput.get(0);

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(3, stack);
            poolSizes
                    .get(0)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(
                            (SOURCE_LEVELS + ENVIRONMENT_LEVELS + TABLES + CLOUD_NOISES) * SLOTS);
            poolSizes
                    .get(1)
                    .type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount((2 + TABLES + CLOUD_NOISES) * SLOTS);
            poolSizes.get(2).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(SLOTS);
            checkError(
                    vkCreateDescriptorPool(
                            state.device.logical,
                            VkDescriptorPoolCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .maxSets(SLOTS)
                                    .pPoolSizes(poolSizes),
                            null,
                            longOutput));
            descriptorPool = longOutput.get(0);
            for (Slot slot : slots) {
                LongBuffer sets = stack.mallocLong(1);
                checkError(
                        vkAllocateDescriptorSets(
                                state.device.logical,
                                VkDescriptorSetAllocateInfo.calloc(stack)
                                        .sType$Default()
                                        .descriptorPool(descriptorPool)
                                        .pSetLayouts(stack.longs(setLayout)),
                                sets));
                slot.set = sets.get(0);
                writeSet(state, slot, stack);
            }
            selected = slots[0];
        }

        // Black until the first capture, in the general layout, where they stay
        state.immediateCommands.submit(
                state,
                commandBuffer -> {
                    try (MemoryStack stack = MemoryStack.stackPush()) {
                        for (Slot slot : slots) {
                            clearWhole(
                                    commandBuffer, slot.sourceImage, SOURCE_LEVELS, FACES, stack);
                            clearWhole(
                                    commandBuffer,
                                    slot.environmentImage,
                                    ENVIRONMENT_LEVELS,
                                    FACES,
                                    stack);
                            vkCmdFillBuffer(
                                    commandBuffer, slot.harmonics.buffer, 0, HARMONICS_SIZE, 0);
                        }
                        for (long table : tableImages) {
                            clearWhole(commandBuffer, table, 1, 1, stack);
                        }
                        for (long noise : cloudImages) {
                            clearWhole(commandBuffer, noise, 1, 1, stack);
                        }
                    }
                });
    }

    /**
     * Use the slot holding the view's sky, or if none does, the slot used longest ago, noting it as
     * holding this sky, to be captured now. Before any stage reads the set.
     *
     * @param skyTexture The skybox texture's bindless slot, -1 for its color, or {@link
     *     #PHYSICAL_SKY}.
     * @param generation The skybox texture's generation, or 0.
     * @param skyColor The skybox's color, used without a texture.
     * @param steps For the physical sky, the steps its sun's direction and the camera's altitude
     *     are in, three of them, so the cubes follow it a step at a time; for a skybox texture, its
     *     layout, then zeros.
     * @param clouds The clouds' key, which changes as they do enough to capture them again, 0 for
     *     none.
     * @return True if the cubes should be worked out again now.
     */
    public boolean takeChange(
            int skyTexture,
            int generation,
            @NonNull Vector4fc skyColor,
            int @NonNull [] steps,
            int clouds) {
        // The color only matters without a texture
        final boolean colored = skyTexture == -1;
        final float r = colored ? skyColor.x() : 0;
        final float g = colored ? skyColor.y() : 0;
        final float b = colored ? skyColor.z() : 0;
        final float a = colored ? skyColor.w() : 0;
        final int step0 = steps.length > 0 ? steps[0] : 0;
        final int step1 = steps.length > 1 ? steps[1] : 0;
        final int step2 = steps.length > 2 ? steps[2] : 0;
        // The last key again while nothing changed, as this is asked every frame
        SkyKey key = lastKey;
        if (key == null
                || key.texture() != skyTexture
                || key.generation() != generation
                || Float.compare(key.red(), r) != 0
                || Float.compare(key.green(), g) != 0
                || Float.compare(key.blue(), b) != 0
                || Float.compare(key.alpha(), a) != 0
                || key.step0() != step0
                || key.step1() != step1
                || key.step2() != step2
                || key.clouds() != clouds) {
            key = new SkyKey(skyTexture, generation, r, g, b, a, step0, step1, step2, clouds);
            lastKey = key;
        }
        selected = slots[assignment.select(key)];
        if (!assignment.taken()) {
            return false;
        }
        updates += 1;
        return true;
    }

    /** Forget what every slot's cubes hold, so they are worked out again when next drawn. */
    public void invalidate() {
        assignment.clear();
    }

    /**
     * The set of the view being drawn, for the compute passes and the lighting.
     *
     * @return The VkDescriptorSet.
     */
    public long getSet() {
        return selected.set;
    }

    /**
     * Make one view's cubes and harmonics.
     *
     * @param state The Vulkan state.
     * @param longOutput Scratch for handles.
     * @param stack The stack to allocate from.
     * @return The slot, without its set yet.
     */
    private static Slot createSlot(
            @NonNull VulkanState state,
            @NonNull LongBuffer longOutput,
            @NonNull MemoryStack stack) {
        final Slot slot = new Slot();
        slot.sourceImage = createCube(state, SOURCE_LEVELS, longOutput, stack);
        slot.sourceAllocation = longOutput.get(0);
        slot.environmentImage = createCube(state, ENVIRONMENT_LEVELS, longOutput, stack);
        slot.environmentAllocation = longOutput.get(0);
        slot.cubeViews[0] =
                createView(
                        state, slot.sourceImage, VK_IMAGE_VIEW_TYPE_CUBE, 0, SOURCE_LEVELS, stack);
        slot.cubeViews[1] =
                createView(
                        state,
                        slot.environmentImage,
                        VK_IMAGE_VIEW_TYPE_CUBE,
                        0,
                        ENVIRONMENT_LEVELS,
                        stack);
        for (int level = 0; level < SOURCE_LEVELS; ++level) {
            slot.sourceLevelViews[level] =
                    createView(
                            state, slot.sourceImage, VK_IMAGE_VIEW_TYPE_2D_ARRAY, level, 1, stack);
        }
        for (int level = 0; level < ENVIRONMENT_LEVELS; ++level) {
            slot.environmentLevelViews[level] =
                    createView(
                            state,
                            slot.environmentImage,
                            VK_IMAGE_VIEW_TYPE_2D_ARRAY,
                            level,
                            1,
                            stack);
        }
        slot.harmonics =
                SharedBuffer.allocateDeviceLocal(
                        HARMONICS_SIZE,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT);
        return slot;
    }

    /**
     * Write a view's set's descriptors.
     *
     * @param state The Vulkan state.
     * @param slot The view's slot.
     * @param stack The stack to allocate from.
     */
    private void writeSet(
            @NonNull VulkanState state, @NonNull Slot slot, @NonNull MemoryStack stack) {
        VkDescriptorImageInfo.Buffer sourceLevels =
                VkDescriptorImageInfo.calloc(SOURCE_LEVELS, stack);
        for (int level = 0; level < SOURCE_LEVELS; ++level) {
            sourceLevels
                    .get(level)
                    .imageView(slot.sourceLevelViews[level])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        }
        VkDescriptorImageInfo.Buffer environmentLevels =
                VkDescriptorImageInfo.calloc(ENVIRONMENT_LEVELS, stack);
        for (int level = 0; level < ENVIRONMENT_LEVELS; ++level) {
            environmentLevels
                    .get(level)
                    .imageView(slot.environmentLevelViews[level])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        }
        VkDescriptorImageInfo.Buffer sourceCube = VkDescriptorImageInfo.calloc(1, stack);
        sourceCube
                .get(0)
                .sampler(sampler)
                .imageView(slot.cubeViews[0])
                .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        VkDescriptorImageInfo.Buffer environmentCube = VkDescriptorImageInfo.calloc(1, stack);
        environmentCube
                .get(0)
                .sampler(sampler)
                .imageView(slot.cubeViews[1])
                .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        VkDescriptorBufferInfo.Buffer harmonicsInfo = VkDescriptorBufferInfo.calloc(1, stack);
        harmonicsInfo.get(0).buffer(slot.harmonics.buffer).offset(0).range(HARMONICS_SIZE);

        VkDescriptorImageInfo.Buffer tableStorage = VkDescriptorImageInfo.calloc(TABLES, stack);
        VkDescriptorImageInfo.Buffer tableSampled = VkDescriptorImageInfo.calloc(TABLES, stack);
        for (int table = 0; table < TABLES; ++table) {
            tableStorage
                    .get(table)
                    .imageView(tableViews[table])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            tableSampled
                    .get(table)
                    .sampler(sampler)
                    .imageView(tableViews[table])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        }

        VkDescriptorImageInfo.Buffer cloudStorage =
                VkDescriptorImageInfo.calloc(CLOUD_NOISES, stack);
        VkDescriptorImageInfo.Buffer cloudSampled =
                VkDescriptorImageInfo.calloc(CLOUD_NOISES, stack);
        for (int noise = 0; noise < CLOUD_NOISES; ++noise) {
            cloudStorage
                    .get(noise)
                    .imageView(cloudViews[noise])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            cloudSampled
                    .get(noise)
                    .sampler(cloudSampler)
                    .imageView(cloudViews[noise])
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        }

        VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(BINDINGS, stack);
        for (int noise = 0; noise < CLOUD_NOISES; ++noise) {
            writes.get(5 + 2 * TABLES + noise)
                    .sType$Default()
                    .dstSet(slot.set)
                    .dstBinding(CLOUD_STORAGE_BINDING + noise)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.create(cloudStorage.address(noise), 1));
            writes.get(5 + 2 * TABLES + CLOUD_NOISES + noise)
                    .sType$Default()
                    .dstSet(slot.set)
                    .dstBinding(CLOUD_SAMPLED_BINDING + noise)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.create(cloudSampled.address(noise), 1));
        }
        for (int table = 0; table < TABLES; ++table) {
            writes.get(5 + table)
                    .sType$Default()
                    .dstSet(slot.set)
                    .dstBinding(TABLES_STORAGE_BINDING + table)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.create(tableStorage.address(table), 1));
            writes.get(5 + TABLES + table)
                    .sType$Default()
                    .dstSet(slot.set)
                    .dstBinding(TABLES_SAMPLED_BINDING + table)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.create(tableSampled.address(table), 1));
        }
        writes.get(0)
                .sType$Default()
                .dstSet(slot.set)
                .dstBinding(SOURCE_LEVELS_BINDING)
                .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                .descriptorCount(SOURCE_LEVELS)
                .pImageInfo(sourceLevels);
        writes.get(1)
                .sType$Default()
                .dstSet(slot.set)
                .dstBinding(ENVIRONMENT_LEVELS_BINDING)
                .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                .descriptorCount(ENVIRONMENT_LEVELS)
                .pImageInfo(environmentLevels);
        writes.get(2)
                .sType$Default()
                .dstSet(slot.set)
                .dstBinding(SOURCE_CUBE_BINDING)
                .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .descriptorCount(1)
                .pImageInfo(sourceCube);
        writes.get(3)
                .sType$Default()
                .dstSet(slot.set)
                .dstBinding(ENVIRONMENT_CUBE_BINDING)
                .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .descriptorCount(1)
                .pImageInfo(environmentCube);
        writes.get(4)
                .sType$Default()
                .dstSet(slot.set)
                .dstBinding(HARMONICS_BINDING)
                .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                .descriptorCount(1)
                .pBufferInfo(harmonicsInfo);
        vkUpdateDescriptorSets(state.device.logical, writes, null);
    }

    /**
     * Create a cube image that can be sampled and written as storage.
     *
     * @param state The Vulkan state.
     * @param levels How many mip levels it has.
     * @param allocation Where to put its allocation.
     * @param stack The stack to allocate from.
     * @return The VkImage.
     */
    private static long createCube(
            @NonNull VulkanState state,
            int levels,
            @NonNull LongBuffer allocation,
            @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        PointerBuffer pointerOutput = stack.callocPointer(1);
        VkImageCreateInfo imageInfo =
                VkImageCreateInfo.calloc(stack)
                        .sType$Default()
                        .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .extent(e -> e.set(SIZE, SIZE, 1))
                        .mipLevels(levels)
                        .arrayLayers(FACES)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(
                                VK_IMAGE_USAGE_STORAGE_BIT
                                        | VK_IMAGE_USAGE_SAMPLED_BIT
                                        | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        VmaAllocationCreateInfo allocInfo =
                VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO);
        checkError(
                vmaCreateImage(
                        state.vmaAllocator, imageInfo, allocInfo, longOutput, pointerOutput, null));
        allocation.put(0, pointerOutput.get(0));
        return longOutput.get(0);
    }

    /**
     * Create one of the physical sky's tables, a 2D image that can be sampled and written as
     * storage.
     *
     * @param state The Vulkan state.
     * @param width Its width.
     * @param height Its height.
     * @param allocation Where to put its allocation.
     * @param stack The stack to allocate from.
     * @return The VkImage.
     */
    private static long createTable(
            @NonNull VulkanState state,
            int width,
            int height,
            @NonNull LongBuffer allocation,
            @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        PointerBuffer pointerOutput = stack.callocPointer(1);
        VkImageCreateInfo imageInfo =
                VkImageCreateInfo.calloc(stack)
                        .sType$Default()
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .extent(e -> e.set(width, height, 1))
                        .mipLevels(1)
                        .arrayLayers(1)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(
                                VK_IMAGE_USAGE_STORAGE_BIT
                                        | VK_IMAGE_USAGE_SAMPLED_BIT
                                        | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        VmaAllocationCreateInfo allocInfo =
                VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO);
        checkError(
                vmaCreateImage(
                        state.vmaAllocator, imageInfo, allocInfo, longOutput, pointerOutput, null));
        allocation.put(0, pointerOutput.get(0));
        return longOutput.get(0);
    }

    /**
     * Create one of the clouds' noises, an image that can be sampled and written as storage: 3D but
     * for the weather.
     *
     * @param state The Vulkan state.
     * @param noise Which noise.
     * @param allocation Where to put its allocation.
     * @param stack The stack to allocate from.
     * @return The VkImage.
     */
    private static long createCloudNoise(
            @NonNull VulkanState state,
            int noise,
            @NonNull LongBuffer allocation,
            @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        PointerBuffer pointerOutput = stack.callocPointer(1);
        final int size = CLOUD_SIZES[noise];
        final boolean flat = noise == CLOUD_WEATHER;
        VkImageCreateInfo imageInfo =
                VkImageCreateInfo.calloc(stack)
                        .sType$Default()
                        .imageType(flat ? VK_IMAGE_TYPE_2D : VK_IMAGE_TYPE_3D)
                        .format(CLOUD_FORMAT)
                        .extent(e -> e.set(size, size, flat ? 1 : size))
                        .mipLevels(1)
                        .arrayLayers(1)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(
                                VK_IMAGE_USAGE_STORAGE_BIT
                                        | VK_IMAGE_USAGE_SAMPLED_BIT
                                        | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        VmaAllocationCreateInfo allocInfo =
                VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO);
        checkError(
                vmaCreateImage(
                        state.vmaAllocator, imageInfo, allocInfo, longOutput, pointerOutput, null));
        allocation.put(0, pointerOutput.get(0));
        return longOutput.get(0);
    }

    /**
     * Create a view of one of the clouds' noises.
     *
     * @param state The Vulkan state.
     * @param noise Which noise.
     * @param image The VkImage.
     * @param stack The stack to allocate from.
     * @return The VkImageView.
     */
    private static long createCloudView(
            @NonNull VulkanState state, int noise, long image, @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        VkImageViewCreateInfo viewInfo =
                VkImageViewCreateInfo.calloc(stack)
                        .sType$Default()
                        .image(image)
                        .viewType(
                                noise == CLOUD_WEATHER
                                        ? VK_IMAGE_VIEW_TYPE_2D
                                        : VK_IMAGE_VIEW_TYPE_3D)
                        .format(CLOUD_FORMAT)
                        .subresourceRange(
                                range ->
                                        range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                .levelCount(1)
                                                .layerCount(1));
        checkError(vkCreateImageView(state.device.logical, viewInfo, null, longOutput));
        return longOutput.get(0);
    }

    /**
     * Create a view of one of the tables.
     *
     * @param state The Vulkan state.
     * @param image The VkImage.
     * @param stack The stack to allocate from.
     * @return The VkImageView.
     */
    private static long createTableView(
            @NonNull VulkanState state, long image, @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        VkImageViewCreateInfo viewInfo =
                VkImageViewCreateInfo.calloc(stack)
                        .sType$Default()
                        .image(image)
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(FORMAT)
                        .subresourceRange(
                                range ->
                                        range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                .levelCount(1)
                                                .layerCount(1));
        checkError(vkCreateImageView(state.device.logical, viewInfo, null, longOutput));
        return longOutput.get(0);
    }

    /**
     * Create a view of a cube's faces.
     *
     * @param state The Vulkan state.
     * @param image The VkImage.
     * @param type The VkImageViewType: a cube, or an array of the faces.
     * @param baseLevel The first mip level it shows.
     * @param levels How many mip levels it shows.
     * @param stack The stack to allocate from.
     * @return The VkImageView.
     */
    private static long createView(
            @NonNull VulkanState state,
            long image,
            int type,
            int baseLevel,
            int levels,
            @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        VkImageViewCreateInfo viewInfo =
                VkImageViewCreateInfo.calloc(stack)
                        .sType$Default()
                        .image(image)
                        .viewType(type)
                        .format(FORMAT)
                        .subresourceRange(
                                range ->
                                        range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                .baseMipLevel(baseLevel)
                                                .levelCount(levels)
                                                .layerCount(FACES));
        checkError(vkCreateImageView(state.device.logical, viewInfo, null, longOutput));
        return longOutput.get(0);
    }

    /**
     * Move a new image to the general layout and clear it to black.
     *
     * @param commandBuffer The command buffer to record into.
     * @param image The VkImage.
     * @param levels How many mip levels it has.
     * @param layers How many layers it has.
     * @param stack The stack to allocate from.
     */
    private static void clearWhole(
            @NonNull VkCommandBuffer commandBuffer,
            long image,
            int levels,
            int layers,
            @NonNull MemoryStack stack) {
        VkImageMemoryBarrier2.Buffer barrier = VkImageMemoryBarrier2.calloc(1, stack);
        barrier.get(0)
                .sType$Default()
                .srcStageMask(VK_PIPELINE_STAGE_2_NONE)
                .srcAccessMask(VK_ACCESS_2_NONE)
                .dstStageMask(VK_PIPELINE_STAGE_2_CLEAR_BIT)
                .dstAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image)
                .subresourceRange(
                        range ->
                                range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                        .levelCount(levels)
                                        .layerCount(layers));
        vkCmdPipelineBarrier2(
                commandBuffer,
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
        VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack);
        range.get(0).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(levels).layerCount(layers);
        vkCmdClearColorImage(
                commandBuffer,
                image,
                VK_IMAGE_LAYOUT_GENERAL,
                VkClearColorValue.calloc(stack),
                range);
        barrier.get(0)
                .srcStageMask(VK_PIPELINE_STAGE_2_CLEAR_BIT)
                .srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                .dstStageMask(
                        VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                                | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT)
                .dstAccessMask(
                        VK_ACCESS_2_SHADER_STORAGE_READ_BIT
                                | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT
                                | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL);
        vkCmdPipelineBarrier2(
                commandBuffer,
                VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
    }

    /**
     * Destroy the cubes, the buffer and the set. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyDescriptorPool(state.device.logical, descriptorPool, null);
        vkDestroyDescriptorSetLayout(state.device.logical, setLayout, null);
        for (Slot slot : slots) {
            for (long view : slot.cubeViews) {
                vkDestroyImageView(state.device.logical, view, null);
            }
            for (long view : slot.sourceLevelViews) {
                vkDestroyImageView(state.device.logical, view, null);
            }
            for (long view : slot.environmentLevelViews) {
                vkDestroyImageView(state.device.logical, view, null);
            }
            vmaDestroyImage(state.vmaAllocator, slot.sourceImage, slot.sourceAllocation);
            vmaDestroyImage(state.vmaAllocator, slot.environmentImage, slot.environmentAllocation);
            SharedBuffer.free(slot.harmonics, state);
        }
        for (int table = 0; table < TABLES; ++table) {
            vkDestroyImageView(state.device.logical, tableViews[table], null);
            vmaDestroyImage(state.vmaAllocator, tableImages[table], tableAllocations[table]);
        }
        for (int noise = 0; noise < CLOUD_NOISES; ++noise) {
            vkDestroyImageView(state.device.logical, cloudViews[noise], null);
            vmaDestroyImage(state.vmaAllocator, cloudImages[noise], cloudAllocations[noise]);
        }
        vkDestroySampler(state.device.logical, sampler, null);
        vkDestroySampler(state.device.logical, cloudSampler, null);
    }

    /** The sky key last asked about, reused while it is the same. Render thread. */
    private SkyKey lastKey;
}
