package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

/**
 * The images bloom blurs the scene through, see {@code bloom.comp}: a chain of levels, each half
 * the size of the one before, see {@link BloomMath}. Level 0 ends up holding the blur the tone map
 * blends in, which reads it through the bindless array, see {@link #getBindlessIndex()}.
 *
 * <p>One image is shared by every frame in flight, as the depth pyramid is. It always stays in the
 * general layout, since each level is written as a storage image while the next or last is read,
 * and barriers keep a frame from writing it while an earlier one still reads it. It is sized for
 * the g-buffer; a smaller scene uses part of each level.
 */
@Slf4j
public class BloomChain {

    /** The format of every level: linear light, as the scene color. */
    public static final int FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /**
     * The layout of the set each pass writes a level through. -- GETTER -- The pass set layout.
     *
     * @return The VkDescriptorSetLayout.
     */
    @Getter private long passSetLayout;

    /** Filters each level linearly, clamped at its edges. */
    private long sampler;

    /** The VkImage, VK_NULL_HANDLE until it is sized. */
    private long image;

    /** The VmaAllocation of the image. */
    private long imageAllocation;

    /** The levels as the tone map reads them, through the bindless array. */
    private final TextureInfoVulkan read = new TextureInfoVulkan();

    /** A view of each level, for writing. */
    private long[] levelViews = new long[0];

    /** The pool the sets come from. */
    private long descriptorPool;

    /** The set that writes each level. */
    private long[] passSets = new long[0];

    /**
     * How many levels the image has, enough for the whole g-buffer. -- GETTER -- How many levels
     * the image has.
     *
     * @return The level count.
     */
    @Getter private int imageLevels;

    /**
     * Set up the descriptor layout and sampler. Call {@link #resize} before using it.
     *
     * @param state The Vulkan state.
     */
    public BloomChain(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(2, stack);
            bindings.get(0)
                    .binding(ShaderBindings.Bloom.DESTINATION_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            bindings.get(1)
                    .binding(ShaderBindings.Bloom.CHAIN_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical,
                            VkDescriptorSetLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pBindings(bindings),
                            null,
                            longOutput));
            passSetLayout = longOutput.get(0);

            VkSamplerCreateInfo samplerInfo =
                    VkSamplerCreateInfo.calloc(stack)
                            .sType$Default()
                            .magFilter(VK_FILTER_LINEAR)
                            .minFilter(VK_FILTER_LINEAR)
                            .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                            .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .minLod(0)
                            .maxLod(VK_LOD_CLAMP_NONE);
            checkError(vkCreateSampler(state.device.logical, samplerInfo, null, longOutput));
            sampler = longOutput.get(0);
        }
    }

    /**
     * Make the chain big enough for a g-buffer, throwing away what it held. The GPU must be idle.
     *
     * @param state The Vulkan state.
     * @param width The g-buffer's width.
     * @param height The g-buffer's height.
     */
    public void resize(@NonNull VulkanState state, int width, int height) {
        destroyImage(state);
        imageLevels = BloomMath.levelCount(width, height);
        if (imageLevels == 0) {
            return;
        }
        final int levelWidth = BloomMath.levelSize(width, 0);
        final int levelHeight = BloomMath.levelSize(height, 0);
        log.debug(
                "Creating a {} x {} bloom chain with {} levels",
                levelWidth,
                levelHeight,
                imageLevels);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            PointerBuffer pointerOutput = stack.callocPointer(1);
            VkImageCreateInfo imageInfo =
                    VkImageCreateInfo.calloc(stack)
                            .sType$Default()
                            .imageType(VK_IMAGE_TYPE_2D)
                            .format(FORMAT)
                            .extent(e -> e.set(levelWidth, levelHeight, 1))
                            .mipLevels(imageLevels)
                            .arrayLayers(1)
                            .samples(VK_SAMPLE_COUNT_1_BIT)
                            .tiling(VK_IMAGE_TILING_OPTIMAL)
                            .usage(
                                    VK_IMAGE_USAGE_STORAGE_BIT
                                            | VK_IMAGE_USAGE_SAMPLED_BIT
                                            | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            VmaAllocationCreateInfo allocInfo =
                    VmaAllocationCreateInfo.calloc(stack)
                            .flags(VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT)
                            .usage(VMA_MEMORY_USAGE_AUTO);
            checkError(
                    vmaCreateImage(
                            state.vmaAllocator,
                            imageInfo,
                            allocInfo,
                            longOutput,
                            pointerOutput,
                            null));
            image = longOutput.get(0);
            imageAllocation = pointerOutput.get(0);

            read.texture = image;
            read.view = createView(state, 0, imageLevels, stack);
            read.sampler = sampler;
            read.layout = VK_IMAGE_LAYOUT_GENERAL;
            read.mipLevels = imageLevels;
            levelViews = new long[imageLevels];
            for (int level = 0; level < imageLevels; ++level) {
                levelViews[level] = createView(state, level, 1, stack);
            }
            createDescriptorSets(state, stack);
        }
        state.bindlessTextures.register(state, read);

        // Moved to the general layout once, where it stays, and cleared, so a first frame that
        // reads it before writing it sees no light
        state.immediateCommands.submit(
                state,
                commandBuffer -> {
                    try (MemoryStack stack = MemoryStack.stackPush()) {
                        VkImageMemoryBarrier2.Buffer barrier =
                                VkImageMemoryBarrier2.calloc(1, stack);
                        barrier.get(0)
                                .sType$Default()
                                .srcStageMask(VK_PIPELINE_STAGE_2_NONE)
                                .srcAccessMask(VK_ACCESS_2_NONE)
                                .dstStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT)
                                .dstAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                                .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                .image(image)
                                .subresourceRange(
                                        range ->
                                                range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                        .levelCount(imageLevels)
                                                        .layerCount(1));
                        vkCmdPipelineBarrier2(
                                commandBuffer,
                                VkDependencyInfo.calloc(stack)
                                        .sType$Default()
                                        .pImageMemoryBarriers(barrier));
                        vkCmdClearColorImage(
                                commandBuffer,
                                image,
                                VK_IMAGE_LAYOUT_GENERAL,
                                VkClearColorValue.calloc(stack),
                                VkImageSubresourceRange.calloc(1, stack)
                                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                        .levelCount(imageLevels)
                                        .layerCount(1));
                        barrier.get(0)
                                .srcStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT)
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
                                VkDependencyInfo.calloc(stack)
                                        .sType$Default()
                                        .pImageMemoryBarriers(barrier));
                    }
                });
    }

    /**
     * Create a view of some of the levels.
     *
     * @param state The Vulkan state.
     * @param firstLevel The first level.
     * @param levelCount How many levels.
     * @param stack The stack to allocate on.
     * @return The VkImageView.
     */
    private long createView(
            @NonNull VulkanState state,
            int firstLevel,
            int levelCount,
            @NonNull MemoryStack stack) {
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
                                                .baseMipLevel(firstLevel)
                                                .levelCount(levelCount)
                                                .layerCount(1));
        checkError(vkCreateImageView(state.device.logical, viewInfo, null, longOutput));
        return longOutput.get(0);
    }

    /**
     * Create the pass sets, one per level, pointing at the current image.
     *
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     */
    private void createDescriptorSets(@NonNull VulkanState state, @NonNull MemoryStack stack) {
        LongBuffer longOutput = stack.callocLong(1);
        VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
        poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(imageLevels);
        poolSizes
                .get(1)
                .type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .descriptorCount(imageLevels);
        checkError(
                vkCreateDescriptorPool(
                        state.device.logical,
                        VkDescriptorPoolCreateInfo.calloc(stack)
                                .sType$Default()
                                .maxSets(imageLevels)
                                .pPoolSizes(poolSizes),
                        null,
                        longOutput));
        descriptorPool = longOutput.get(0);

        LongBuffer layouts = stack.mallocLong(imageLevels);
        for (int level = 0; level < imageLevels; ++level) {
            layouts.put(level, passSetLayout);
        }
        LongBuffer sets = stack.mallocLong(imageLevels);
        checkError(
                vkAllocateDescriptorSets(
                        state.device.logical,
                        VkDescriptorSetAllocateInfo.calloc(stack)
                                .sType$Default()
                                .descriptorPool(descriptorPool)
                                .pSetLayouts(layouts),
                        sets));
        passSets = new long[imageLevels];
        sets.get(0, passSets);

        VkDescriptorImageInfo.Buffer everyLevel = VkDescriptorImageInfo.calloc(1, stack);
        everyLevel
                .get(0)
                .sampler(sampler)
                .imageView(read.view)
                .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2 * imageLevels, stack);
        for (int level = 0; level < imageLevels; ++level) {
            VkDescriptorImageInfo.Buffer destination = VkDescriptorImageInfo.calloc(1, stack);
            destination.get(0).imageView(levelViews[level]).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            writes.get(2 * level)
                    .sType$Default()
                    .dstSet(passSets[level])
                    .dstBinding(ShaderBindings.Bloom.DESTINATION_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .pImageInfo(destination);
            writes.get(2 * level + 1)
                    .sType$Default()
                    .dstSet(passSets[level])
                    .dstBinding(ShaderBindings.Bloom.CHAIN_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .pImageInfo(everyLevel);
        }
        vkUpdateDescriptorSets(state.device.logical, writes, null);
    }

    /**
     * The set that writes a level.
     *
     * @param level The level.
     * @return The VkDescriptorSet.
     */
    public long getPassSet(int level) {
        return passSets[level];
    }

    /**
     * The bindless slot the tone map reads the chain through.
     *
     * @return The slot, or {@link TextureInfoVulkan#NO_BINDLESS_INDEX} before it is sized.
     */
    public int getBindlessIndex() {
        return read.bindlessIndex;
    }

    /**
     * Destroy the image and everything that points at it.
     *
     * @param state The Vulkan state.
     */
    private void destroyImage(@NonNull VulkanState state) {
        if (image == VK_NULL_HANDLE) {
            return;
        }
        state.bindlessTextures.release(state, read);
        vkDestroyDescriptorPool(state.device.logical, descriptorPool, null);
        descriptorPool = VK_NULL_HANDLE;
        passSets = new long[0];
        for (long view : levelViews) {
            vkDestroyImageView(state.device.logical, view, null);
        }
        levelViews = new long[0];
        vkDestroyImageView(state.device.logical, read.view, null);
        read.view = VK_NULL_HANDLE;
        read.texture = VK_NULL_HANDLE;
        vmaDestroyImage(state.vmaAllocator, image, imageAllocation);
        image = VK_NULL_HANDLE;
        imageAllocation = VK_NULL_HANDLE;
    }

    /**
     * Destroy everything, when shutting down. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        destroyImage(state);
        vkDestroySampler(state.device.logical, sampler, null);
        sampler = VK_NULL_HANDLE;
        vkDestroyDescriptorSetLayout(state.device.logical, passSetLayout, null);
        passSetLayout = VK_NULL_HANDLE;
    }
}
