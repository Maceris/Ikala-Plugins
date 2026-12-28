package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.MemoryUtil.memPutAddress;
import static org.lwjgl.system.MemoryUtil.memPutLong;
import static org.lwjgl.vulkan.VK10.nvkCmdBindDescriptorSets;
import static org.lwjgl.vulkan.VK10.nvkCmdBindVertexBuffers;
import static org.lwjgl.vulkan.VK10.nvkCmdSetScissor;
import static org.lwjgl.vulkan.VK10.nvkCmdSetViewport;
import static org.lwjgl.vulkan.VK13.nvkCmdPipelineBarrier2;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkExtent2D;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkOffset2D;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;

/**
 * Common commands recorded without making Java objects: the structs are written straight onto the
 * thread's {@link MemoryStack} through LWJGL's address accessors, where {@code VkX.calloc(stack)}
 * or {@code stack.longs(...)} would make a wrapper object for each. Passes record these many times
 * a frame, so the wrappers added up.
 */
public final class Commands {

    /**
     * The stages that read what a frame's passes make, like the g-buffer and shadow maps: fragment
     * shaders light the scene, and compute shaders do in Ultra quality and for the fog.
     */
    public static final long LIGHTING_STAGES =
            VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                    | VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;

    /** Bytes in a handle. */
    private static final int HANDLE_BYTES = Long.BYTES;

    /** Not made. */
    private Commands() {}

    /**
     * Make a buffer for push constants or other small data written every frame, kept by the caller
     * and handed to {@link #cleared} each use. Vulkan copies push constants into the command buffer
     * as they are recorded, so one buffer serves every frame. The garbage collector frees it with
     * its owner.
     *
     * @param bytes Its size.
     * @return The buffer.
     */
    public static java.nio.ByteBuffer keptBuffer(int bytes) {
        return org.lwjgl.BufferUtils.createByteBuffer(bytes);
    }

    /**
     * Zero a kept buffer and make it whole again, ready to write as if just allocated.
     *
     * @param kept The buffer, from {@link #keptBuffer}.
     * @return It.
     */
    public static java.nio.ByteBuffer cleared(java.nio.@NonNull ByteBuffer kept) {
        kept.clear();
        org.lwjgl.system.MemoryUtil.memSet(kept, 0);
        return kept;
    }

    /**
     * Record a global memory barrier.
     *
     * @param commandBuffer The command buffer.
     * @param srcStage The stages to wait for.
     * @param srcAccess The writes to make available.
     * @param dstStage The stages that wait.
     * @param dstAccess The accesses to make them visible to.
     */
    public static void memoryBarrier(
            @NonNull VkCommandBuffer commandBuffer,
            long srcStage,
            long srcAccess,
            long dstStage,
            long dstAccess) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long barrier =
                    stack.ncalloc(VkMemoryBarrier2.ALIGNOF, 1, VkMemoryBarrier2.SIZEOF);
            VkMemoryBarrier2.nsType(barrier, VK13.VK_STRUCTURE_TYPE_MEMORY_BARRIER_2);
            VkMemoryBarrier2.nsrcStageMask(barrier, srcStage);
            VkMemoryBarrier2.nsrcAccessMask(barrier, srcAccess);
            VkMemoryBarrier2.ndstStageMask(barrier, dstStage);
            VkMemoryBarrier2.ndstAccessMask(barrier, dstAccess);
            final long dependency =
                    stack.ncalloc(VkDependencyInfo.ALIGNOF, 1, VkDependencyInfo.SIZEOF);
            VkDependencyInfo.nsType(dependency, VK13.VK_STRUCTURE_TYPE_DEPENDENCY_INFO);
            VkDependencyInfo.nmemoryBarrierCount(dependency, 1);
            memPutAddress(dependency + VkDependencyInfo.PMEMORYBARRIERS, barrier);
            nvkCmdPipelineBarrier2(commandBuffer, dependency);
        }
    }

    /**
     * Record a barrier on the first mip level and layer of an image, with no queue transfer.
     *
     * @param commandBuffer The command buffer.
     * @param image The image.
     * @param aspect Its aspects.
     * @param srcStage The stages to wait for.
     * @param srcAccess The writes to make available.
     * @param dstStage The stages that wait.
     * @param dstAccess The accesses to make them visible to.
     * @param oldLayout The layout it is in.
     * @param newLayout The layout to move it to.
     */
    public static void imageBarrier(
            @NonNull VkCommandBuffer commandBuffer,
            long image,
            int aspect,
            long srcStage,
            long srcAccess,
            long dstStage,
            long dstAccess,
            int oldLayout,
            int newLayout) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long barrier = imageBarriers(stack, 1);
            putImageBarrier(
                    barrier, image, aspect, srcStage, srcAccess, dstStage, dstAccess, oldLayout,
                    newLayout);
            pipelineImageBarriers(commandBuffer, barrier, 1, stack);
        }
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
    public static void putImageBarrier(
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
        VkImageMemoryBarrier2.nsType(barrier, VK13.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2);
        VkImageMemoryBarrier2.nsrcStageMask(barrier, srcStage);
        VkImageMemoryBarrier2.nsrcAccessMask(barrier, srcAccess);
        VkImageMemoryBarrier2.ndstStageMask(barrier, dstStage);
        VkImageMemoryBarrier2.ndstAccessMask(barrier, dstAccess);
        VkImageMemoryBarrier2.noldLayout(barrier, oldLayout);
        VkImageMemoryBarrier2.nnewLayout(barrier, newLayout);
        VkImageMemoryBarrier2.nsrcQueueFamilyIndex(barrier, VK10.VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.ndstQueueFamilyIndex(barrier, VK10.VK_QUEUE_FAMILY_IGNORED);
        VkImageMemoryBarrier2.nimage(barrier, image);
        wholeRange(barrier + VkImageMemoryBarrier2.SUBRESOURCERANGE, aspect);
    }

    /**
     * Room on the stack for image barriers, zeroed, written by address with {@link #barrierAt} so
     * recording makes no wrapper objects.
     *
     * @param stack The stack.
     * @param count How many barriers.
     * @return Their address.
     */
    public static long imageBarriers(@NonNull MemoryStack stack, int count) {
        return stack.ncalloc(VkImageMemoryBarrier2.ALIGNOF, count, VkImageMemoryBarrier2.SIZEOF);
    }

    /**
     * One of the barriers {@link #imageBarriers} made room for.
     *
     * @param barriers Their address.
     * @param index Which.
     * @return Its address.
     */
    public static long barrierAt(long barriers, int index) {
        return barriers + (long) index * VkImageMemoryBarrier2.SIZEOF;
    }

    /**
     * Record image barriers written by address.
     *
     * @param commandBuffer The command buffer.
     * @param barriers Their address, from {@link #imageBarriers}.
     * @param count How many.
     * @param stack The stack.
     */
    public static void pipelineImageBarriers(
            @NonNull VkCommandBuffer commandBuffer,
            long barriers,
            int count,
            @NonNull MemoryStack stack) {
        final long dependency = stack.ncalloc(VkDependencyInfo.ALIGNOF, 1, VkDependencyInfo.SIZEOF);
        VkDependencyInfo.nsType(dependency, VK13.VK_STRUCTURE_TYPE_DEPENDENCY_INFO);
        VkDependencyInfo.nimageMemoryBarrierCount(dependency, count);
        memPutAddress(dependency + VkDependencyInfo.PIMAGEMEMORYBARRIERS, barriers);
        nvkCmdPipelineBarrier2(commandBuffer, dependency);
    }

    /**
     * Set a rendering info's area, by address: the usual {@code renderArea(area -> ...)} makes a
     * lambda and a view each time.
     *
     * @param info The rendering info.
     * @param x Where it starts along x.
     * @param y Where it starts along y.
     * @param width The width.
     * @param height The height.
     * @return The info, to go on building it.
     */
    public static org.lwjgl.vulkan.VkRenderingInfo renderArea(
            org.lwjgl.vulkan.@NonNull VkRenderingInfo info, int x, int y, int width, int height) {
        final long offset =
                info.address() + org.lwjgl.vulkan.VkRenderingInfo.RENDERAREA + VkRect2D.OFFSET;
        VkOffset2D.nx(offset, x);
        VkOffset2D.ny(offset, y);
        return renderArea(info, width, height);
    }

    /**
     * Set a rendering info's area to start at the corner and cover a size, by address.
     *
     * @param info The rendering info.
     * @param width The width.
     * @param height The height.
     * @return The info, to go on building it.
     */
    public static org.lwjgl.vulkan.VkRenderingInfo renderArea(
            org.lwjgl.vulkan.@NonNull VkRenderingInfo info, int width, int height) {
        final long extent =
                info.address() + org.lwjgl.vulkan.VkRenderingInfo.RENDERAREA + VkRect2D.EXTENT;
        VkExtent2D.nwidth(extent, width);
        VkExtent2D.nheight(extent, height);
        return info;
    }

    /**
     * A rendering attachment on the stack, written by address.
     *
     * @param stack The stack.
     * @param view The image view.
     * @param layout Its layout while drawn.
     * @param loadOp What happens to it as drawing starts.
     * @param storeOp What happens to it as drawing ends.
     * @return Its address.
     */
    public static long renderingAttachment(
            @NonNull MemoryStack stack, long view, int layout, int loadOp, int storeOp) {
        final long attachment =
                stack.ncalloc(
                        org.lwjgl.vulkan.VkRenderingAttachmentInfo.ALIGNOF,
                        1,
                        org.lwjgl.vulkan.VkRenderingAttachmentInfo.SIZEOF);
        org.lwjgl.vulkan.VkRenderingAttachmentInfo.nsType(
                attachment, VK13.VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO);
        org.lwjgl.vulkan.VkRenderingAttachmentInfo.nimageView(attachment, view);
        org.lwjgl.vulkan.VkRenderingAttachmentInfo.nimageLayout(attachment, layout);
        org.lwjgl.vulkan.VkRenderingAttachmentInfo.nloadOp(attachment, loadOp);
        org.lwjgl.vulkan.VkRenderingAttachmentInfo.nstoreOp(attachment, storeOp);
        return attachment;
    }

    /**
     * Begin rendering with one color attachment and a depth attachment, all by address, from the
     * corner over a size.
     *
     * @param commandBuffer The command buffer.
     * @param stack The stack.
     * @param width The width.
     * @param height The height.
     * @param color The color attachment, from {@link #renderingAttachment}.
     * @param depth The depth attachment, from {@link #renderingAttachment}.
     */
    public static void beginRendering(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull MemoryStack stack,
            int width,
            int height,
            long color,
            long depth) {
        final long info =
                stack.ncalloc(
                        org.lwjgl.vulkan.VkRenderingInfo.ALIGNOF,
                        1,
                        org.lwjgl.vulkan.VkRenderingInfo.SIZEOF);
        org.lwjgl.vulkan.VkRenderingInfo.nsType(info, VK13.VK_STRUCTURE_TYPE_RENDERING_INFO);
        final long extent = info + org.lwjgl.vulkan.VkRenderingInfo.RENDERAREA + VkRect2D.EXTENT;
        VkExtent2D.nwidth(extent, width);
        VkExtent2D.nheight(extent, height);
        org.lwjgl.vulkan.VkRenderingInfo.nlayerCount(info, 1);
        org.lwjgl.vulkan.VkRenderingInfo.ncolorAttachmentCount(info, 1);
        memPutAddress(info + org.lwjgl.vulkan.VkRenderingInfo.PCOLORATTACHMENTS, color);
        memPutAddress(info + org.lwjgl.vulkan.VkRenderingInfo.PDEPTHATTACHMENT, depth);
        VK13.nvkCmdBeginRendering(commandBuffer, info);
    }

    /**
     * Write a subresource range of the first mip level and layer, by address.
     *
     * @param range The range's address.
     * @param aspect The aspects.
     */
    public static void wholeRange(long range, int aspect) {
        VkImageSubresourceRange.naspectMask(range, aspect);
        VkImageSubresourceRange.nbaseMipLevel(range, 0);
        VkImageSubresourceRange.nlevelCount(range, 1);
        VkImageSubresourceRange.nbaseArrayLayer(range, 0);
        VkImageSubresourceRange.nlayerCount(range, 1);
    }

    /**
     * Bind one descriptor set, with no dynamic offsets.
     *
     * @param commandBuffer The command buffer.
     * @param bindPoint The pipeline bind point.
     * @param layout The pipeline layout.
     * @param firstSet The set number.
     * @param set The set.
     */
    public static void bindDescriptorSets(
            @NonNull VkCommandBuffer commandBuffer,
            int bindPoint,
            long layout,
            int firstSet,
            long set) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long sets = stack.nmalloc(HANDLE_BYTES, HANDLE_BYTES);
            memPutLong(sets, set);
            nvkCmdBindDescriptorSets(commandBuffer, bindPoint, layout, firstSet, 1, sets, 0, NULL);
        }
    }

    /**
     * Bind consecutive descriptor sets from an array, with no dynamic offsets.
     *
     * @param commandBuffer The command buffer.
     * @param bindPoint The pipeline bind point.
     * @param layout The pipeline layout.
     * @param firstSet The first set's number.
     * @param sets The sets, in order.
     */
    public static void bindDescriptorSets(
            @NonNull VkCommandBuffer commandBuffer,
            int bindPoint,
            long layout,
            int firstSet,
            long @NonNull [] sets) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long values = stack.nmalloc(HANDLE_BYTES, sets.length * HANDLE_BYTES);
            for (int i = 0; i < sets.length; ++i) {
                memPutLong(values + (long) i * HANDLE_BYTES, sets[i]);
            }
            nvkCmdBindDescriptorSets(
                    commandBuffer, bindPoint, layout, firstSet, sets.length, values, 0, NULL);
        }
    }

    /**
     * Bind two consecutive descriptor sets, with no dynamic offsets.
     *
     * @param commandBuffer The command buffer.
     * @param bindPoint The pipeline bind point.
     * @param layout The pipeline layout.
     * @param firstSet The first set's number.
     * @param first The first set.
     * @param second The set after it.
     */
    public static void bindDescriptorSets(
            @NonNull VkCommandBuffer commandBuffer,
            int bindPoint,
            long layout,
            int firstSet,
            long first,
            long second) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long sets = stack.nmalloc(HANDLE_BYTES, 2 * HANDLE_BYTES);
            memPutLong(sets, first);
            memPutLong(sets + HANDLE_BYTES, second);
            nvkCmdBindDescriptorSets(commandBuffer, bindPoint, layout, firstSet, 2, sets, 0, NULL);
        }
    }

    /**
     * Bind three consecutive descriptor sets, with no dynamic offsets.
     *
     * @param commandBuffer The command buffer.
     * @param bindPoint The pipeline bind point.
     * @param layout The pipeline layout.
     * @param firstSet The first set's number.
     * @param first The first set.
     * @param second The set after it.
     * @param third The set after that.
     */
    public static void bindDescriptorSets(
            @NonNull VkCommandBuffer commandBuffer,
            int bindPoint,
            long layout,
            int firstSet,
            long first,
            long second,
            long third) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long sets = stack.nmalloc(HANDLE_BYTES, 3 * HANDLE_BYTES);
            memPutLong(sets, first);
            memPutLong(sets + HANDLE_BYTES, second);
            memPutLong(sets + 2 * HANDLE_BYTES, third);
            nvkCmdBindDescriptorSets(commandBuffer, bindPoint, layout, firstSet, 3, sets, 0, NULL);
        }
    }

    /**
     * Set viewport 0, with depths from 0 to 1.
     *
     * @param commandBuffer The command buffer.
     * @param x Its left, in pixels.
     * @param y Its top, in pixels; the bottom for a flipped viewport.
     * @param width Its width, in pixels.
     * @param height Its height, in pixels; negative to flip it.
     */
    public static void viewport(
            @NonNull VkCommandBuffer commandBuffer, float x, float y, float width, float height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long viewport = stack.nmalloc(VkViewport.ALIGNOF, VkViewport.SIZEOF);
            VkViewport.nx(viewport, x);
            VkViewport.ny(viewport, y);
            VkViewport.nwidth(viewport, width);
            VkViewport.nheight(viewport, height);
            VkViewport.nminDepth(viewport, 0);
            VkViewport.nmaxDepth(viewport, 1);
            nvkCmdSetViewport(commandBuffer, 0, 1, viewport);
        }
    }

    /**
     * Set scissor 0.
     *
     * @param commandBuffer The command buffer.
     * @param x Its left, in pixels.
     * @param y Its top, in pixels.
     * @param width Its width, in pixels.
     * @param height Its height, in pixels.
     */
    public static void scissor(
            @NonNull VkCommandBuffer commandBuffer, int x, int y, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long rect = stack.nmalloc(VkRect2D.ALIGNOF, VkRect2D.SIZEOF);
            VkOffset2D.nx(rect + VkRect2D.OFFSET, x);
            VkOffset2D.ny(rect + VkRect2D.OFFSET, y);
            VkExtent2D.nwidth(rect + VkRect2D.EXTENT, width);
            VkExtent2D.nheight(rect + VkRect2D.EXTENT, height);
            nvkCmdSetScissor(commandBuffer, 0, 1, rect);
        }
    }

    /**
     * Bind one vertex buffer.
     *
     * @param commandBuffer The command buffer.
     * @param binding The binding.
     * @param buffer The buffer.
     * @param offset Where its vertices start, in bytes.
     */
    public static void bindVertexBuffer(
            @NonNull VkCommandBuffer commandBuffer, int binding, long buffer, long offset) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long values = stack.nmalloc(HANDLE_BYTES, 2 * HANDLE_BYTES);
            memPutLong(values, buffer);
            memPutLong(values + HANDLE_BYTES, offset);
            nvkCmdBindVertexBuffers(commandBuffer, binding, 1, values, values + HANDLE_BYTES);
        }
    }
}
