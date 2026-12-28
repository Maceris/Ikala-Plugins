package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_WHOLE_SIZE;
import static org.lwjgl.vulkan.VK10.vkAllocateDescriptorSets;
import static org.lwjgl.vulkan.VK10.vkCreateDescriptorPool;
import static org.lwjgl.vulkan.VK10.vkCreateDescriptorSetLayout;
import static org.lwjgl.vulkan.VK10.vkDestroyDescriptorPool;
import static org.lwjgl.vulkan.VK10.vkDestroyDescriptorSetLayout;
import static org.lwjgl.vulkan.VK10.vkUpdateDescriptorSets;

import com.ikalagaming.graphics.GraphicsManager;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A descriptor set for each frame in flight, all with one layout, from a pool of their own. Each
 * frame's is only updated once the GPU is done with that frame. Add the bindings, then create.
 */
public final class DescriptorSets {

    /**
     * One descriptor of the layout.
     *
     * @param binding Its binding number.
     * @param type The VkDescriptorType.
     * @param stages The VkShaderStageFlags that read it.
     */
    private record Binding(int binding, int type, int stages) {}

    private final List<Binding> bindings = new ArrayList<>();

    /** VkDescriptorSetLayout, VK_NULL_HANDLE until created. */
    private long layout = VK_NULL_HANDLE;

    /** VkDescriptorPool, VK_NULL_HANDLE until created. */
    private long pool = VK_NULL_HANDLE;

    /** The VkDescriptorSet for each frame in flight, VK_NULL_HANDLE until created. */
    private final long[] sets = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /**
     * Add a descriptor to the layout, before creating the sets.
     *
     * @param binding Its binding number.
     * @param type The VkDescriptorType.
     * @param stages The VkShaderStageFlags that read it.
     * @return These sets.
     */
    public DescriptorSets binding(int binding, int type, int stages) {
        bindings.add(new Binding(binding, type, stages));
        return this;
    }

    /**
     * Create the layout and a set for each frame.
     *
     * @param state The Vulkan state.
     */
    public void create(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.callocLong(1);
            final VkDescriptorSetLayoutBinding.Buffer layoutBindings =
                    VkDescriptorSetLayoutBinding.calloc(bindings.size(), stack);
            final Map<Integer, Integer> counts = new TreeMap<>();
            for (int i = 0; i < bindings.size(); ++i) {
                final Binding from = bindings.get(i);
                layoutBindings
                        .get(i)
                        .binding(from.binding())
                        .descriptorType(from.type())
                        .descriptorCount(1)
                        .stageFlags(from.stages());
                counts.merge(from.type(), sets.length, Integer::sum);
            }
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical,
                            VkDescriptorSetLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pBindings(layoutBindings),
                            null,
                            out));
            layout = out.get(0);

            final VkDescriptorPoolSize.Buffer sizes =
                    VkDescriptorPoolSize.calloc(counts.size(), stack);
            int next = 0;
            for (Map.Entry<Integer, Integer> count : counts.entrySet()) {
                sizes.get(next++).type(count.getKey()).descriptorCount(count.getValue());
            }
            checkError(
                    vkCreateDescriptorPool(
                            state.device.logical,
                            VkDescriptorPoolCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .maxSets(sets.length)
                                    .pPoolSizes(sizes),
                            null,
                            out));
            pool = out.get(0);

            final LongBuffer layouts = stack.mallocLong(sets.length);
            for (int i = 0; i < sets.length; ++i) {
                layouts.put(i, layout);
            }
            checkError(
                    vkAllocateDescriptorSets(
                            state.device.logical,
                            VkDescriptorSetAllocateInfo.calloc(stack)
                                    .sType$Default()
                                    .descriptorPool(pool)
                                    .pSetLayouts(layouts),
                            sets));
        }
    }

    /**
     * Point one frame's descriptor at the whole of a buffer. For setting up: it allocates.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     * @param binding The binding number.
     * @param type The VkDescriptorType.
     * @param buffer The VkBuffer.
     */
    public void write(@NonNull VulkanState state, int frame, int binding, int type, long buffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
            info.get(0).buffer(buffer).offset(0).range(VK_WHOLE_SIZE);
            final VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1, stack);
            writes.get(0)
                    .sType$Default()
                    .dstSet(sets[frame])
                    .dstBinding(binding)
                    .descriptorCount(1)
                    .descriptorType(type)
                    .pBufferInfo(info);
            vkUpdateDescriptorSets(state.device.logical, writes, null);
        }
    }

    /**
     * The layout the sets share.
     *
     * @return The VkDescriptorSetLayout, VK_NULL_HANDLE until created.
     */
    public long getLayout() {
        return layout;
    }

    /**
     * A frame's set.
     *
     * @param frame The frame in flight.
     * @return The VkDescriptorSet, VK_NULL_HANDLE until created.
     */
    public long get(int frame) {
        return sets[frame];
    }

    /**
     * Destroy the sets and their layout. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void destroy(@NonNull VulkanState state) {
        // Freed along with the pool
        Arrays.fill(sets, VK_NULL_HANDLE);
        vkDestroyDescriptorPool(state.device.logical, pool, null);
        pool = VK_NULL_HANDLE;
        vkDestroyDescriptorSetLayout(state.device.logical, layout, null);
        layout = VK_NULL_HANDLE;
        bindings.clear();
    }
}
