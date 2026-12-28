package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT;
import static org.lwjgl.util.vma.Vma.VMA_MEMORY_USAGE_AUTO;
import static org.lwjgl.util.vma.Vma.vmaCreateImage;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK13.*;

import lombok.NonNull;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

import java.nio.LongBuffer;

/** Making the images that shaders write as storage and sample, which stay in the general layout. */
public final class StorageImage {

    /** Usage for images that are written as storage, sampled, and cleared or copied into. */
    public static final int CLEARED_USAGE =
            VK_IMAGE_USAGE_STORAGE_BIT
                    | VK_IMAGE_USAGE_SAMPLED_BIT
                    | VK_IMAGE_USAGE_TRANSFER_DST_BIT;

    /** How many layers a cube has. */
    private static final int CUBE_FACES = 6;

    /**
     * A new image, in the undefined layout.
     *
     * @param image The VkImage.
     * @param allocation Its VmaAllocation.
     */
    public record Made(long image, long allocation) {}

    /**
     * Make a 2D image.
     *
     * @param state The Vulkan state.
     * @param format The VkFormat.
     * @param width The width in texels.
     * @param height The height in texels.
     * @param levels How many mip levels it has.
     * @param usage The VkImageUsageFlags.
     * @param dedicated Whether it gets its own memory, for large ones.
     * @return The image.
     */
    public static Made create2d(
            @NonNull VulkanState state,
            int format,
            int width,
            int height,
            int levels,
            int usage,
            boolean dedicated) {
        return create(
                state, VK_IMAGE_TYPE_2D, 0, format, width, height, 1, levels, 1, usage, dedicated);
    }

    /**
     * Make a 3D image with one mip level.
     *
     * @param state The Vulkan state.
     * @param format The VkFormat.
     * @param width The width in texels.
     * @param height The height in texels.
     * @param depth The depth in texels.
     * @param usage The VkImageUsageFlags.
     * @param dedicated Whether it gets its own memory, for large ones.
     * @return The image.
     */
    public static Made create3d(
            @NonNull VulkanState state,
            int format,
            int width,
            int height,
            int depth,
            int usage,
            boolean dedicated) {
        return create(
                state, VK_IMAGE_TYPE_3D, 0, format, width, height, depth, 1, 1, usage, dedicated);
    }

    /**
     * Make a cube.
     *
     * @param state The Vulkan state.
     * @param format The VkFormat.
     * @param size The width and height of a face in texels.
     * @param levels How many mip levels it has.
     * @param usage The VkImageUsageFlags.
     * @return The image, with six layers.
     */
    public static Made createCube(
            @NonNull VulkanState state, int format, int size, int levels, int usage) {
        return create(
                state,
                VK_IMAGE_TYPE_2D,
                VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT,
                format,
                size,
                size,
                1,
                levels,
                CUBE_FACES,
                usage,
                false);
    }

    private static Made create(
            @NonNull VulkanState state,
            int type,
            int flags,
            int format,
            int width,
            int height,
            int depth,
            int levels,
            int layers,
            int usage,
            boolean dedicated) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageCreateInfo info =
                    VkImageCreateInfo.calloc(stack)
                            .sType$Default()
                            .flags(flags)
                            .imageType(type)
                            .format(format)
                            .extent(e -> e.set(width, height, depth))
                            .mipLevels(levels)
                            .arrayLayers(layers)
                            .samples(VK_SAMPLE_COUNT_1_BIT)
                            .tiling(VK_IMAGE_TILING_OPTIMAL)
                            .usage(usage)
                            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            final VmaAllocationCreateInfo memory =
                    VmaAllocationCreateInfo.calloc(stack)
                            .flags(dedicated ? VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT : 0)
                            .usage(VMA_MEMORY_USAGE_AUTO);
            final LongBuffer image = stack.callocLong(1);
            final PointerBuffer allocation = stack.callocPointer(1);
            checkError(vmaCreateImage(state.vmaAllocator, info, memory, image, allocation, null));
            return new Made(image.get(0), allocation.get(0));
        }
    }

    /**
     * Make a view of a color image's only level and layer.
     *
     * @param state The Vulkan state.
     * @param image The VkImage.
     * @param type The VkImageViewType.
     * @param format The VkFormat.
     * @return The VkImageView.
     */
    public static long view(@NonNull VulkanState state, long image, int type, int format) {
        return view(state, image, type, format, 0, 1, 1);
    }

    /**
     * Make a view of some of a color image's levels.
     *
     * @param state The Vulkan state.
     * @param image The VkImage.
     * @param type The VkImageViewType.
     * @param format The VkFormat.
     * @param firstLevel The first mip level it shows.
     * @param levels How many mip levels it shows.
     * @param layers How many layers it shows.
     * @return The VkImageView.
     */
    public static long view(
            @NonNull VulkanState state,
            long image,
            int type,
            int format,
            int firstLevel,
            int levels,
            int layers) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageViewCreateInfo info =
                    VkImageViewCreateInfo.calloc(stack)
                            .sType$Default()
                            .image(image)
                            .viewType(type)
                            .format(format)
                            .subresourceRange(
                                    range ->
                                            range.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                                    .baseMipLevel(firstLevel)
                                                    .levelCount(levels)
                                                    .layerCount(layers));
            final LongBuffer out = stack.callocLong(1);
            checkError(vkCreateImageView(state.device.logical, info, null, out));
            return out.get(0);
        }
    }

    /**
     * Move a new color image to the general layout and clear it to zero, ready for compute and
     * fragment shaders to read, write and sample.
     *
     * @param commandBuffer The command buffer.
     * @param image The VkImage, in the undefined layout.
     * @param levels How many mip levels it has.
     * @param layers How many layers it has.
     */
    public static void clearNew(
            @NonNull VkCommandBuffer commandBuffer, long image, int levels, int layers) {
        clearNew(commandBuffer, image, levels, layers, VK_PIPELINE_STAGE_2_CLEAR_BIT);
    }

    /**
     * Move a new color image to the general layout and clear it to zero, ready for compute and
     * fragment shaders to read, write and sample.
     *
     * @param commandBuffer The command buffer.
     * @param image The VkImage, in the undefined layout.
     * @param levels How many mip levels it has.
     * @param layers How many layers it has.
     * @param clearStage The VkPipelineStageFlags2 that stand for the clear in the barriers.
     */
    public static void clearNew(
            @NonNull VkCommandBuffer commandBuffer,
            long image,
            int levels,
            int layers,
            long clearStage) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long barrier = Commands.imageBarriers(stack, 1);
            Commands.putImageBarrier(
                    barrier,
                    image,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_NONE,
                    VK_ACCESS_2_NONE,
                    clearStage,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_GENERAL);
            putRange(barrier, levels, layers);
            Commands.pipelineImageBarriers(commandBuffer, barrier, 1, stack);
            final VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack);
            range.get(0)
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .levelCount(levels)
                    .layerCount(layers);
            vkCmdClearColorImage(
                    commandBuffer,
                    image,
                    VK_IMAGE_LAYOUT_GENERAL,
                    VkClearColorValue.calloc(stack),
                    range);
            Commands.putImageBarrier(
                    barrier,
                    image,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    clearStage,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT
                            | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT
                            | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_GENERAL,
                    VK_IMAGE_LAYOUT_GENERAL);
            putRange(barrier, levels, layers);
            Commands.pipelineImageBarriers(commandBuffer, barrier, 1, stack);
        }
    }

    /**
     * Make a barrier cover several levels and layers.
     *
     * @param barrier The barrier's address.
     * @param levels How many mip levels, from the first.
     * @param layers How many layers, from the first.
     */
    private static void putRange(long barrier, int levels, int layers) {
        final long range = barrier + VkImageMemoryBarrier2.SUBRESOURCERANGE;
        VkImageSubresourceRange.nlevelCount(range, levels);
        VkImageSubresourceRange.nlayerCount(range, layers);
    }

    private StorageImage() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
