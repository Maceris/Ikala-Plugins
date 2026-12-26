package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.glfw.GLFWVulkan.glfwGetPhysicalDevicePresentationSupport;
import static org.lwjgl.glfw.GLFWVulkan.glfwGetRequiredInstanceExtensions;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.EXTDebugUtils.*;
import static org.lwjgl.vulkan.KHRPortabilityEnumeration.*;
import static org.lwjgl.vulkan.KHRPortabilitySubset.VK_KHR_PORTABILITY_SUBSET_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.*;
import com.ikalagaming.graphics.bake.BakeSources;
import com.ikalagaming.graphics.bake.BakedVertex;
import com.ikalagaming.graphics.exceptions.RenderException;
import com.ikalagaming.graphics.exceptions.ShaderException;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.graph.SkyOcclusion;
import com.ikalagaming.graphics.graph.SunShadowCache;
import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.gui.data.DrawData;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.stages.GuiRender;
import com.ikalagaming.graphics.vulkan.ultra.UltraRenderer;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nullable;

@Slf4j
public class VulkanInstance {

    /**
     * The maximum number of bindless textures we could support. The actual number that is supported
     * may be lower due to runtime physical GPU limits, but it will never be higher.
     */
    public static final int MAX_BINDLESS_TEXTURE_COUNT = 10_000;

    /** The debug fragment shader, which several stages use. */
    private static final String DEBUG_FRAGMENT = "shaders/debug.frag";

    /** How often each debug message came, so ones repeated every frame don't fill the log. */
    private static final MessageRepeats MESSAGE_REPEATS = new MessageRepeats();

    /** The windows that acquired an image this frame, kept to be reused. Render thread. */
    private final List<Presentation> acquiredScratch = new ArrayList<>();

    /** The lights vertex shader, which several stages use. */
    private static final String LIGHTS_VERTEX = "shaders/lights.vert";

    /** The OIT splat fragment shader, which several stages use. */
    private static final String OIT_SPLAT_FRAGMENT = "shaders/oit_splat.frag";

    /** The particle vertex shader, which several stages use. */
    private static final String PARTICLE_VERTEX = "shaders/particle.vert";

    /** The scene fragment shader, which several stages use. */
    private static final String SCENE_FRAGMENT = "shaders/scene.frag";

    /** The shadow baked cutout vertex shader, which several stages use. */
    private static final String SHADOW_BAKED_CUTOUT_VERTEX = "shaders/shadow_baked_cutout.vert";

    /** The shadow brick vertex shader, which several stages use. */
    private static final String SHADOW_BRICK_VERTEX = "shaders/shadow_brick.vert";

    /** The shadow cutout fragment shader, which several stages use. */
    private static final String SHADOW_CUTOUT_FRAGMENT = "shaders/shadow_cutout.frag";

    /** The shadow cutout vertex shader, which several stages use. */
    private static final String SHADOW_CUTOUT_VERTEX = "shaders/shadow_cutout.vert";

    /** The translucent fragment shader, which several stages use. */
    private static final String TRANSLUCENT_FRAGMENT = "shaders/translucent.frag";

    /** The translucent vertex shader, which several stages use. */
    private static final String TRANSLUCENT_VERTEX = "shaders/translucent.vert";

    /** The translucent baked vertex shader, which several stages use. */
    private static final String TRANSLUCENT_BAKED_VERTEX = "shaders/translucent_baked.vert";

    /** The volume vertex shader, which several stages use. */
    private static final String VOLUME_VERTEX = "shaders/volume.vert";

    private static final List<String> REQUIRED_INSTANCE_EXTENSION_NAMES =
            List.of(VK_KHR_SURFACE_EXTENSION_NAME);
    private static final ByteBuffer[] REQUIRED_INSTANCE_EXTENSIONS =
            REQUIRED_INSTANCE_EXTENSION_NAMES.stream()
                    .map(MemoryUtil::memASCII)
                    .toArray(ByteBuffer[]::new);

    private static final List<String> REQUIRED_DEVICE_EXTENSION_NAMES =
            List.of(VK_KHR_SWAPCHAIN_EXTENSION_NAME);
    private static final ByteBuffer[] REQUIRED_DEVICE_EXTENSIONS =
            REQUIRED_DEVICE_EXTENSION_NAMES.stream()
                    .map(MemoryUtil::memASCII)
                    .toArray(ByteBuffer[]::new);

    /** Device extensions hardware ray tracing needs, all enabled together when present. */
    public static final List<String> RAY_TRACING_EXTENSION_NAMES =
            List.of(
                    KHRAccelerationStructure.VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME,
                    KHRRayQuery.VK_KHR_RAY_QUERY_EXTENSION_NAME,
                    KHRDeferredHostOperations.VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME);

    /**
     * Whether ray tracing may be used where the device has it. {@code
     * -Dikala.vulkan.rayTracing=false} runs as a device without it would, hiding Ultra quality.
     */
    private static final boolean RAY_TRACING_ALLOWED =
            Boolean.parseBoolean(System.getProperty("ikala.vulkan.rayTracing", "true"));

    /** The list of validation layers we want if validation is enabled. */
    private static final String[] VALIDATION_LAYERS = {"VK_LAYER_KHRONOS_validation"};

    /**
     * Whether to try to enable validation layers and logging. If the layers aren't installed, as
     * when running directly on MoltenVK without a loader, we log a warning and run without them. On
     * unless {@code -Dikala.vulkan.validation=false}, for measuring the CPU without the layers' own
     * checks, which can cost several milliseconds a frame.
     */
    private static final boolean ENABLE_VALIDATION =
            Boolean.parseBoolean(System.getProperty("ikala.vulkan.validation", "true"));

    /**
     * Check for an error, and if there is one then log it and throw an exception.
     *
     * @param errorCode The result from a Vulkan function.
     * @throws RenderException If the error code is not 0.
     */
    public static void checkError(int errorCode) {
        if (errorCode != 0) {
            final String errorName =
                    switch (errorCode) {
                            // Vulkan 1.0 errors
                        case VK_ERROR_OUT_OF_HOST_MEMORY -> "VK_ERROR_OUT_OF_HOST_MEMORY";
                        case VK_ERROR_OUT_OF_DEVICE_MEMORY -> "VK_ERROR_OUT_OF_DEVICE_MEMORY";
                        case VK_ERROR_INITIALIZATION_FAILED -> "VK_ERROR_INITIALIZATION_FAILED";
                        case VK_ERROR_DEVICE_LOST -> "VK_ERROR_DEVICE_LOST";
                        case VK_ERROR_MEMORY_MAP_FAILED -> "VK_ERROR_MEMORY_MAP_FAILED";
                        case VK_ERROR_LAYER_NOT_PRESENT -> "VK_ERROR_LAYER_NOT_PRESENT";
                        case VK_ERROR_EXTENSION_NOT_PRESENT -> "VK_ERROR_EXTENSION_NOT_PRESENT";
                        case VK_ERROR_FEATURE_NOT_PRESENT -> "VK_ERROR_FEATURE_NOT_PRESENT";
                        case VK_ERROR_INCOMPATIBLE_DRIVER -> "VK_ERROR_INCOMPATIBLE_DRIVER";
                        case VK_ERROR_TOO_MANY_OBJECTS -> "VK_ERROR_TOO_MANY_OBJECTS";
                        case VK_ERROR_FORMAT_NOT_SUPPORTED -> "VK_ERROR_FORMAT_NOT_SUPPORTED";
                        case VK_ERROR_FRAGMENTED_POOL -> "VK_ERROR_FRAGMENTED_POOL";
                        case VK_ERROR_UNKNOWN -> "VK_ERROR_UNKNOWN";
                        case VK_ERROR_VALIDATION_FAILED -> "VK_ERROR_VALIDATION_FAILED";

                            // Vulkan 1.1 errors
                        case VK_ERROR_OUT_OF_POOL_MEMORY -> "VK_ERROR_OUT_OF_POOL_MEMORY";
                        case VK_ERROR_INVALID_EXTERNAL_HANDLE -> "VK_ERROR_INVALID_EXTERNAL_HANDLE";

                            // Vulkan 1.2 errors
                        case VK_ERROR_FRAGMENTATION -> "VK_ERROR_FRAGMENTATION";
                        case VK_ERROR_INVALID_OPAQUE_CAPTURE_ADDRESS ->
                                "VK_ERROR_INVALID_OPAQUE_CAPTURE_ADDRESS";

                            // Surfaces and swapchains
                        case VK_ERROR_SURFACE_LOST_KHR -> "VK_ERROR_SURFACE_LOST_KHR";
                        case VK_ERROR_NATIVE_WINDOW_IN_USE_KHR ->
                                "VK_ERROR_NATIVE_WINDOW_IN_USE_KHR";
                        case VK_ERROR_OUT_OF_DATE_KHR -> "VK_ERROR_OUT_OF_DATE_KHR";
                        case VK_SUBOPTIMAL_KHR -> "VK_SUBOPTIMAL_KHR";

                            // Not errors, but not success either
                        case VK_NOT_READY -> "VK_NOT_READY";
                        case VK_TIMEOUT -> "VK_TIMEOUT";
                        case VK_INCOMPLETE -> "VK_INCOMPLETE";

                            // Vulkan 1.3 errors
                            // Nothing for now

                            // Fallback
                        default -> "Unrecognized error code";
                    };

            var message =
                    SafeResourceLoader.format(
                            "Vulkan error {} ({})", String.format("0x%X", errorCode), errorName);
            log.error(message);
            throw new RenderException(message);
        }
    }

    /** The message id the Vulkan loader gives its own messages. */
    static final String LOADER_MESSAGE_ID = "Loader Message";

    /**
     * How the loader's messages about a layer start. Those warn about layers other programs
     * install, such as overlays (an older API version, a name off the naming standard), which we
     * can't fix, so they are logged as info.
     */
    static final String LOADER_LAYER_PREFIX = "Layer ";

    /**
     * Whether a debug message is the loader's note about a layer other programs install, rather
     * than about us.
     *
     * @param messageTypes The type(s) of the message.
     * @param messageId The message's id name, or null.
     * @param message The message.
     * @return Whether to log it as info.
     */
    static boolean isLoaderLayerNote(
            int messageTypes, @Nullable String messageId, @Nullable String message) {
        return (messageTypes & VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT) != 0
                && LOADER_MESSAGE_ID.equals(messageId)
                && message != null
                && message.startsWith(LOADER_LAYER_PREFIX);
    }

    /**
     * Log a debug message from Vulkan. Intended to be used by the {@link #debugLogger}, not called
     * by us.
     *
     * @param messageSeverity The severity of the message.
     * @param messageTypes The type(s) of the message.
     * @param callbackDataPointer A pointer for messenger callback data.
     * @param userDataPointer Ignored by us.
     * @return VK_FALSE, as mandated by Vulkan.
     */
    private static int logDebugMessage(
            int messageSeverity, int messageTypes, long callbackDataPointer, long userDataPointer) {
        VkDebugUtilsMessengerCallbackDataEXT data =
                VkDebugUtilsMessengerCallbackDataEXT.create(callbackDataPointer);

        final int seen = MESSAGE_REPEATS.seen(data.messageIdNumber(), data.pMessageIdNameString());
        if (seen > MessageRepeats.LIMIT) {
            return VK_FALSE;
        }
        final var messageFormat =
                seen == MessageRepeats.LIMIT
                        ? "[{}] {} - {} (logged "
                                + MessageRepeats.LIMIT
                                + " times; later copies are only counted)"
                        : "[{}] {} - {}";

        final String type = mapDebugMessageTypeName(messageTypes);

        if ((messageSeverity & VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) != 0) {
            log.error(messageFormat, type, data.pMessageIdNameString(), data.pMessageString());
        } else if ((messageSeverity & VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT) != 0
                && !isLoaderLayerNote(
                        messageTypes, data.pMessageIdNameString(), data.pMessageString())) {
            log.warn(messageFormat, type, data.pMessageIdNameString(), data.pMessageString());
        } else if ((messageSeverity & VK_DEBUG_UTILS_MESSAGE_SEVERITY_VERBOSE_BIT_EXT) != 0) {
            log.debug(messageFormat, type, data.pMessageIdNameString(), data.pMessageString());
        } else {
            // Info or anything else
            log.info(messageFormat, type, data.pMessageIdNameString(), data.pMessageString());
        }

        return VK_FALSE;
    }

    /**
     * Convert a debug message type to a string form.
     *
     * @param types The message type provided by Vulkan.
     * @return The string name for debugging.
     */
    private static String mapDebugMessageTypeName(int types) {
        if ((types & VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT) != 0) {
            return "General";
        }
        if ((types & VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT) != 0) {
            return "Validation";
        }
        if ((types & VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT) != 0) {
            return "Performance";
        }
        return "Unknown";
    }

    /**
     * Populate the list of required instance extensions based on what we need to run.
     *
     * @param requiredExtensionNames The buffer to store the required extension names in.
     */
    private static void populateRequiredExtensions(@NonNull PointerBuffer requiredExtensionNames) {
        PointerBuffer glfwExtensionNames = glfwGetRequiredInstanceExtensions();
        if (glfwExtensionNames == null) {
            final var message = "Failed to find required GLFW extension names";
            log.error(message);
            throw new RenderException(message);
        }

        for (int i = 0; i < glfwExtensionNames.limit(); ++i) {
            requiredExtensionNames.put(glfwExtensionNames.get(i));
        }

        assert REQUIRED_INSTANCE_EXTENSIONS.length == REQUIRED_INSTANCE_EXTENSION_NAMES.size();

        var limit = glfwExtensionNames.limit();

        for (int i = 0; i < REQUIRED_INSTANCE_EXTENSIONS.length; ++i) {
            boolean duplicate = false;
            for (int j = 0; j < limit; ++j) {
                if (requiredExtensionNames
                        .getStringASCII(j)
                        .equals(REQUIRED_INSTANCE_EXTENSION_NAMES.get(i))) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                requiredExtensionNames.put(REQUIRED_INSTANCE_EXTENSIONS[i]);
                ++limit;
            }
        }
    }

    private final IntBuffer intOutput = MemoryUtil.memAllocInt(1);
    private final LongBuffer longOutput = MemoryUtil.memAllocLong(1);
    private final PointerBuffer pointerOutput = MemoryUtil.memAllocPointer(1);

    private final VkDebugUtilsMessengerCallbackEXT debugLogger =
            VkDebugUtilsMessengerCallbackEXT.create(VulkanInstance::logDebugMessage);

    /** Tracks the state and handles. */
    private final VulkanState state = new VulkanState();

    /** Whether frames are rendered without windows, only for frame captures. */
    private boolean headless;

    private RenderConfig renderConfig;

    /** The preview views, drawn one a frame when the world isn't. */
    private final PreviewRenderer previews = new PreviewRenderer();

    private PipelineVulkan pipeline;
    private TextureLoaderVulkan textureLoader;
    private ShaderMap shaderMap;
    private PipelineManagerVulkan pipelineManager;

    /**
     * Check that the specified layers are available, and log a warning if any are not.
     *
     * @param availableLayerNames The layer names that are available.
     * @param requiredLayerNames The layers that we want.
     * @return Whether all the layers are available.
     */
    private boolean checkLayers(
            @NonNull VkLayerProperties.Buffer availableLayerNames,
            PointerBuffer requiredLayerNames) {

        List<String> missingLayers = new ArrayList<>();

        for (int i = 0; i < requiredLayerNames.limit(); ++i) {
            boolean found = false;

            final String required = requiredLayerNames.getStringASCII(i);

            for (int j = 0; j < availableLayerNames.capacity(); ++j) {
                availableLayerNames.position(j);
                if (required.equals(availableLayerNames.layerNameString())) {
                    found = true;
                    break;
                }
            }

            if (!found) {
                missingLayers.add(required);
            }
        }

        if (!missingLayers.isEmpty()) {
            final var layerNames = String.join(", ", missingLayers);
            log.warn("Vulkan layers missing, running without them: {}", layerNames);

            if (log.isDebugEnabled()) {
                List<String> layers = new ArrayList<>();
                for (int j = 0; j < availableLayerNames.capacity(); ++j) {
                    var layer = availableLayerNames.get(j);
                    layers.add(
                            String.format(
                                    "%s (%s)", layer.layerNameString(), layer.descriptionString()));
                }
                log.debug("Found Vulkan layers: {}", String.join(", ", layers));
            }
            return false;
        }
        return true;
    }

    /**
     * Find the names of all the instance extensions available.
     *
     * @return The extension names.
     */
    private List<String> getAvailableInstanceExtensions() {
        checkError(vkEnumerateInstanceExtensionProperties((String) null, intOutput, null));
        List<String> result = new ArrayList<>();
        // Can be too big for the stack, so it's garbage collected instead
        VkExtensionProperties.Buffer properties = VkExtensionProperties.create(intOutput.get(0));
        checkError(vkEnumerateInstanceExtensionProperties((String) null, intOutput, properties));
        for (int i = 0; i < intOutput.get(0); ++i) {
            result.add(properties.get(i).extensionNameString());
        }
        return result;
    }

    /**
     * Render without windows from now on: the scene window gets no swapchain, and frames are only
     * kept for {@link #saveFrame}. Call before the scene window would get its presentation.
     */
    public void setHeadless() {
        headless = true;
        state.headless = true;
    }

    /**
     * Whether frames are rendered without windows, see {@link #setHeadless()}.
     *
     * @return True if headless.
     */
    public boolean isHeadless() {
        return headless;
    }

    /**
     * Save the next frame that draws the scene to a PNG file, without the GUI over it.
     *
     * @param path Where the file goes; folders are made as needed.
     * @return Completed with the path once the file is written, or cancelled if the renderer stops
     *     first.
     */
    public CompletableFuture<Path> saveFrame(@NonNull Path path) {
        return state.frameCapture.request(path);
    }

    /**
     * Save the main window to a PNG file as it is next shown, GUI and all: panels, popups and the
     * scene under them. Windows popped out of the main one aren't in it. Rendering headless, it is
     * the frame as the window would show it.
     *
     * @param path Where the file goes; folders are made as needed.
     * @return Completed with the path once the file is written, or cancelled if the renderer stops
     *     first.
     */
    public CompletableFuture<Path> saveWindow(@NonNull Path path) {
        return state.frameCapture.requestWindow(path);
    }

    /** Clean up all the rendering resources. */
    public void cleanup() {
        checkError(vkDeviceWaitIdle(state.device.logical));
        presentStructs.free();
        // Bakers and level of detail builders read bake sources and hand batches to the level of
        // detail renderer, so they end before anything below is freed
        state.sections.stopWorkers();

        if (state.ultra != null) {
            state.ultra.cleanup(state);
            state.ultra = null;
        }
        pipelineManager.cleanup(state);
        // Queues them up for deletion below
        shaderMap.clearAll();
        // Uploads that never happened, then whatever plugins didn't release
        state.textureUploads.clear(state);
        // Bake pages are the graphics plugin's own, and go before the rest
        state.lodBakes.cleanup(state);
        previews.cleanup(state);
        state.textureRegistry.removeAll().forEach(textureLoader::delete);
        state.geometry.cleanup(state);
        state.bakedGeometry.cleanup(state);
        state.lods.cleanup(state);
        state.skins.cleanup(state);
        state.bakeSources.clear();
        state.sections.cleanup();
        state.frameTimings.cleanup(state);
        state.instances.cleanup(state);

        DeletionQueue.Entry nextEntry = GraphicsManager.getDeletionQueue().pop();
        while (nextEntry != null) {
            deleteResource(nextEntry);
            nextEntry = GraphicsManager.getDeletionQueue().pop();
        }
        // The device is idle, so everything deferred can go now
        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            state.runDeferredFrees(i);
        }
        textureLoader.cleanup();
        state.bindlessTextures.cleanup(state);
        state.bindlessTextures = null;
        state.textureRegistry = null;
        state.textureUploads = null;
        state.geometry = null;
        state.bakedGeometry = null;
        state.lods = null;
        state.skins = null;
        state.bakeSources = null;
        state.sections = null;
        state.frameTimings = null;
        state.instances = null;
        state.stagingRing.cleanup(state);
        state.stagingRing = null;
        state.immediateCommands.cleanup(state);
        state.immediateCommands = null;

        for (Presentation presentation : state.presentations.values()) {
            presentation.destroy(state);
        }
        state.presentations.clear();
        presentationsChanged();

        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroyFence(state.device.logical, state.fences[i], null);
            state.fences[i] = VK_NULL_HANDLE;
        }

        // Frees the command buffers allocated from them too
        vkDestroyCommandPool(state.device.logical, state.commandPoolGraphics, null);
        state.commandPoolGraphics = VK_NULL_HANDLE;
        if (state.hasSeparateTransferQueue) {
            vkDestroyCommandPool(state.device.logical, state.commandPoolTransfer, null);
            state.commandPoolTransfer = VK_NULL_HANDLE;
        }
        state.frameCapture.cleanup(state);
        vmaDestroyAllocator(state.vmaAllocator);
        state.vmaAllocator = VK_NULL_HANDLE;
        vkDestroyDevice(state.device.logical, null);
        cleanupPhysicalDeviceInfo(state.device.physical);
        state.device.physical = null;
        if (state.debugMessenger != VK_NULL_HANDLE) {
            vkDestroyDebugUtilsMessengerEXT(state.instance, state.debugMessenger, null);
            state.debugMessenger = VK_NULL_HANDLE;
        }
        for (final MessageRepeats.Repeated repeated : MESSAGE_REPEATS.takeRepeated()) {
            log.warn("Vulkan message {} came {} times in all", repeated.name(), repeated.count());
        }
        vkDestroyInstance(state.instance, null);
        state.instance = null;

        debugLogger.free();
        MemoryUtil.memFree(intOutput);
        MemoryUtil.memFree(longOutput);
        MemoryUtil.memFree(pointerOutput);
    }

    /**
     * Drop references to the device info structs. They are all garbage collected buffers (created
     * with create() rather than calloc()), so they must not be freed manually.
     *
     * @param deviceInfo The struct to clean up.
     */
    private void cleanupPhysicalDeviceInfo(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        deviceInfo.queueFamilyProperties = null;
    }

    /**
     * Select the physical device and create the logical device and its queues. No window is needed,
     * since GLFW tells us which queue families can present without a surface.
     */
    private void createDevice() {
        state.device.physical = selectPhysicalDevice();
        state.physicalDevices.remove(state.device.physical);
        state.physicalDevices.forEach(this::cleanupPhysicalDeviceInfo);
        state.physicalDevices.clear();

        state.hasSeparateTransferQueue =
                state.device.physical.queueFamilyIndices.roomForSeparateTransferQueue();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceVulkan11Features enabledVk11Features =
                    VkPhysicalDeviceVulkan11Features.calloc(stack);
            enabledVk11Features.sType$Default().shaderDrawParameters(true).pNext(VK_NULL_HANDLE);

            VkPhysicalDeviceVulkan12Features enabledVk12Features =
                    VkPhysicalDeviceVulkan12Features.calloc(stack);
            enabledVk12Features
                    .sType$Default()
                    .bufferDeviceAddress(true)
                    .descriptorBindingPartiallyBound(true)
                    .descriptorBindingSampledImageUpdateAfterBind(true)
                    .descriptorBindingStorageBufferUpdateAfterBind(true)
                    .descriptorBindingUpdateUnusedWhilePending(true)
                    .descriptorBindingVariableDescriptorCount(true)
                    .descriptorIndexing(true)
                    // Level of detail draws take their count from the culling pass
                    .drawIndirectCount(true)
                    .runtimeDescriptorArray(true)
                    .shaderSampledImageArrayNonUniformIndexing(true)
                    .pNext(enabledVk11Features.address());

            VkPhysicalDeviceVulkan13Features enabledVk13Features =
                    VkPhysicalDeviceVulkan13Features.calloc(stack);
            enabledVk13Features
                    .sType$Default()
                    .dynamicRendering(true)
                    .shaderDemoteToHelperInvocation(true)
                    .synchronization2(true)
                    .pNext(enabledVk12Features.address());

            final boolean rayTracing = state.device.physical.rayTracing;
            long featureChain = enabledVk13Features.address();
            if (rayTracing) {
                var rayQuery =
                        VkPhysicalDeviceRayQueryFeaturesKHR.calloc(stack)
                                .sType$Default()
                                .rayQuery(true)
                                .pNext(featureChain);
                var acceleration =
                        VkPhysicalDeviceAccelerationStructureFeaturesKHR.calloc(stack)
                                .sType$Default()
                                .accelerationStructure(true)
                                .pNext(rayQuery.address());
                featureChain = acceleration.address();
            }

            VkPhysicalDeviceFeatures enabledVkFeatures = VkPhysicalDeviceFeatures.calloc(stack);
            enabledVkFeatures
                    .samplerAnisotropy(true)
                    // Block compressed textures, like most DDS files, where the device has them
                    .textureCompressionBC(
                            state.device.physical.deviceFeatures.textureCompressionBC())
                    .fillModeNonSolid(true)
                    // Scene draws use indirect commands with several draws and base instances
                    .multiDrawIndirect(true)
                    .drawIndirectFirstInstance(true)
                    // The transparency splat adds into a buffer from the fragment shader
                    .fragmentStoresAndAtomics(true)
                    // The scene's still meshes leave the g-buffer's motion target alone while
                    // writing the rest, a write mask per attachment
                    .independentBlend(true);

            VkDeviceQueueCreateInfo.Buffer deviceQueueCreateInfos;

            if (!state.hasSeparateTransferQueue) {
                deviceQueueCreateInfos = VkDeviceQueueCreateInfo.calloc(1, stack);

                deviceQueueCreateInfos
                        .get(0)
                        .sType$Default()
                        .pNext(NULL)
                        .flags(0)
                        .queueFamilyIndex(state.device.physical.queueFamilyIndices.graphics())
                        .pQueuePriorities(stack.floats(1.0f));
            } else if (state.device.physical.queueFamilyIndices.transfer()
                    == state.device.physical.queueFamilyIndices.graphics()) {
                // We have 1 queue family, with 2 queues
                deviceQueueCreateInfos = VkDeviceQueueCreateInfo.calloc(2, stack);

                deviceQueueCreateInfos
                        .get(0)
                        .sType$Default()
                        .pNext(NULL)
                        .flags(0)
                        .queueFamilyIndex(state.device.physical.queueFamilyIndices.graphics())
                        .pQueuePriorities(stack.floats(1.0f, 0.5f));
            } else {
                // We have 2 queue families with 1 queue each
                deviceQueueCreateInfos = VkDeviceQueueCreateInfo.calloc(2, stack);

                deviceQueueCreateInfos
                        .get(0)
                        .sType$Default()
                        .pNext(NULL)
                        .flags(0)
                        .queueFamilyIndex(state.device.physical.queueFamilyIndices.graphics())
                        .pQueuePriorities(stack.floats(1.0f));

                deviceQueueCreateInfos
                        .get(1)
                        .sType$Default()
                        .pNext(NULL)
                        .flags(0)
                        .queueFamilyIndex(state.device.physical.queueFamilyIndices.transfer())
                        .pQueuePriorities(stack.floats(1.0f));
            }

            PointerBuffer deviceExtensionNames =
                    stack.mallocPointer(
                            REQUIRED_DEVICE_EXTENSIONS.length
                                    + 1
                                    + RAY_TRACING_EXTENSION_NAMES.size());
            Arrays.stream(REQUIRED_DEVICE_EXTENSIONS).forEach(deviceExtensionNames::put);
            if (rayTracing) {
                RAY_TRACING_EXTENSION_NAMES.forEach(
                        name -> deviceExtensionNames.put(stack.ASCII(name)));
            }
            if (state.device.physical.portabilitySubset) {
                // Required when the device has it, such as MoltenVK on macOS
                deviceExtensionNames.put(stack.ASCII(VK_KHR_PORTABILITY_SUBSET_EXTENSION_NAME));
            }
            deviceExtensionNames.flip();

            VkDeviceCreateInfo deviceCreateInfo = VkDeviceCreateInfo.create();
            deviceCreateInfo
                    .sType$Default()
                    .pEnabledFeatures(enabledVkFeatures)
                    .pNext(featureChain)
                    .pQueueCreateInfos(deviceQueueCreateInfos)
                    .ppEnabledExtensionNames(deviceExtensionNames);

            checkError(
                    vkCreateDevice(
                            state.device.physical.physicalDevice,
                            deviceCreateInfo,
                            null,
                            pointerOutput));

            state.device.logical =
                    new VkDevice(
                            pointerOutput.get(0),
                            state.device.physical.physicalDevice,
                            deviceCreateInfo);
        }

        vkGetDeviceQueue(
                state.device.logical,
                state.device.physical.queueFamilyIndices.graphics(),
                0,
                pointerOutput);
        final long graphicsQueueHandle = pointerOutput.get(0);
        state.device.graphicsQueue = new VkQueue(graphicsQueueHandle, state.device.logical);

        if (state.hasSeparateTransferQueue) {
            int queueIndex = 0;
            if (state.device.physical.queueFamilyIndices.transfer()
                    == state.device.physical.queueFamilyIndices.graphics()) {
                // We are stuck sharing a queue family with graphics, even though there's room for 2
                // queues
                queueIndex = 1;
            }
            vkGetDeviceQueue(
                    state.device.logical,
                    state.device.physical.queueFamilyIndices.transfer(),
                    queueIndex,
                    pointerOutput);
            final long queueHandle = pointerOutput.get(0);
            state.device.transferQueue = new VkQueue(queueHandle, state.device.logical);
        } else {
            state.device.transferQueue = state.device.graphicsQueue;
        }
    }

    /** Create the fence for each frame in flight. Each window has its own semaphores. */
    private void createSynchronizationInfo() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFenceCreateInfo fenceCreateInfo =
                    VkFenceCreateInfo.calloc(stack)
                            .sType$Default()
                            .flags(VK_FENCE_CREATE_SIGNALED_BIT);

            assert state.fences.length == GraphicsManager.MAX_FRAMES_IN_FLIGHT;

            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                checkError(vkCreateFence(state.device.logical, fenceCreateInfo, null, longOutput));
                state.fences[i] = longOutput.get(0);
            }
        }
    }

    /**
     * Set up the vulkan instance.
     *
     * @param applicationName The name of the application.
     * @throws RenderException If an unrecoverable issue occurs setting up vulkan.
     */
    private void createVulkanInstance(@NonNull String applicationName) {
        try (BufferHolder freeThese = new BufferHolder()) {
            PointerBuffer requiredExtensionNames = PointerBuffer.allocateDirect(64);

            populateRequiredExtensions(requiredExtensionNames);
            final List<String> availableExtensions = getAvailableInstanceExtensions();

            /*
             * Implementations that aren't fully conformant, like MoltenVK on macOS, are only listed if we ask for them.
             * Through the Vulkan loader, they are hidden without this.
             */
            final boolean portability =
                    availableExtensions.contains(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
            if (portability) {
                ByteBuffer portabilityName =
                        MemoryUtil.memASCII(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
                freeThese.add(portabilityName);
                requiredExtensionNames.put(portabilityName);
            }

            PointerBuffer requiredLayerNames = null;
            boolean validation = ENABLE_VALIDATION;

            if (validation && !availableExtensions.contains(VK_EXT_DEBUG_UTILS_EXTENSION_NAME)) {
                log.warn(
                        "Missing {}, running without validation",
                        VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
                validation = false;
            }

            if (validation) {
                requiredLayerNames = PointerBuffer.allocateDirect(VALIDATION_LAYERS.length);
                for (String validationLayer : VALIDATION_LAYERS) {
                    ByteBuffer converted = MemoryUtil.memASCII(validationLayer);
                    freeThese.add(converted);
                    requiredLayerNames.put(converted);
                }
                requiredLayerNames.flip();

                checkError(vkEnumerateInstanceLayerProperties(intOutput, null));

                VkLayerProperties.Buffer availableLayers =
                        VkLayerProperties.create(intOutput.get(0));
                checkError(vkEnumerateInstanceLayerProperties(intOutput, availableLayers));

                // Not installed with the Vulkan runtime or MoltenVK, only the SDK
                validation = checkLayers(availableLayers, requiredLayerNames);
                if (!validation) {
                    requiredLayerNames = null;
                }
            }

            if (validation) {
                ByteBuffer debugUtils = MemoryUtil.memASCII(VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
                freeThese.add(debugUtils);
                requiredExtensionNames.put(debugUtils);
            }
            requiredExtensionNames.flip();

            ByteBuffer appName = MemoryUtil.memUTF8(applicationName);
            freeThese.add(appName);
            ByteBuffer engineName = MemoryUtil.memUTF8("Ikala Engine");
            freeThese.add(engineName);

            var applicationInfo =
                    VkApplicationInfo.create()
                            .sType$Default()
                            .pNext(NULL)
                            .pApplicationName(appName)
                            .applicationVersion(1)
                            .pEngineName(engineName)
                            .engineVersion(1)
                            .apiVersion(VK_MAKE_API_VERSION(0, 1, 3, 0));

            var instanceInfo =
                    VkInstanceCreateInfo.create()
                            .sType$Default()
                            .pNext(NULL)
                            .flags(
                                    portability
                                            ? VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR
                                            : 0)
                            .pApplicationInfo(applicationInfo)
                            .ppEnabledLayerNames(requiredLayerNames)
                            .ppEnabledExtensionNames(requiredExtensionNames);

            VkDebugUtilsMessengerCreateInfoEXT debugCreateInfo = null;

            if (validation) {
                debugCreateInfo =
                        VkDebugUtilsMessengerCreateInfoEXT.create()
                                .sType$Default()
                                .pNext(NULL)
                                .flags(0)
                                .messageSeverity(
                                        VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT
                                                | VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT)
                                .messageType(
                                        VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT
                                                | VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT
                                                | VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT)
                                .pfnUserCallback(debugLogger)
                                .pUserData(NULL);
                instanceInfo.pNext(debugCreateInfo.address());
            }

            int error = vkCreateInstance(instanceInfo, null, pointerOutput);
            if (error == VK_ERROR_INCOMPATIBLE_DRIVER) {
                var message = "Could not find a compatible Vulkan driver";
                log.error(message);
                throw new RenderException(message);
            }
            if (error == VK_ERROR_EXTENSION_NOT_PRESENT) {
                var message = "Could not find a required Vulkan extension";
                log.error(message);
                throw new RenderException(message);
            }
            if (error != 0) {
                var message =
                        SafeResourceLoader.format(
                                "Failed to create a Vulkan instance, error code {}", error);
                log.error(message);
                throw new RenderException(message);
            }

            state.instance = new VkInstance(pointerOutput.get(0), instanceInfo);

            if (validation) {
                // The create info chained above only covers instance creation and destruction
                checkError(
                        vkCreateDebugUtilsMessengerEXT(
                                state.instance, debugCreateInfo, null, longOutput));
                state.debugMessenger = longOutput.get(0);
            }

            checkError(vkEnumeratePhysicalDevices(state.instance, intOutput, null));

            if (intOutput.get(0) <= 0) {
                log.error("Could not find number of physical devices");
                return;
            }
            PointerBuffer physicalDevices = PointerBuffer.allocateDirect(intOutput.get(0));
            checkError(vkEnumeratePhysicalDevices(state.instance, intOutput, physicalDevices));

            for (int i = 0; i < physicalDevices.limit(); ++i) {
                VulkanState.PhysicalDeviceInfo deviceInfo = new VulkanState.PhysicalDeviceInfo();
                deviceInfo.physicalDevice =
                        new VkPhysicalDevice(physicalDevices.get(i), state.instance);

                vkGetPhysicalDeviceFeatures(deviceInfo.physicalDevice, deviceInfo.deviceFeatures);
                vkGetPhysicalDeviceProperties(
                        deviceInfo.physicalDevice, deviceInfo.deviceProperties);

                try (MemoryStack stack = MemoryStack.stackPush()) {
                    VkPhysicalDeviceVulkan12Properties vk12Properties =
                            VkPhysicalDeviceVulkan12Properties.calloc(stack).sType$Default();

                    VkPhysicalDeviceProperties2 deviceProperties2 =
                            VkPhysicalDeviceProperties2.calloc(stack)
                                    .sType$Default()
                                    .pNext(vk12Properties);

                    vkGetPhysicalDeviceProperties2(deviceInfo.physicalDevice, deviceProperties2);

                    deviceInfo.maxBindlessImages =
                            Math.min(
                                    deviceInfo.maxBindlessImages,
                                    Math.min(
                                            vk12Properties
                                                    .maxDescriptorSetUpdateAfterBindSampledImages(),
                                            vk12Properties
                                                    .maxPerStageDescriptorUpdateAfterBindSampledImages()));
                }

                try (MemoryStack stack = MemoryStack.stackPush()) {
                    int depthFormat = VK_FORMAT_UNDEFINED;
                    final int[] depthFormatList =
                            new int[] {VK_FORMAT_D32_SFLOAT_S8_UINT, VK_FORMAT_D24_UNORM_S8_UINT};
                    for (int format : depthFormatList) {
                        VkFormatProperties2 formatProperties =
                                VkFormatProperties2.calloc(stack).sType$Default();
                        vkGetPhysicalDeviceFormatProperties2(
                                deviceInfo.physicalDevice, format, formatProperties);
                        if ((formatProperties.formatProperties().optimalTilingFeatures()
                                        & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)
                                != 0) {
                            depthFormat = format;
                            break;
                        }
                    }
                    if (depthFormat == VK_FORMAT_UNDEFINED) {
                        /*
                         * Can't happen (tm) unless the spec changes, log error and barrel forwards until something breaks
                         */
                        log.error("Couldn't find a desirable depth format");
                    }
                    deviceInfo.depthFormat = depthFormat;
                }

                vkGetPhysicalDeviceQueueFamilyProperties(
                        deviceInfo.physicalDevice, intOutput, null);
                // NOTE(ches) it's important that we use a buffer that doesn't need manual freeing
                deviceInfo.queueFamilyProperties = VkQueueFamilyProperties.create(intOutput.get(0));
                vkGetPhysicalDeviceQueueFamilyProperties(
                        deviceInfo.physicalDevice, intOutput, deviceInfo.queueFamilyProperties);

                state.physicalDevices.add(deviceInfo);
            }
        }
    }

    /**
     * Process resource deletion.
     *
     * @param entry The deletion queue entry to handle.
     */
    private void deleteResource(@NonNull DeletionQueue.Entry entry) {
        switch (entry.type()) {
            case BUFFER -> {
                var buffer = (SharedBuffer) entry.resource();
                state.deferFree(() -> SharedBuffer.free(buffer, state));
            }
            case SHADER -> {
                var shader = (ShaderVulkan) entry.resource();
                shader.free();
            }
            case TEXTURE -> textureLoader.delete((TextureInfoVulkan) entry.resource());
        }
    }

    /**
     * Fetch the current pipeline config.
     *
     * @return The current pipeline configuration.
     * @see RenderConfig
     */
    public RenderConfig getPipelineConfig() {
        return renderConfig;
    }

    /**
     * Return the texture loader for this instance.
     *
     * @return The texture loader.
     */
    public TextureLoaderVulkan getTextureLoader() {
        return textureLoader;
    }

    /**
     * Initialize the instance, device and everything that doesn't depend on a window. GLFW must be
     * initialized first. After this, give windows somewhere to present with {@link
     * #createPresentation(Window)}, then call {@link #initializePipelines(int, int)} once the IkGui
     * context exists.
     *
     * @param applicationName The name of the application, which tools like RenderDoc show.
     * @return Whether we were successful. False if there were (unrecoverable) errors.
     */
    public boolean initialize(@NonNull String applicationName) {
        log.trace("Initializing Vulkan");
        createVulkanInstance(applicationName);
        log.trace("Created Vulkan instance");
        createDevice();
        log.trace("Created device");

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VmaVulkanFunctions vkFunctions =
                    VmaVulkanFunctions.calloc(stack).set(state.instance, state.device.logical);

            VmaAllocatorCreateInfo vmaAllocatorCreateInfo =
                    VmaAllocatorCreateInfo.calloc(stack)
                            .flags(VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT)
                            .physicalDevice(state.device.physical.physicalDevice)
                            .device(state.device.logical)
                            .pVulkanFunctions(vkFunctions)
                            .instance(state.instance);
            checkError(vmaCreateAllocator(vmaAllocatorCreateInfo, pointerOutput));
            state.vmaAllocator = pointerOutput.get(0);
        }
        log.trace("Created VMA allocator");

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandPoolCreateInfo commandPoolCreateInfo =
                    VkCommandPoolCreateInfo.calloc(stack)
                            .sType$Default()
                            .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                            .queueFamilyIndex(state.device.physical.queueFamilyIndices.graphics());
            checkError(
                    vkCreateCommandPool(
                            state.device.logical, commandPoolCreateInfo, null, longOutput));
            state.commandPoolGraphics = longOutput.get(0);

            log.trace("Created graphics command pool");

            VkCommandBufferAllocateInfo commandBufferAllocateInfo =
                    VkCommandBufferAllocateInfo.calloc(stack)
                            .sType$Default()
                            .commandPool(state.commandPoolGraphics)
                            .commandBufferCount(GraphicsManager.MAX_FRAMES_IN_FLIGHT);

            PointerBuffer commandBuffers =
                    stack.callocPointer(GraphicsManager.MAX_FRAMES_IN_FLIGHT);
            checkError(
                    vkAllocateCommandBuffers(
                            state.device.logical, commandBufferAllocateInfo, commandBuffers));
            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                state.commandBuffersGraphics[i] =
                        new VkCommandBuffer(commandBuffers.get(i), state.device.logical);
            }
        }
        log.trace("Created graphics command buffers");

        if (state.hasSeparateTransferQueue) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkCommandPoolCreateInfo commandPoolCreateInfo =
                        VkCommandPoolCreateInfo.calloc(stack)
                                .sType$Default()
                                .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                                .queueFamilyIndex(
                                        state.device.physical.queueFamilyIndices.transfer());
                checkError(
                        vkCreateCommandPool(
                                state.device.logical, commandPoolCreateInfo, null, longOutput));
                state.commandPoolTransfer = longOutput.get(0);

                log.trace("Created transfer command pool");

                VkCommandBufferAllocateInfo commandBufferAllocateInfo =
                        VkCommandBufferAllocateInfo.calloc(stack)
                                .sType$Default()
                                .commandPool(state.commandPoolTransfer)
                                .commandBufferCount(1);

                PointerBuffer commandBuffers = stack.callocPointer(1);
                checkError(
                        vkAllocateCommandBuffers(
                                state.device.logical, commandBufferAllocateInfo, commandBuffers));
                state.commandBufferTransfer =
                        new VkCommandBuffer(commandBuffers.get(0), state.device.logical);
            }
        }
        log.trace("Created transfer command buffers");

        state.immediateCommands = new ImmediateCommands(state);
        state.bindlessTextures = new BindlessTextures(state);
        state.textureRegistry = new TextureRegistry(state.bindlessTextures.getCapacity());
        state.stagingRing = new StagingRing(state);
        state.textureUploads = new TextureUploads();
        state.geometry = new GeometryArena(state, MeshData.VERTEX_SIZE_IN_BYTES);
        state.bakedGeometry = new GeometryArena(state, BakedVertex.SIZE, true);
        state.shadowInvalidation = new ShadowInvalidation();
        state.sunShadows = new SunShadowCache();
        state.skyOcclusion = new SkyOcclusion();
        state.pointShadows = new PointShadows();
        state.lodBakes = new LodBakes();
        state.lods = new LodRenderer(state);
        state.skins = new SkinnedRenderer(state);
        state.bakeSources = new BakeSources();
        state.sections = new SectionManager(state.shadowInvalidation);
        state.instances = new InstanceTable(state);
        state.frameTimings = new FrameTimings(state);
        textureLoader = new TextureLoaderVulkan(state);
        shaderMap = new ShaderMap();
        log.trace("Created state storage");

        initializeShaders();
        log.trace("Initialized shaders");

        createSynchronizationInfo();
        log.trace("Created synchronization info");

        return true;
    }

    /**
     * Create the render targets and pipelines, sized for the window the scene is drawn in. Call
     * once, after {@link #initialize(String)} and after the IkGui context is created, since the GUI
     * stage uploads its font atlas.
     *
     * @param width The width of the scene window in pixels.
     * @param height The height of the scene window in pixels.
     */
    public void initializePipelines(int width, int height) {
        pipelineManager = new PipelineManagerVulkan(width, height, shaderMap, state);
        log.trace("Created pipeline manager");
        if (GraphicsManager.getSettings().quality == GraphicsSettings.Quality.ULTRA) {
            // Asked for before graphics started
            if (supportsRayTracing()) {
                state.ultra = new UltraRenderer(state, pipelineManager.getLightSetLayout());
            } else {
                log.info("Ultra quality needs hardware ray tracing, which this device lacks");
                GraphicsManager.getSettings().quality = GraphicsSettings.Quality.HIGH;
            }
        }
        renderConfig = RenderConfig.GUI;
        pipeline = pipelineManager.getPipeline(renderConfig);
        log.trace("Built initial pipeline");
    }

    /**
     * Give a window a surface and swapchain to present to. The surface must support the swapchain
     * format, which every desktop driver does.
     *
     * @param window The window.
     * @throws RenderException If the device can't present to the window.
     */
    public void createPresentation(@NonNull Window window) {
        if (state.presentations.containsKey(window)) {
            log.error("Trying to create a presentation for a window twice");
            return;
        }
        state.presentations.put(window, new Presentation(state, window));
        presentationsChanged();
        log.trace("Created presentation for {}", window.getTitle());
    }

    /**
     * Destroy a window's surface and swapchain, which must happen before the window itself is
     * destroyed. Waits for the device to be idle, so call it between frames.
     *
     * @param window The window.
     */
    public void destroyPresentation(@NonNull Window window) {
        Presentation presentation = state.presentations.remove(window);
        if (presentation == null) {
            return;
        }
        presentationsChanged();
        checkError(vkDeviceWaitIdle(state.device.logical));
        presentation.destroy(state);
        log.trace("Destroyed presentation for {}", window.getTitle());
    }

    /** Set up the instance transform, culling and depth pyramid shaders. */
    private void initializeInstanceShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/instance_transform.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.INSTANCES, new ShaderVulkan(shaderModuleDataList, state));

        List<ShaderVulkan.ShaderModuleData> cullModules = new ArrayList<>();
        cullModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/cull.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.CULL, new ShaderVulkan(cullModules, state));

        List<ShaderVulkan.ShaderModuleData> lodCullModules = new ArrayList<>();
        lodCullModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/lod_cull.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.LOD_CULL, new ShaderVulkan(lodCullModules, state));

        List<ShaderVulkan.ShaderModuleData> pyramidModules = new ArrayList<>();
        pyramidModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/depth_pyramid.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.DEPTH_PYRAMID, new ShaderVulkan(pyramidModules, state));

        List<ShaderVulkan.ShaderModuleData> environmentModules = new ArrayList<>();
        environmentModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/environment.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.ENVIRONMENT, new ShaderVulkan(environmentModules, state));

        List<ShaderVulkan.ShaderModuleData> atmosphereModules = new ArrayList<>();
        atmosphereModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/atmosphere.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.ATMOSPHERE, new ShaderVulkan(atmosphereModules, state));
        shaderMap.addShader(
                RenderStage.Type.CLOUD_NOISE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/cloud_noise.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));

        List<ShaderVulkan.ShaderModuleData> lightCullModules = new ArrayList<>();
        lightCullModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/light_cull.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.LIGHT_CULL, new ShaderVulkan(lightCullModules, state));
    }

    /** Set up the animation shader and uniforms. */
    private void initializeAnimationShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/anim.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.ANIMATION, shaderProgram);
    }

    /**
     * Set up the default filter shader, and the debug views that show the g-buffer instead.
     *
     * @throws ShaderException If a filter could not be found or loaded properly.
     */
    private void initializeFilterShader() {
        for (FilterView view : FilterView.values()) {
            List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
            shaderModuleDataList.add(
                    new ShaderVulkan.ShaderModuleData(
                            "shaders/filters/default.vert",
                            ShaderVulkan.Type.VERTEX,
                            ShaderVulkan.Location.BUNDLED));
            shaderModuleDataList.add(
                    new ShaderVulkan.ShaderModuleData(
                            view.getFragmentShader(),
                            ShaderVulkan.Type.FRAGMENT,
                            ShaderVulkan.Location.BUNDLED));
            var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

            shaderMap.addShader(view.getShaderType(), shaderProgram);
        }
    }

    /** Set up the GUI shader and uniforms. */
    private void initializeGuiShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/ikgui.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/ikgui.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.GUI, shaderProgram);
    }

    /** Set up the light shader and uniforms. */
    private void initializeLightShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        LIGHTS_VERTEX, ShaderVulkan.Type.VERTEX, ShaderVulkan.Location.BUNDLED));
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/lights.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.LIGHT, shaderProgram);

        // The same full screen quad as the light stage
        List<ShaderVulkan.ShaderModuleData> toneMapModules = new ArrayList<>();
        toneMapModules.add(
                new ShaderVulkan.ShaderModuleData(
                        LIGHTS_VERTEX, ShaderVulkan.Type.VERTEX, ShaderVulkan.Location.BUNDLED));
        toneMapModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/tonemap.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.TONEMAP, new ShaderVulkan(toneMapModules, state));

        List<ShaderVulkan.ShaderModuleData> exposureModules = new ArrayList<>();
        exposureModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/auto_exposure.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.AUTO_EXPOSURE, new ShaderVulkan(exposureModules, state));

        List<ShaderVulkan.ShaderModuleData> bloomModules = new ArrayList<>();
        bloomModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/bloom.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.BLOOM, new ShaderVulkan(bloomModules, state));

        List<ShaderVulkan.ShaderModuleData> scatterModules = new ArrayList<>();
        scatterModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/table_scatter.comp",
                        ShaderVulkan.Type.COMPUTE,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.TABLE_SCATTER, new ShaderVulkan(scatterModules, state));

        // The same full screen quad again
        List<ShaderVulkan.ShaderModuleData> taaModules = new ArrayList<>();
        taaModules.add(
                new ShaderVulkan.ShaderModuleData(
                        LIGHTS_VERTEX, ShaderVulkan.Type.VERTEX, ShaderVulkan.Location.BUNDLED));
        taaModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/taa.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.TAA, new ShaderVulkan(taaModules, state));

        shaderMap.addShader(
                RenderStage.Type.TRANSLUCENT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_FRAGMENT,
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.TRANSLUCENT_BAKED,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_BAKED_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_FRAGMENT,
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VISIBILITY_TEMPORAL,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/visibility_temporal.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VISIBILITY_ATROUS,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/visibility_atrous.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.CONTACT_AO,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/contact_ao.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.CLOUDS,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/clouds.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.CLOUD_SHADOW,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/cloud_shadow.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OIT_RESOLVE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/oit_resolve.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OIT_SPLAT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        OIT_SPLAT_FRAGMENT,
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OIT_SPLAT_BAKED,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        TRANSLUCENT_BAKED_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        OIT_SPLAT_FRAGMENT,
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.DEFORM,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/deform.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OCCUPANCY_CLEAR,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/occupancy_clear.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OCCUPANCY_VOXELIZE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/occupancy_voxelize.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OCCUPANCY_BRICKS,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/occupancy_bricks.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.LOD_BAKE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/lod_bake.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VOLUME_UPLOAD,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/volume_upload.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.FOG_INJECT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/fog_inject.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.FOG_INTEGRATE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/fog_integrate.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_CONTROL,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_control.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_SIMULATE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_simulate.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.WATER_WAVELETS,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/water_wavelets.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.WATER_WAVES,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/water_waves.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.WATER,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/water.vert",
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/water.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_SPLASH,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_splash.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_EMIT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_emit.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_FROXEL,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_froxel.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_LIGHT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_light.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        PARTICLE_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.PARTICLE_SPLAT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        PARTICLE_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/particle_splat.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OIT_CULL_DEPTH,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        LIGHTS_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/oit_cull_depth.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.OIT_INTEGRATE,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/oit_integrate.comp",
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VOLUME_SPLAT,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        VOLUME_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/volume_splat.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VOLUME_DEPTH,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        VOLUME_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/volume_depth.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
        shaderMap.addShader(
                RenderStage.Type.VOLUME_COLOR,
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        VOLUME_VERTEX,
                                        ShaderVulkan.Type.VERTEX,
                                        ShaderVulkan.Location.BUNDLED),
                                new ShaderVulkan.ShaderModuleData(
                                        "shaders/volume_color.frag",
                                        ShaderVulkan.Type.FRAGMENT,
                                        ShaderVulkan.Location.BUNDLED)),
                        state));
    }

    /**
     * Set up a model's animation data before rendering it for the first time. Does nothing for
     * models that aren't animated. Called once per model, after it is fully loaded, when its meshes
     * are registered through {@link com.ikalagaming.graphics.Meshes#register(Model)}.
     *
     * @param model The model to set up.
     */
    public void initializeAnimation(@NonNull Model model) {
        if (!model.isAnimated()) {
            return;
        }
        // Filled out later
        model.setEntityAnimationOffsetsBuffer(
                SharedBuffer.allocate(0, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT));

        int totalSize = 0;
        for (Model.Animation animation : model.getAnimationList()) {
            totalSize += animation.frameData().length;
        }
        SharedBuffer animationBuffer =
                SharedBuffer.allocate(totalSize, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        model.setAnimationBuffer(animationBuffer);

        // NOTE(ches) memByteBuffer rejects the null mapping of an empty buffer
        if (totalSize > 0) {
            ByteBuffer animations = animationBuffer.mapped(totalSize);
            for (Model.Animation animation : model.getAnimationList()) {
                animations.put(animation.frameData());
            }
        }

        for (MeshData meshData : model.getMeshDataList()) {
            // Filled out later. Written by the animation compute shader, read as vertices.
            meshData.setAnimationTargetBuffer(
                    SharedBuffer.allocate(
                            0,
                            state,
                            VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                                    | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT));

            final byte[] boneWeights = meshData.getBoneWeightData();
            SharedBuffer boneWeightBuffer =
                    SharedBuffer.allocate(
                            boneWeights.length, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            meshData.setBoneWeightBuffer(boneWeightBuffer);
            if (boneWeights.length > 0) {
                boneWeightBuffer.mapped(boneWeights.length).put(boneWeights);
            }
        }
    }

    /** Set up the scene shader and uniforms. */
    private void initializeSceneShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        SCENE_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.SCENE, shaderProgram);

        // Baked sections share the fragment shader, with their own vertex format
        List<ShaderVulkan.ShaderModuleData> bakedModules = new ArrayList<>();
        bakedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene_baked.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        bakedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SCENE_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SCENE_BAKED, new ShaderVulkan(bakedModules, state));

        // Level of detail clusters too, textured by projection through TRIPLANAR
        List<ShaderVulkan.ShaderModuleData> lodModules = new ArrayList<>();
        lodModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene_lod.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        lodModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SCENE_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SCENE_LOD, new ShaderVulkan(lodModules, state));

        // Coverage volumes, walked from their bricks' boxes
        List<ShaderVulkan.ShaderModuleData> volumeModules = new ArrayList<>();
        volumeModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene_volume.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        volumeModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene_volume.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SCENE_VOLUME, new ShaderVulkan(volumeModules, state));

        // Skinned meshes, moved by their bones, then shaded as meshes are
        List<ShaderVulkan.ShaderModuleData> skinnedModules = new ArrayList<>();
        skinnedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/scene_skinned.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        skinnedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SCENE_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SCENE_SKINNED, new ShaderVulkan(skinnedModules, state));

        // Displaced surface patches, made from the deformation field, with normals from it
        List<ShaderVulkan.ShaderModuleData> patchModules = new ArrayList<>();
        patchModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/surface_patch.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        patchModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/surface_patch.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SCENE_SURFACE_PATCH, new ShaderVulkan(patchModules, state));
    }

    /**
     * Set up the shaders for each stage.
     *
     * @throws ShaderException If there was a problem finding or loading shaders.
     */
    private void initializeShaders() {
        initializeAnimationShader();
        initializeInstanceShader();
        initializeShadowShader();
        initializeSceneShader();
        initializeLightShader();
        initializeSkyboxShader();
        initializeDebugShader();
        initializeFilterShader();
        initializeGuiShader();
    }

    /**
     * Set up the shadow shaders. Standard meshes use the cut out shader, alpha tested as the scene
     * stage's are.
     */
    private void initializeShadowShader() {
        List<ShaderVulkan.ShaderModuleData> bakedModules = new ArrayList<>();
        bakedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_baked.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_BAKED, new ShaderVulkan(bakedModules, state));

        List<ShaderVulkan.ShaderModuleData> lodModules = new ArrayList<>();
        lodModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_lod.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_LOD, new ShaderVulkan(lodModules, state));

        List<ShaderVulkan.ShaderModuleData> skinnedModules = new ArrayList<>();
        skinnedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_skinned.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SHADOW_SKINNED, new ShaderVulkan(skinnedModules, state));

        // Level of detail clusters with cut out materials, alpha tested as cut out meshes are
        List<ShaderVulkan.ShaderModuleData> lodCutoutModules = new ArrayList<>();
        lodCutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_lod_cutout.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        lodCutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_CUTOUT_FRAGMENT,
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SHADOW_LOD_CUTOUT, new ShaderVulkan(lodCutoutModules, state));

        // Coverage volumes, walked along the map's direction from their bricks' boxes
        List<ShaderVulkan.ShaderModuleData> volumeModules = new ArrayList<>();
        volumeModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_volume.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        volumeModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_volume.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_VOLUME, new ShaderVulkan(volumeModules, state));

        // Sections' volume bricks, standing in for their meshes off the GPU, walked along the
        // map's direction from their boxes
        List<ShaderVulkan.ShaderModuleData> brickModules = new ArrayList<>();
        brickModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_BRICK_VERTEX,
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        brickModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_brick.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_BRICK, new ShaderVulkan(brickModules, state));

        // A cached sun cascade's map shifted along as it moves across the light
        List<ShaderVulkan.ShaderModuleData> scrollModules = new ArrayList<>();
        scrollModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_scroll.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        scrollModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_scroll.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_SCROLL, new ShaderVulkan(scrollModules, state));

        // Cut out meshes, whose textures cut holes in their shadows as in the surface
        List<ShaderVulkan.ShaderModuleData> cutoutModules = new ArrayList<>();
        cutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_CUTOUT_VERTEX,
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        cutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_CUTOUT_FRAGMENT,
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.SHADOW_CUTOUT, new ShaderVulkan(cutoutModules, state));

        List<ShaderVulkan.ShaderModuleData> bakedCutoutModules = new ArrayList<>();
        bakedCutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_BAKED_CUTOUT_VERTEX,
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        bakedCutoutModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_CUTOUT_FRAGMENT,
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SHADOW_BAKED_CUTOUT, new ShaderVulkan(bakedCutoutModules, state));

        // See-through meshes into the cascades' translucent maps, for shadows through glass
        for (RenderStage.Type type :
                new RenderStage.Type[] {
                    RenderStage.Type.TRANSLUCENT_SHADOW, RenderStage.Type.TRANSLUCENT_SHADOW_BAKED
                }) {
            List<ShaderVulkan.ShaderModuleData> translucentModules = new ArrayList<>();
            translucentModules.add(
                    new ShaderVulkan.ShaderModuleData(
                            type == RenderStage.Type.TRANSLUCENT_SHADOW
                                    ? SHADOW_CUTOUT_VERTEX
                                    : SHADOW_BAKED_CUTOUT_VERTEX,
                            ShaderVulkan.Type.VERTEX,
                            ShaderVulkan.Location.BUNDLED));
            translucentModules.add(
                    new ShaderVulkan.ShaderModuleData(
                            "shaders/translucent_shadow.frag",
                            ShaderVulkan.Type.FRAGMENT,
                            ShaderVulkan.Location.BUNDLED));
            shaderMap.addShader(type, new ShaderVulkan(translucentModules, state));
        }
        List<ShaderVulkan.ShaderModuleData> translucentBrickModules = new ArrayList<>();
        translucentBrickModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_BRICK_VERTEX,
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        translucentBrickModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_brick_translucent.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.TRANSLUCENT_SHADOW_BRICK,
                new ShaderVulkan(translucentBrickModules, state));
        // Volumetric particles' smoke into the same maps
        List<ShaderVulkan.ShaderModuleData> smokeShadowModules = new ArrayList<>();
        smokeShadowModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/smoke_shadow.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        smokeShadowModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/smoke_shadow.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SMOKE_SHADOW, new ShaderVulkan(smokeShadowModules, state));

        List<ShaderVulkan.ShaderModuleData> pointModules = new ArrayList<>();
        pointModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/point_shadow.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        pointModules.add(
                new ShaderVulkan.ShaderModuleData(
                        SHADOW_CUTOUT_FRAGMENT,
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(RenderStage.Type.POINT_SHADOW, new ShaderVulkan(pointModules, state));

        List<ShaderVulkan.ShaderModuleData> pointBakedModules = new ArrayList<>();
        pointBakedModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/point_shadow_baked.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.POINT_SHADOW_BAKED, new ShaderVulkan(pointBakedModules, state));

        List<ShaderVulkan.ShaderModuleData> patchModules = new ArrayList<>();
        patchModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/shadow_surface_patch.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.SHADOW_SURFACE_PATCH, new ShaderVulkan(patchModules, state));
    }

    /** Set up the skybox shader and uniforms. */
    private void initializeSkyboxShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/skybox.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/skybox.frag",
                        ShaderVulkan.Type.FRAGMENT,
                        ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.SKYBOX, shaderProgram);
    }

    /** Set up the debug shape and debug normal shaders. */
    private void initializeDebugShader() {
        List<ShaderVulkan.ShaderModuleData> shaderModuleDataList = new ArrayList<>();
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/debug.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        shaderModuleDataList.add(
                new ShaderVulkan.ShaderModuleData(
                        DEBUG_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        var shaderProgram = new ShaderVulkan(shaderModuleDataList, state);

        shaderMap.addShader(RenderStage.Type.DEBUG, shaderProgram);

        List<ShaderVulkan.ShaderModuleData> normalsModules = new ArrayList<>();
        normalsModules.add(
                new ShaderVulkan.ShaderModuleData(
                        "shaders/debug_normals.vert",
                        ShaderVulkan.Type.VERTEX,
                        ShaderVulkan.Location.BUNDLED));
        normalsModules.add(
                new ShaderVulkan.ShaderModuleData(
                        DEBUG_FRAGMENT, ShaderVulkan.Type.FRAGMENT, ShaderVulkan.Location.BUNDLED));
        shaderMap.addShader(
                RenderStage.Type.DEBUG_NORMALS, new ShaderVulkan(normalsModules, state));
    }

    /**
     * Do any periodic resource management that is required. Things like deleting resources in the
     * resource queue.
     */
    public void processResources() {
        DeletionQueue.Entry toDelete = GraphicsManager.getDeletionQueue().pop();
        while (toDelete != null) {
            deleteResource(toDelete);
            toDelete = GraphicsManager.getDeletionQueue().pop();
        }
    }

    /**
     * Fetch the Vulkan state.
     *
     * @return The state.
     */
    public VulkanState getState() {
        return state;
    }

    /**
     * The preview views, small scenes drawn into their own textures.
     *
     * @return The previews.
     */
    public PreviewRenderer getPreviews() {
        return previews;
    }

    /**
     * Recreate a window's swapchain to match it, and for the scene window grow the render targets
     * if needed.
     *
     * @param presentation The window whose swapchain is out of date.
     * @param sceneWindow Whether the scene is drawn in this window.
     * @return False if the window has no area right now, so there is nothing to render to.
     */
    private boolean regenerateSwapchain(@NonNull Presentation presentation, boolean sceneWindow) {
        checkError(vkDeviceWaitIdle(state.device.logical));

        if (!presentation.createSwapchain(state)) {
            return false;
        }

        if (sceneWindow) {
            pipelineManager.resize(
                    state, presentation.swapchainWidth, presentation.swapchainHeight);
        }
        return true;
    }

    /**
     * Render a frame to every window: the scene in the scene window, then each window's GUI over
     * it, and windows without either cleared. Windows that are minimized or resizing are skipped,
     * and the scene is only drawn when its window has an image to draw into.
     *
     * @param scene The scene to render.
     * @param sceneWindow The window the scene is drawn in.
     * @param gui The GUI draw data of each window that shows GUI this frame.
     */
    public void render(
            @NonNull Scene scene, @NonNull Window sceneWindow, @NonNull Map<Window, DrawData> gui) {
        final Presentation[] presentations = presentationArray;
        for (Presentation presentation : presentations) {
            if (presentation.shouldRegenerateSwapchain()) {
                regenerateSwapchain(presentation, presentation.getWindow() == sceneWindow);
            }
        }

        state.frameTimings.waitStarted();
        longOutput.put(0, state.fences[state.frameIndex]);
        checkError(vkWaitForFences(state.device.logical, longOutput, true, Long.MAX_VALUE));
        // The GPU is done with this frame index, so nothing can be using these anymore
        state.runDeferredFrees(state.frameIndex);
        state.frameCapture.collect(state.frameIndex);
        previews.collect(state.frameIndex);
        // What only some scenes need, once a frame needed it
        pipelineManager.createWhenNeeded(state);
        // More room for volume bricks, before this frame records anything with their set: it is
        // replaced, and frames in flight keep the old one
        if (state.volumeBricks != null) {
            state.volumeBricks.grow(state);
        }
        if (headless) {
            renderHeadless(scene, sceneWindow, gui.get(sceneWindow));
            return;
        }

        // A preview larger than the render targets asked for larger ones: grow them between frames
        if (wantedTargetWidth > state.realSize.width()
                || wantedTargetHeight > state.realSize.height()) {
            checkError(vkDeviceWaitIdle(state.device.logical));
            pipelineManager.resize(
                    state,
                    Math.max(wantedTargetWidth, state.realSize.width()),
                    Math.max(wantedTargetHeight, state.realSize.height()));
        }
        wantedTargetWidth = 0;
        wantedTargetHeight = 0;

        // Resizing or minimized windows wait until they have a swapchain that fits
        // Kept, as frames are drawn many times a second
        final List<Presentation> acquired = acquiredScratch;
        acquired.clear();
        for (Presentation presentation : presentations) {
            if (!presentation.updateSwapchain && presentation.acquire(state)) {
                acquired.add(presentation);
            }
        }
        if (acquired.isEmpty()) {
            /*
             * The fence is still signaled since we haven't reset it, and no semaphore was
             * signaled, so we can just try again with this frame index once a swapchain is
             * regenerated.
             */
            return;
        }
        final Presentation sceneTarget = state.presentations.get(sceneWindow);
        final boolean drawScene = sceneTarget != null && acquired.contains(sceneTarget);

        // Only reset once we know we are going to submit something that will signal it
        longOutput.put(0, state.fences[state.frameIndex]);
        checkError(vkResetFences(state.device.logical, longOutput));

        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        checkError(vkResetCommandBuffer(commandBuffer, 0));

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // By address, as a wrapper for the struct would be made every frame
            final long beginInfo =
                    stack.ncalloc(
                            VkCommandBufferBeginInfo.ALIGNOF, 1, VkCommandBufferBeginInfo.SIZEOF);
            VkCommandBufferBeginInfo.nsType(beginInfo, VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            VkCommandBufferBeginInfo.nflags(beginInfo, VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            checkError(nvkBeginCommandBuffer(commandBuffer, beginInfo));
        }
        // Resources freed from here until the next frame starts may be used by this frame
        state.recordingFrame = true;

        // A frame without the world draws a preview instead, if one wants a frame
        final PreviewView preview =
                drawScene && !renderConfig.world() ? previews.next(state) : null;
        if (preview != null) {
            recordPreview(preview, commandBuffer);
        } else if (drawScene) {
            final Window window = sceneTarget.getWindow();
            recordScene(
                    scene,
                    sceneTargetFor(window.getWidth(), window.getHeight(), sceneTarget),
                    commandBuffer,
                    pipeline,
                    false);
        }
        final boolean sceneCopied =
                drawScene && PipelineManagerVulkan.drawsFinalImage(renderConfig);
        final GuiRender guiRender = pipelineManager.getGuiRender();
        // Copied into a kept list through forEach, which walks the map without an iterator
        final List<DrawData> guiList = guiScratch;
        guiList.clear();
        gui.forEach(guiAdder);
        guiRender.prepare(commandBuffer, state, guiList);
        guiList.clear();
        for (int presentationIndex = 0; presentationIndex < acquired.size(); ++presentationIndex) {
            final Presentation presentation = acquired.get(presentationIndex);
            // Readies every image to present, even in windows with nothing drawn yet; the main
            // window's goes by way of a copy when a window capture waits
            final boolean capture =
                    presentation == sceneTarget
                            && presentation.canCopyFrom()
                            && state.frameCapture.wantsWindow(state);
            guiRender.recordWindow(
                    commandBuffer,
                    state,
                    presentation,
                    sceneCopied && presentation == sceneTarget,
                    gui.get(presentation.getWindow()),
                    capture);
            if (capture) {
                final long image = presentation.swapchainImages[presentation.currentSwapchainIndex];
                state.frameCapture.recordWindow(
                        commandBuffer,
                        state,
                        image,
                        presentation.swapchainWidth,
                        presentation.swapchainHeight);
                GuiRender.readyToPresent(commandBuffer, image);
            }
        }
        if (drawScene) {
            state.frameTimings.mark(commandBuffer, state.frameIndex, "GuiRender");
        }

        checkError(vkEndCommandBuffer(commandBuffer));

        submitAndPresent(commandBuffer, acquired);
        if (drawScene) {
            state.frameTimings.end(state.frameIndex);
        }

        state.frameIndex = (state.frameIndex + 1) % GraphicsManager.MAX_FRAMES_IN_FLIGHT;
        ++state.frameNumber;
        state.recordingFrame = false;
        for (int presentationIndex = 0; presentationIndex < acquired.size(); ++presentationIndex) {
            final Presentation presentation = acquired.get(presentationIndex);
            presentation.currentSwapchainIndex = Presentation.INVALID_SWAPCHAIN_INDEX;
        }
    }

    /**
     * Render a frame with no window to show it in, at the scene window's size, for frame captures:
     * the scene copied into an image standing in for the window's swapchain image, and the GUI
     * drawn over it when the pipeline draws GUI, as a window would show them. The frame's fence has
     * been waited on.
     *
     * @param scene The scene to render.
     * @param sceneWindow The hidden window whose size the scene is drawn at.
     * @param gui The scene window's GUI draw data, or null for none this frame.
     */
    private void renderHeadless(@NonNull Scene scene, @NonNull Window sceneWindow, DrawData gui) {
        longOutput.put(0, state.fences[state.frameIndex]);
        checkError(vkResetFences(state.device.logical, longOutput));
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        checkError(vkResetCommandBuffer(commandBuffer, 0));
        try (MemoryStack stack = MemoryStack.stackPush()) {
            checkError(
                    vkBeginCommandBuffer(
                            commandBuffer,
                            VkCommandBufferBeginInfo.calloc(stack)
                                    .sType$Default()
                                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)));
            state.recordingFrame = true;
            recordScene(
                    scene,
                    new SceneTarget(sceneWindow.getWidth(), sceneWindow.getHeight(), null),
                    commandBuffer,
                    pipeline,
                    false);
            final TextureInfoVulkan image = state.perFrameData[state.frameIndex].headlessImage;
            if (image != null) {
                final int width = Math.min(sceneWindow.getWidth(), state.realSize.width());
                final int height = Math.min(sceneWindow.getHeight(), state.realSize.height());
                final boolean sceneCopied = PipelineManagerVulkan.drawsFinalImage(renderConfig);
                final GuiRender guiRender = pipelineManager.getGuiRender();
                guiRender.prepare(commandBuffer, state, gui == null ? List.of() : List.of(gui));
                guiRender.recordImage(
                        commandBuffer,
                        state,
                        image.texture,
                        image.view,
                        state.realSize.width(),
                        state.realSize.height(),
                        sceneCopied,
                        gui,
                        true,
                        "the headless frame");
                state.frameCapture.record(commandBuffer, state, image.texture, width, height, true);
                // The stand-in has the GUI over it already, so window captures take it as is
                state.frameCapture.recordWindow(
                        commandBuffer,
                        state,
                        image.texture,
                        state.realSize.width(),
                        state.realSize.height());
            }
            checkError(vkEndCommandBuffer(commandBuffer));

            VkCommandBufferSubmitInfo.Buffer commands = VkCommandBufferSubmitInfo.calloc(1, stack);
            commands.get(0).sType$Default().commandBuffer(commandBuffer);
            VkSubmitInfo2.Buffer submit = VkSubmitInfo2.calloc(1, stack);
            submit.get(0).sType$Default().pCommandBufferInfos(commands);
            checkError(
                    vkQueueSubmit2(
                            state.device.graphicsQueue, submit, state.fences[state.frameIndex]));
        }
        state.frameTimings.end(state.frameIndex);

        state.frameIndex = (state.frameIndex + 1) % GraphicsManager.MAX_FRAMES_IN_FLIGHT;
        ++state.frameNumber;
        state.recordingFrame = false;
    }

    /**
     * Record the uploads and the scene pipeline, which ends by copying the scene into the scene
     * window's swapchain image, if it has one.
     *
     * @param scene The scene to render.
     * @param target Where the scene goes and how big.
     * @param commandBuffer The frame's command buffer.
     * @param toRun The pipeline to record.
     * @param preview Whether the scene is a preview, which leaves the world's streaming, level of
     *     detail and skinned instances alone.
     */
    private void recordScene(
            @NonNull Scene scene,
            @NonNull SceneTarget target,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PipelineVulkan toRun,
            boolean preview) {
        state.frameTimings.begin(commandBuffer, state.frameIndex, state);
        // Bricks copied into a grown atlas before anything this frame uses them
        if (state.volumeBricks != null) {
            state.volumeBricks.recordGrowth(state, commandBuffer);
        }

        // Before anything that could sample the textures or draw the meshes
        state.textureUploads.record(state, commandBuffer, textureLoader);
        // Level of detail batches first, so the sections see what it shows when deciding overrides
        state.lods.applyReady(state);
        // Finished bakes, and urgent ones baked now, have their uploads recorded in this frame,
        // so the sections can swap them in and place them before the instance table is recorded.
        // Only sections place baked meshes, so the baked mesh table already covers them all.
        state.sections.registerFinished(state);
        state.bakedGeometry.record(state, commandBuffer);
        // Each frame samples its pixels a little apart, which temporal anti-aliasing gathers up;
        // set before anything reads the projection
        if (GraphicsManager.getSettings().taa && scene.isTemporalAa()) {
            scene.getProjection()
                    .setJitter(
                            (float) TaaMath.jitterX(state.frameNumber),
                            (float) TaaMath.jitterY(state.frameNumber));
        } else {
            scene.getProjection().setJitter(0, 0);
        }
        if (!preview) {
            state.sections.update(state, scene.getObserver());
        }
        // Instances first, so the mesh table recorded after covers every mesh they point at
        state.instances.record(state, commandBuffer, scene.getMaterialCache());
        state.geometry.record(state, commandBuffer);
        state.lods.record(state, commandBuffer);
        state.skins.record(state, commandBuffer);
        // Before the shadows, the first to draw them; a preview draws only its own worlds
        state.lods.prepare(
                state,
                state.perFrameData[state.frameIndex],
                scene.getCamera().getPosition(),
                scene.getObserver(),
                target.height(),
                scene.getDebugVisualizers().getLodColors(),
                scene.getViewID());
        if (preview) {
            // The world's skinned instances aren't in a preview
            state.skins.skipFrame(state.frameIndex);
            state.perFrameData[state.frameIndex].waterGated = false;
        } else {
            // Before the shadows too, and cheap: skinned instances are culled on the CPU
            state.skins.prepare(
                    state,
                    scene.getCamera().getPosition(),
                    scene.getObserver(),
                    scene.getMaterialCache());
        }
        state.frameTimings.mark(commandBuffer, state.frameIndex, "Uploads");

        // This will record the command buffer
        toRun.render(scene, target, state);
    }

    /** The render targets' size a preview drawn this frame needs, 0 if none needs larger. */
    private int wantedTargetWidth;

    /** The render targets' height a preview drawn this frame needs. */
    private int wantedTargetHeight;

    /**
     * Record a preview's frame through the preview pipeline, then copy it into its texture.
     *
     * @param view The preview.
     * @param commandBuffer The frame's command buffer.
     */
    private void recordPreview(@NonNull PreviewView view, @NonNull VkCommandBuffer commandBuffer) {
        // Larger than the targets, it is drawn smaller this frame and they grow before the next
        wantedTargetWidth = Math.max(wantedTargetWidth, view.getWidth());
        wantedTargetHeight = Math.max(wantedTargetHeight, view.getHeight());
        // A supersampled preview is drawn larger, as far as the render targets allow, and the
        // copy into its texture filters it down
        final double scale =
                view.isSupersampled()
                        ? Math.clamp(
                                Math.min(
                                        (double) state.realSize.width() / view.getWidth(),
                                        (double) state.realSize.height() / view.getHeight()),
                                1,
                                PreviewView.SUPERSAMPLE)
                        : 1;
        final int width =
                Math.min((int) Math.round(view.getWidth() * scale), state.realSize.width());
        final int height =
                Math.min((int) Math.round(view.getHeight() * scale), state.realSize.height());
        recordScene(
                view.getScene(),
                new SceneTarget(width, height, null),
                commandBuffer,
                pipelineManager.getPipeline(view.getRenderConfig()),
                true);
        previews.copy(commandBuffer, state, pipelineManager, view, width, height);
    }

    /**
     * The scene target for a window, the last one again while it is the same.
     *
     * @param width The width.
     * @param height The height.
     * @param presentation The window's presentation.
     * @return The target.
     */
    private SceneTarget sceneTargetFor(int width, int height, Presentation presentation) {
        final SceneTarget last = lastSceneTarget;
        if (last != null
                && last.width() == width
                && last.height() == height
                && last.presentation() == presentation) {
            return last;
        }
        final SceneTarget made = new SceneTarget(width, height, presentation);
        lastSceneTarget = made;
        return made;
    }

    /** The frame's GUI draw data, as a list. Render thread. */
    private final List<DrawData> guiScratch = new ArrayList<>();

    /** Adds a window's draw data to {@link #guiScratch}. */
    private final java.util.function.BiConsumer<Window, DrawData> guiAdder =
            (window, data) -> guiScratch.add(data);

    /** The last scene target drawn to, reused while it is the same. Render thread. */
    private SceneTarget lastSceneTarget;

    /** The presentations as an array, copied after they change. Render thread. */
    private Presentation[] presentationArray = new Presentation[0];

    /** Copy the presentations again, after one was added or removed. */
    private void presentationsChanged() {
        presentationArray = state.presentations.values().toArray(new Presentation[0]);
        lastSceneTarget = null;
    }

    /**
     * Submit the frame, waiting for every acquired image and signaling each one's render complete
     * semaphore, then present them all at once.
     *
     * @param commandBuffer The recorded command buffer.
     * @param acquired The windows that acquired an image this frame.
     */
    private void submitAndPresent(
            @NonNull VkCommandBuffer commandBuffer, @NonNull List<Presentation> acquired) {
        final int count = acquired.size();
        // Kept between frames, so presenting makes no structs or buffers
        final PresentStructs structs = presentStructs.fit(count);
        final VkSemaphoreSubmitInfo.Buffer waitSemaphoreInfos = structs.wait;
        final VkSemaphoreSubmitInfo.Buffer signalSemaphoreInfos = structs.signal;
        for (int i = 0; i < count; ++i) {
            final Presentation presentation = acquired.get(i);
            final long rendered =
                    presentation.renderCompleteSemaphores[presentation.currentSwapchainIndex];
            // The first write to every swapchain image waits at this stage
            waitSemaphoreInfos
                    .position(i)
                    .sType$Default()
                    .semaphore(presentation.imageAcquiredSemaphores[state.frameIndex])
                    .stageMask(VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT);
            signalSemaphoreInfos
                    .position(i)
                    .sType$Default()
                    .semaphore(rendered)
                    .stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
            structs.renderComplete.put(i, rendered);
            structs.swapchains.put(i, presentation.swapchainHandle);
            structs.imageIndices.put(i, presentation.currentSwapchainIndex);
        }
        waitSemaphoreInfos.position(0);
        signalSemaphoreInfos.position(0);

        structs.commandBufferInfo.sType$Default().commandBuffer(commandBuffer);
        structs.submitInfo
                .sType$Default()
                .pWaitSemaphoreInfos(waitSemaphoreInfos)
                .pCommandBufferInfos(structs.commandBufferInfo)
                .pSignalSemaphoreInfos(signalSemaphoreInfos);
        checkError(
                vkQueueSubmit2(
                        state.device.graphicsQueue,
                        structs.submitInfo,
                        state.fences[state.frameIndex]));

        structs.presentInfo
                .sType$Default()
                .pWaitSemaphores(structs.renderComplete)
                .swapchainCount(count)
                .pSwapchains(structs.swapchains)
                .pImageIndices(structs.imageIndices)
                .pResults(structs.results);
        // The graphics queue family is required to support presenting during device selection
        final int result = vkQueuePresentKHR(state.device.graphicsQueue, structs.presentInfo);
        if (result != VK_SUCCESS
                && result != VK_SUBOPTIMAL_KHR
                && result != VK_ERROR_OUT_OF_DATE_KHR) {
            checkError(result);
        }
        // Each window finds out whether its own swapchain went out of date
        for (int i = 0; i < count; ++i) {
            acquired.get(i).checkResult(structs.results.get(i));
        }
    }

    /**
     * The structs and buffers presenting fills each frame, kept rather than made every frame: room
     * for some windows, grown when more present at once. Render thread.
     */
    private static final class PresentStructs {
        /** How many windows there is room for. */
        private int capacity;

        /** Each window's acquired image semaphore, to wait on. */
        private VkSemaphoreSubmitInfo.Buffer wait;

        /** Each window's render complete semaphore, to signal. */
        private VkSemaphoreSubmitInfo.Buffer signal;

        /** Each window's render complete semaphore, for presenting. */
        private LongBuffer renderComplete;

        /** Each window's swapchain. */
        private LongBuffer swapchains;

        /** Each window's swapchain image. */
        private IntBuffer imageIndices;

        /** Each window's present result. */
        private IntBuffer results;

        /** The command buffer submitted. */
        private VkCommandBufferSubmitInfo.Buffer commandBufferInfo;

        /** The submit. */
        private VkSubmitInfo2.Buffer submitInfo;

        /** The present. */
        private VkPresentInfoKHR presentInfo;

        /**
         * Make sure there is room for some windows, and limit the buffers to them.
         *
         * @param count How many windows present.
         * @return This.
         */
        PresentStructs fit(int count) {
            if (count > capacity) {
                free();
                capacity = Math.max(count, 2);
                wait = VkSemaphoreSubmitInfo.calloc(capacity);
                signal = VkSemaphoreSubmitInfo.calloc(capacity);
                renderComplete = MemoryUtil.memAllocLong(capacity);
                swapchains = MemoryUtil.memAllocLong(capacity);
                imageIndices = MemoryUtil.memAllocInt(capacity);
                results = MemoryUtil.memAllocInt(capacity);
                commandBufferInfo = VkCommandBufferSubmitInfo.calloc(1);
                submitInfo = VkSubmitInfo2.calloc(1);
                presentInfo = VkPresentInfoKHR.calloc();
            }
            wait.clear().limit(count);
            signal.clear().limit(count);
            renderComplete.clear().limit(count);
            swapchains.clear().limit(count);
            imageIndices.clear().limit(count);
            results.clear().limit(count);
            return this;
        }

        /** Free the structs and buffers. */
        void free() {
            if (capacity == 0) {
                return;
            }
            wait.free();
            signal.free();
            MemoryUtil.memFree(renderComplete);
            MemoryUtil.memFree(swapchains);
            MemoryUtil.memFree(imageIndices);
            MemoryUtil.memFree(results);
            commandBufferInfo.free();
            submitInfo.free();
            presentInfo.free();
            capacity = 0;
        }
    }

    /** What presenting fills each frame. */
    private final PresentStructs presentStructs = new PresentStructs();

    /**
     * Note that a window was resized, so its swapchain is regenerated once resizing settles.
     *
     * @param window The window that was resized.
     */
    public void resize(@NonNull Window window) {
        Presentation presentation = state.presentations.get(window);
        if (presentation != null) {
            presentation.markResized();
        }
    }

    /**
     * The scene is drawn in another window from now on, so grow the render targets to fit it if
     * needed. If the window has no swapchain yet, that happens once it gets one. Call between
     * frames.
     *
     * @param window The new scene window.
     */
    public void sceneWindowChanged(@NonNull Window window) {
        Presentation presentation = state.presentations.get(window);
        if (presentation == null || presentation.swapchainHandle == VK_NULL_HANDLE) {
            return;
        }
        checkError(vkDeviceWaitIdle(state.device.logical));
        pipelineManager.resize(state, presentation.swapchainWidth, presentation.swapchainHeight);
    }

    /**
     * Give a device a score based on how suitable it is, for use in device selection.
     *
     * @param deviceInfo The device we want to score.
     */
    private int scoreDevice(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        updateQueueFamilies(deviceInfo);

        /* Quick checks to rule out the device entirely. */

        if (deviceInfo.queueFamilyIndices.graphics() == QueueFamilyIndices.MISSING
                || deviceInfo.queueFamilyIndices.present() == QueueFamilyIndices.MISSING) {
            /*
             * We either can't deal with graphics at all, or can't present them with this device. We don't really
             * need to check transfer support, because it can always use the transfer queue as a backup. Though,
             * we'll reward having a separate queue lower down.
             */
            return 0;
        }

        if (deviceInfo.queueFamilyIndices.graphics() != deviceInfo.queueFamilyIndices.present()) {
            /*
             * We present on the graphics queue. Every desktop GPU has a family that does both, so it's not worth
             * transferring swapchain image ownership between queues for the hypothetical ones that don't.
             */
            log.debug(
                    "Skipping {}, no queue family supports both graphics and present",
                    deviceInfo.deviceProperties.deviceNameString());
            return 0;
        }

        if (VK_API_VERSION_MAJOR(deviceInfo.deviceProperties.apiVersion()) == 1
                && VK_API_VERSION_MINOR(deviceInfo.deviceProperties.apiVersion()) < 3) {
            log.debug(
                    "Skipping {}, it only supports Vulkan {}.{}",
                    deviceInfo.deviceProperties.deviceNameString(),
                    VK_API_VERSION_MAJOR(deviceInfo.deviceProperties.apiVersion()),
                    VK_API_VERSION_MINOR(deviceInfo.deviceProperties.apiVersion()));
            return 0;
        }

        if (!supportsRequiredFeatures(deviceInfo)) {
            return 0;
        }

        if (!supportsRequiredExtensions(deviceInfo)) {
            return 0;
        }
        checkRayTracing(deviceInfo);

        int score = 0;

        if (deviceInfo.queueFamilyIndices.transfer() != deviceInfo.queueFamilyIndices.graphics()) {
            score += 1_000_000;
        } else if (deviceInfo.queueFamilyIndices.roomForSeparateTransferQueue()) {
            score += 500_000;
        }

        if (deviceInfo.deviceProperties.deviceType() == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU) {
            score += 10_000_000;
        }

        /* I expect these values to be ~8-16K */
        score += deviceInfo.deviceProperties.limits().maxImageDimension2D();

        return score;
    }

    /**
     * Select a physical device to use.
     *
     * @return The selected physical device.
     * @throws RenderException If no device could possibly work.
     */
    private VulkanState.PhysicalDeviceInfo selectPhysicalDevice() {
        VulkanState.PhysicalDeviceInfo bestChoice = null;
        int highestScore = Integer.MIN_VALUE;

        for (VulkanState.PhysicalDeviceInfo device : state.physicalDevices) {
            int score = scoreDevice(device);
            // 0 means the device can't run the engine at all
            if (score > 0 && score > highestScore) {
                highestScore = score;
                bestChoice = device;
            }
        }

        if (null == bestChoice) {
            final var message = "No valid physical device found";
            log.error(message);
            throw new RenderException(message);
        }

        return bestChoice;
    }

    /**
     * Update graphics quality. This is a very heavy operation, and should only be used internally.
     *
     * @param oldQuality The new quality to use, so we know what sort of resources to clean up.
     * @param newQuality The new quality to use, so we know what to set up for.
     */
    public void setQuality(
            @NonNull GraphicsSettings.Quality oldQuality,
            @NonNull GraphicsSettings.Quality newQuality) {
        checkError(vkDeviceWaitIdle(state.device.logical));
        final boolean ultra = newQuality == GraphicsSettings.Quality.ULTRA && supportsRayTracing();
        if (ultra == (state.ultra != null)) {
            return;
        }
        if (ultra) {
            state.ultra = new UltraRenderer(state, pipelineManager.getLightSetLayout());
        } else {
            state.ultra.cleanup(state);
            state.ultra = null;
            log.info("Ultra quality off");
        }
        // The stage lists change with Ultra
        pipelineManager.invalidatePipelines();
        pipeline = pipelineManager.getPipeline(renderConfig);
    }

    /**
     * Whether the device ray traces, which Ultra quality needs.
     *
     * @return True if the ray tracing extensions and features are enabled.
     */
    public boolean supportsRayTracing() {
        return state.device.physical != null && state.device.physical.rayTracing;
    }

    /**
     * Check if the specified device supports the required device extensions, and note optional ones
     * that we have to enable if present.
     *
     * @param deviceInfo The device to check. Updated with the optional extensions it has.
     * @return Whether we found the support that we need.
     */
    private boolean supportsRequiredExtensions(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        List<String> missingExtensions = new ArrayList<>(REQUIRED_DEVICE_EXTENSION_NAMES);

        checkError(
                vkEnumerateDeviceExtensionProperties(
                        deviceInfo.physicalDevice, (String) null, intOutput, null));
        // Hundreds of these is too big for the stack, so it's garbage collected instead
        var properties = VkExtensionProperties.create(intOutput.get(0));
        checkError(
                vkEnumerateDeviceExtensionProperties(
                        deviceInfo.physicalDevice, (String) null, intOutput, properties));

        deviceInfo.portabilitySubset = false;
        for (int i = 0; i < properties.limit(); ++i) {
            var extension = properties.get(i).extensionNameString();
            missingExtensions.remove(extension);
            if (VK_KHR_PORTABILITY_SUBSET_EXTENSION_NAME.equals(extension)) {
                deviceInfo.portabilitySubset = true;
            }
        }

        if (!missingExtensions.isEmpty()) {
            log.debug(
                    "Skipping {}, missing extensions {}",
                    deviceInfo.deviceProperties.deviceNameString(),
                    String.join(", ", missingExtensions));
        }
        return missingExtensions.isEmpty();
    }

    /**
     * Check if the specified device supports every feature we enable when creating the logical
     * device. Keep this in sync with {@link #createDevice()}.
     *
     * @param deviceInfo The device to check.
     * @return Whether all the features we need are supported.
     */
    private boolean supportsRequiredFeatures(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceVulkan11Features vk11 =
                    VkPhysicalDeviceVulkan11Features.calloc(stack).sType$Default();
            VkPhysicalDeviceVulkan12Features vk12 =
                    VkPhysicalDeviceVulkan12Features.calloc(stack)
                            .sType$Default()
                            .pNext(vk11.address());
            VkPhysicalDeviceVulkan13Features vk13 =
                    VkPhysicalDeviceVulkan13Features.calloc(stack)
                            .sType$Default()
                            .pNext(vk12.address());
            VkPhysicalDeviceFeatures2 features =
                    VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(vk13.address());
            vkGetPhysicalDeviceFeatures2(deviceInfo.physicalDevice, features);
            VkPhysicalDeviceFeatures vk10 = features.features();

            Map<String, Boolean> required = new LinkedHashMap<>();
            required.put("samplerAnisotropy", vk10.samplerAnisotropy());
            required.put("fillModeNonSolid", vk10.fillModeNonSolid());
            required.put("multiDrawIndirect", vk10.multiDrawIndirect());
            required.put("drawIndirectFirstInstance", vk10.drawIndirectFirstInstance());
            required.put("fragmentStoresAndAtomics", vk10.fragmentStoresAndAtomics());
            required.put("independentBlend", vk10.independentBlend());
            required.put("shaderDrawParameters", vk11.shaderDrawParameters());
            required.put("bufferDeviceAddress", vk12.bufferDeviceAddress());
            required.put("drawIndirectCount", vk12.drawIndirectCount());
            required.put("descriptorBindingPartiallyBound", vk12.descriptorBindingPartiallyBound());
            required.put(
                    "descriptorBindingSampledImageUpdateAfterBind",
                    vk12.descriptorBindingSampledImageUpdateAfterBind());
            required.put(
                    "descriptorBindingStorageBufferUpdateAfterBind",
                    vk12.descriptorBindingStorageBufferUpdateAfterBind());
            required.put(
                    "descriptorBindingUpdateUnusedWhilePending",
                    vk12.descriptorBindingUpdateUnusedWhilePending());
            required.put(
                    "descriptorBindingVariableDescriptorCount",
                    vk12.descriptorBindingVariableDescriptorCount());
            required.put("descriptorIndexing", vk12.descriptorIndexing());
            required.put("runtimeDescriptorArray", vk12.runtimeDescriptorArray());
            required.put(
                    "shaderSampledImageArrayNonUniformIndexing",
                    vk12.shaderSampledImageArrayNonUniformIndexing());
            required.put("dynamicRendering", vk13.dynamicRendering());
            required.put("shaderDemoteToHelperInvocation", vk13.shaderDemoteToHelperInvocation());
            required.put("synchronization2", vk13.synchronization2());

            List<String> missing =
                    required.entrySet().stream()
                            .filter(entry -> !entry.getValue())
                            .map(Map.Entry::getKey)
                            .toList();
            if (!missing.isEmpty()) {
                log.debug(
                        "Skipping {}, missing features {}",
                        deviceInfo.deviceProperties.deviceNameString(),
                        String.join(", ", missing));
                return false;
            }
            return true;
        }
    }

    /**
     * Note whether the device can ray trace: the acceleration structure, ray query and deferred
     * host operation extensions, with the acceleration structure and ray query features. Optional,
     * since MoltenVK and older devices have none of it; only Ultra quality needs it. {@code
     * -Dikala.vulkan.rayTracing=false} turns it off, to run as such a device would.
     *
     * @param deviceInfo The device to check. Updated with what it found.
     */
    private void checkRayTracing(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        deviceInfo.rayTracing = false;
        if (!RAY_TRACING_ALLOWED) {
            return;
        }
        checkError(
                vkEnumerateDeviceExtensionProperties(
                        deviceInfo.physicalDevice, (String) null, intOutput, null));
        var properties = VkExtensionProperties.create(intOutput.get(0));
        checkError(
                vkEnumerateDeviceExtensionProperties(
                        deviceInfo.physicalDevice, (String) null, intOutput, properties));
        List<String> missing = new ArrayList<>(RAY_TRACING_EXTENSION_NAMES);
        for (int i = 0; i < properties.limit(); ++i) {
            missing.remove(properties.get(i).extensionNameString());
        }
        if (!missing.isEmpty()) {
            log.info(
                    "{} can't ray trace, missing extensions {}",
                    deviceInfo.deviceProperties.deviceNameString(),
                    String.join(", ", missing));
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var rayQuery = VkPhysicalDeviceRayQueryFeaturesKHR.calloc(stack).sType$Default();
            var acceleration =
                    VkPhysicalDeviceAccelerationStructureFeaturesKHR.calloc(stack)
                            .sType$Default()
                            .pNext(rayQuery.address());
            VkPhysicalDeviceFeatures2 features =
                    VkPhysicalDeviceFeatures2.calloc(stack)
                            .sType$Default()
                            .pNext(acceleration.address());
            vkGetPhysicalDeviceFeatures2(deviceInfo.physicalDevice, features);
            if (!acceleration.accelerationStructure() || !rayQuery.rayQuery()) {
                log.info(
                        "{} can't ray trace, missing acceleration structure or ray query features",
                        deviceInfo.deviceProperties.deviceNameString());
                return;
            }
            var accelerationProperties =
                    VkPhysicalDeviceAccelerationStructurePropertiesKHR.calloc(stack)
                            .sType$Default();
            VkPhysicalDeviceProperties2 properties2 =
                    VkPhysicalDeviceProperties2.calloc(stack)
                            .sType$Default()
                            .pNext(accelerationProperties.address());
            vkGetPhysicalDeviceProperties2(deviceInfo.physicalDevice, properties2);
            deviceInfo.accelerationScratchAlignment =
                    Math.max(
                            1,
                            accelerationProperties
                                    .minAccelerationStructureScratchOffsetAlignment());
        }
        deviceInfo.rayTracing = true;
    }

    /**
     * Change over to another rendering pipeline.
     *
     * @param config The configuration specifying the pipeline to switch to.
     * @see RenderConfig
     */
    public void swapPipeline(@NonNull RenderConfig config) {
        checkError(vkDeviceWaitIdle(state.device.logical));
        final boolean worldReturns = config.world() && !renderConfig.world();
        renderConfig = config;
        pipeline = pipelineManager.getPipeline(config);
        if (worldReturns) {
            // Shadows weren't drawn while the world was off, so the caches missed what changed
            state.sunShadows.invalidateAll();
            state.skyOcclusion.invalidateAll();
            state.pointShadows.invalidateAll();
        }
    }

    /**
     * Fetch what the filter stage currently shows.
     *
     * @return The current filter view.
     */
    public FilterView getFilterView() {
        return pipelineManager.getFilterView();
    }

    /**
     * Change what the filter stage shows, starting next frame. Only has an effect while the
     * pipeline has a filter stage.
     *
     * @param view The view to show.
     */
    public void setFilterView(@NonNull FilterView view) {
        pipelineManager.setFilterView(view);
    }

    /**
     * Look up the queue family indices for the specified device, update tracking info for the
     * device.
     *
     * @param deviceInfo The device we are interested in.
     */
    private void updateQueueFamilies(@NonNull VulkanState.PhysicalDeviceInfo deviceInfo) {
        int graphicsFamily = QueueFamilyIndices.MISSING;
        int graphicsQueueCount = 0;
        int presentFamily = QueueFamilyIndices.MISSING;
        int transferFamily = QueueFamilyIndices.MISSING;
        int transferFamilyIdeal = QueueFamilyIndices.MISSING;

        try {
            /* There are probably less than a dozen of these, we'll just look through all of them per device */
            for (int i = 0; i < deviceInfo.queueFamilyProperties.limit(); ++i) {
                var family = deviceInfo.queueFamilyProperties.get(i);

                if ((family.queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0
                        && (graphicsFamily == QueueFamilyIndices.MISSING
                                || graphicsQueueCount <= 1 && family.queueCount() > 1)) {
                    graphicsFamily = i;
                    graphicsQueueCount = family.queueCount();
                }
                if (transferFamilyIdeal == QueueFamilyIndices.MISSING
                        && (family.queueFlags() & VK_QUEUE_TRANSFER_BIT) != 0) {
                    /*
                     * I don't care if we overwrite transfer family, in fact it's preferable to be a different queue
                     * from the graphics, but once we find a dedicated transfer queue we can stop looking.
                     */
                    transferFamily = i;
                    if ((family.queueFlags() & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT))
                            == 0) {
                        transferFamilyIdeal = i;
                    }
                }

                // Whether the family can present to any window on this platform, so we can pick
                // the device before there are windows
                if ((presentFamily == QueueFamilyIndices.MISSING || presentFamily != graphicsFamily)
                        && glfwGetPhysicalDevicePresentationSupport(
                                state.instance, deviceInfo.physicalDevice, i)) {
                    presentFamily = i;
                    if (graphicsFamily != i && (family.queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
                        /* We really prefer a graphics family that has both graphics and present,
                         * so if we find a present family that also supports graphics we'll use that instead.
                         */
                        graphicsFamily = i;
                        graphicsQueueCount = family.queueCount();
                    }
                }
            }
        } finally {
            if (transferFamilyIdeal != QueueFamilyIndices.MISSING
                    && transferFamilyIdeal != transferFamily) {
                /*
                 * We found a family with no graphics or compute that's different from any ole transferFamily
                 */
                transferFamily = transferFamilyIdeal;
            }
            if (transferFamily == QueueFamilyIndices.MISSING
                    && graphicsFamily != QueueFamilyIndices.MISSING) {
                /*
                 * Queue families that expose VK_QUEUE_GRAPHICS_BIT automatically support transfer commands
                 * even if the flag is listed. So if we couldn't find any with VK_QUEUE_TRANSFER_BIT, might as well
                 * just use a queue family that does support transfer commands.
                 */
                transferFamily = graphicsFamily;
            }
            boolean roomForSeparateTransferQueue =
                    transferFamily != graphicsFamily || graphicsQueueCount > 1;
            deviceInfo.queueFamilyIndices =
                    new QueueFamilyIndices(
                            graphicsFamily,
                            presentFamily,
                            transferFamily,
                            roomForSeparateTransferQueue);
            deviceInfo.graphicsTimestampValidBits =
                    graphicsFamily == QueueFamilyIndices.MISSING
                            ? 0
                            : deviceInfo
                                    .queueFamilyProperties
                                    .get(graphicsFamily)
                                    .timestampValidBits();
            // NOTE(ches) it's important that we use a buffer that doesn't need manual freeing
            deviceInfo.queueFamilyProperties = null;
        }
    }
}
