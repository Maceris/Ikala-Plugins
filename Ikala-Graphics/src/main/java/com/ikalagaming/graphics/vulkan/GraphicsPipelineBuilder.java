package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK10.*;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Makes graphics pipelines for dynamic rendering. Every pipeline has one sample per pixel and a
 * dynamic viewport and scissor. Unless told otherwise it draws triangles, filled and not culled,
 * reads no vertex buffer, has no attachments, doesn't blend, and has no depth state.
 *
 * <p>For setting up only: it allocates.
 */
public final class GraphicsPipelineBuilder {

    /** Every channel of a color attachment. */
    private static final int ALL_CHANNELS =
            VK_COLOR_COMPONENT_R_BIT
                    | VK_COLOR_COMPONENT_G_BIT
                    | VK_COLOR_COMPONENT_B_BIT
                    | VK_COLOR_COMPONENT_A_BIT;

    /**
     * A vertex attribute.
     *
     * @param location Its location in the shader.
     * @param format The VkFormat.
     * @param offset Where it is in the vertex, in bytes.
     */
    private record Attribute(int location, int format, int offset) {}

    private final VkPipelineShaderStageCreateInfo.Buffer stages;
    private final long layout;
    private final List<Attribute> attributes = new ArrayList<>();

    /** The size of a vertex in bytes, 0 for no vertex buffer. */
    private int vertexSize;

    private int topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    private int[] colorFormats = {};

    /** Which channels each color attachment takes, as many as there are formats. */
    private int[] writeMasks = {};

    private int depthFormat = VK_FORMAT_UNDEFINED;
    private boolean blend;
    private int sourceColor;
    private int destinationColor;
    private int sourceAlpha;
    private int destinationAlpha;

    /** Whether there is depth state at all. */
    private boolean depthState;

    private boolean depthTest;
    private boolean depthWrite;
    private int depthCompare;
    private int polygonMode = VK_POLYGON_MODE_FILL;
    private int cullMode = VK_CULL_MODE_NONE;
    private int frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    private boolean depthBias;
    private float depthBiasConstant;
    private float depthBiasSlope;

    /**
     * Start a pipeline with all of a shader's stages.
     *
     * @param shader The shader.
     * @param layout The VkPipelineLayout.
     */
    public GraphicsPipelineBuilder(@NonNull ShaderVulkan shader, long layout) {
        this(shader.shaderStages, layout);
    }

    /**
     * Start a pipeline.
     *
     * @param stages The shader stages, which must last until the pipeline is made.
     * @param layout The VkPipelineLayout.
     */
    public GraphicsPipelineBuilder(
            @NonNull VkPipelineShaderStageCreateInfo.Buffer stages, long layout) {
        this.stages = stages;
        this.layout = layout;
    }

    /**
     * Read vertices from binding 0.
     *
     * @param size The size of a vertex in bytes.
     * @return This builder.
     */
    public GraphicsPipelineBuilder vertices(int size) {
        vertexSize = size;
        return this;
    }

    /**
     * Read an attribute of the vertices.
     *
     * @param location Its location in the shader.
     * @param format The VkFormat.
     * @param offset Where it is in the vertex, in bytes.
     * @return This builder.
     */
    public GraphicsPipelineBuilder attribute(int location, int format, int offset) {
        attributes.add(new Attribute(location, format, offset));
        return this;
    }

    /**
     * Set what the vertices make.
     *
     * @param value The VkPrimitiveTopology.
     * @return This builder.
     */
    public GraphicsPipelineBuilder topology(int value) {
        topology = value;
        return this;
    }

    /**
     * Set the color attachments, which take every channel.
     *
     * @param formats The VkFormats, in order.
     * @return This builder.
     */
    public GraphicsPipelineBuilder colorFormats(int @NonNull ... formats) {
        colorFormats = formats.clone();
        writeMasks = new int[formats.length];
        Arrays.fill(writeMasks, ALL_CHANNELS);
        return this;
    }

    /**
     * Leave a color attachment as it is.
     *
     * @param index Which of {@link #colorFormats(int...)}, which must be set before.
     * @return This builder.
     */
    public GraphicsPipelineBuilder skipColor(int index) {
        writeMasks[index] = 0;
        return this;
    }

    /**
     * Set the depth attachment.
     *
     * @param format The VkFormat.
     * @return This builder.
     */
    public GraphicsPipelineBuilder depthFormat(int format) {
        depthFormat = format;
        return this;
    }

    /**
     * Add to every color attachment, color and alpha alike.
     *
     * @param source The VkBlendFactor for what is drawn.
     * @param destination The VkBlendFactor for what is there.
     * @return This builder.
     */
    public GraphicsPipelineBuilder blend(int source, int destination) {
        return blend(source, destination, source, destination);
    }

    /**
     * Add to every color attachment.
     *
     * @param sourceColor The VkBlendFactor for the color drawn.
     * @param destinationColor The VkBlendFactor for the color there.
     * @param sourceAlpha The VkBlendFactor for the alpha drawn.
     * @param destinationAlpha The VkBlendFactor for the alpha there.
     * @return This builder.
     */
    public GraphicsPipelineBuilder blend(
            int sourceColor, int destinationColor, int sourceAlpha, int destinationAlpha) {
        blend = true;
        this.sourceColor = sourceColor;
        this.destinationColor = destinationColor;
        this.sourceAlpha = sourceAlpha;
        this.destinationAlpha = destinationAlpha;
        return this;
    }

    /**
     * Set the depth state.
     *
     * @param test Whether to test depth.
     * @param write Whether to write depth, which needs the test on.
     * @param compare The VkCompareOp that passes.
     * @return This builder.
     */
    public GraphicsPipelineBuilder depth(boolean test, boolean write, int compare) {
        depthState = true;
        depthTest = test;
        depthWrite = write;
        depthCompare = compare;
        return this;
    }

    /**
     * Cull faces.
     *
     * @param mode The VkCullModeFlags.
     * @param front The VkFrontFace.
     * @return This builder.
     */
    public GraphicsPipelineBuilder cull(int mode, int front) {
        cullMode = mode;
        frontFace = front;
        return this;
    }

    /**
     * Set how triangles are filled.
     *
     * @param mode The VkPolygonMode.
     * @return This builder.
     */
    public GraphicsPipelineBuilder polygonMode(int mode) {
        polygonMode = mode;
        return this;
    }

    /**
     * Push depth away.
     *
     * @param constant How far, in the depth format's smallest steps.
     * @param slope How much farther for each unit of slope.
     * @return This builder.
     */
    public GraphicsPipelineBuilder depthBias(float constant, float slope) {
        depthBias = true;
        depthBiasConstant = constant;
        depthBiasSlope = slope;
        return this;
    }

    /**
     * Make the pipeline.
     *
     * @param state The Vulkan state.
     * @return The VkPipeline.
     */
    public long create(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkPipelineVertexInputStateCreateInfo vertexInput =
                    VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            if (vertexSize > 0) {
                vertexInput
                        .pVertexBindingDescriptions(binding(stack))
                        .pVertexAttributeDescriptions(attributes(stack));
            }
            final VkPipelineRenderingCreateInfo rendering =
                    VkPipelineRenderingCreateInfo.calloc(stack)
                            .sType$Default()
                            .depthAttachmentFormat(depthFormat);
            final VkPipelineColorBlendStateCreateInfo colorBlend =
                    VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default();
            if (colorFormats.length > 0) {
                rendering
                        .colorAttachmentCount(colorFormats.length)
                        .pColorAttachmentFormats(stack.ints(colorFormats));
                colorBlend.pAttachments(blends(stack));
            }
            final VkPipelineDepthStencilStateCreateInfo depth =
                    depthState
                            ? VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .depthTestEnable(depthTest)
                                    .depthWriteEnable(depthWrite)
                                    .depthCompareOp(depthCompare)
                            : null;
            final VkGraphicsPipelineCreateInfo.Buffer infos =
                    VkGraphicsPipelineCreateInfo.calloc(1, stack);
            infos.get(0)
                    .sType$Default()
                    .pNext(rendering)
                    .stageCount(stages.remaining())
                    .pStages(stages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(
                            VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .topology(topology))
                    .pViewportState(
                            VkPipelineViewportStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .viewportCount(1)
                                    .scissorCount(1))
                    .pRasterizationState(
                            VkPipelineRasterizationStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .polygonMode(polygonMode)
                                    .cullMode(cullMode)
                                    .frontFace(frontFace)
                                    .depthBiasEnable(depthBias)
                                    .depthBiasConstantFactor(depthBiasConstant)
                                    .depthBiasSlopeFactor(depthBiasSlope)
                                    // Wide lines aren't available on MoltenVK
                                    .lineWidth(1.0f))
                    .pMultisampleState(
                            VkPipelineMultisampleStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
                    .pDepthStencilState(depth)
                    .pColorBlendState(colorBlend)
                    .pDynamicState(
                            VkPipelineDynamicStateCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pDynamicStates(
                                            stack.ints(
                                                    VK_DYNAMIC_STATE_VIEWPORT,
                                                    VK_DYNAMIC_STATE_SCISSOR)))
                    .layout(layout)
                    .renderPass(VK_NULL_HANDLE);
            final LongBuffer out = stack.callocLong(1);
            checkError(
                    vkCreateGraphicsPipelines(
                            state.device.logical, VK_NULL_HANDLE, infos, null, out));
            return out.get(0);
        }
    }

    /**
     * Describe the vertex buffer.
     *
     * @param stack The stack to allocate on.
     * @return The one binding.
     */
    private VkVertexInputBindingDescription.Buffer binding(@NonNull MemoryStack stack) {
        final VkVertexInputBindingDescription.Buffer bindings =
                VkVertexInputBindingDescription.calloc(1, stack);
        bindings.get(0).binding(0).stride(vertexSize).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
        return bindings;
    }

    /**
     * Describe the attributes.
     *
     * @param stack The stack to allocate on.
     * @return The attributes, in the order they were added.
     */
    private VkVertexInputAttributeDescription.Buffer attributes(@NonNull MemoryStack stack) {
        final VkVertexInputAttributeDescription.Buffer out =
                VkVertexInputAttributeDescription.calloc(attributes.size(), stack);
        for (int i = 0; i < attributes.size(); ++i) {
            final Attribute from = attributes.get(i);
            out.get(i)
                    .binding(0)
                    .location(from.location())
                    .format(from.format())
                    .offset(from.offset());
        }
        return out;
    }

    /**
     * Describe how each color attachment takes what is drawn.
     *
     * @param stack The stack to allocate on.
     * @return One for each color attachment.
     */
    private VkPipelineColorBlendAttachmentState.Buffer blends(@NonNull MemoryStack stack) {
        final VkPipelineColorBlendAttachmentState.Buffer out =
                VkPipelineColorBlendAttachmentState.calloc(colorFormats.length, stack);
        for (int i = 0; i < colorFormats.length; ++i) {
            out.get(i).blendEnable(blend).colorWriteMask(writeMasks[i]);
            if (blend) {
                out.get(i)
                        .srcColorBlendFactor(sourceColor)
                        .dstColorBlendFactor(destinationColor)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(sourceAlpha)
                        .dstAlphaBlendFactor(destinationAlpha)
                        .alphaBlendOp(VK_BLEND_OP_ADD);
            }
        }
        return out;
    }
}
