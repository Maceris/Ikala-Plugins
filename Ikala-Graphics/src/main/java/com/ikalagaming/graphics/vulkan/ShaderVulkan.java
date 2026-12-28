package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.shaderc.Shaderc.*;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsPlugin;
import com.ikalagaming.graphics.exceptions.RenderException;
import com.ikalagaming.graphics.exceptions.ShaderException;
import com.ikalagaming.launcher.PluginFolder;
import com.ikalagaming.util.FileUtils;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.Version;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.ShadercIncludeResolve;
import org.lwjgl.util.shaderc.ShadercIncludeResult;
import org.lwjgl.util.shaderc.ShadercIncludeResultRelease;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A shader program, compiled from GLSL to SPIR-V modules. Shaders can share code with {@code
 * #include "name.glsl"} (and {@code #extension GL_GOOGLE_include_directive : require}), which reads
 * the bundled {@value #INCLUDE_FOLDER} folder. Compiled modules are kept in a {@link ShaderCache},
 * so a module whose source and includes haven't changed is read instead of compiled.
 */
@Slf4j
public class ShaderVulkan {
    /**
     * A file and what type of shader that is.
     *
     * @param shaderFile The path to the shader file including name.
     * @param shaderType The type of shader to be created.
     * @param location The general location of the shader file.
     */
    public record ShaderModuleData(
            @NonNull String shaderFile, Type shaderType, @NonNull Location location) {}

    /** The type of shader module. */
    public enum Type {
        VERTEX,
        FRAGMENT,
        COMPUTE;

        /**
         * The type of a shader file, from its extension.
         *
         * @param file The path to the shader file.
         * @return The type.
         * @throws ShaderException If the extension isn't one of a shader.
         */
        static Type of(@NonNull String file) {
            if (file.endsWith(".vert")) {
                return VERTEX;
            }
            if (file.endsWith(".frag")) {
                return FRAGMENT;
            }
            if (file.endsWith(".comp")) {
                return COMPUTE;
            }
            throw new ShaderException(
                    SafeResourceLoader.format("No shader type has the extension of '{}'", file));
        }
    }

    /** Where the shader can be found. */
    public enum Location {
        /** In the jar resources. */
        BUNDLED,
        /** In the plugin data folder. */
        DATA_FOLDER,
    }

    /** Where {@code #include} finds files, in the bundled resources. */
    public static final String INCLUDE_FOLDER = "shaders/include/";

    /** An include directive, capturing the included name. */
    private static final Pattern INCLUDE =
            Pattern.compile("^\\s*#\\s*include\\s*[\"<]([^\">]+)[\">]", Pattern.MULTILINE);

    /** It's always just main. */
    private static final String ENTRY_POINT = "main";

    private static final ByteBuffer ENTRY_POINT_AS_BUFFER = MemoryUtil.memASCII(ENTRY_POINT);

    /** The optimization level modules are compiled at. */
    private static final int OPTIMIZATION_LEVEL = shaderc_optimization_level_performance;

    /** The Vulkan version modules are compiled for. */
    static final int TARGET_VERSION = shaderc_env_version_vulkan_1_3;

    /**
     * What compiles modules and how, for {@link ShaderCache} keys. The LWJGL version stands in for
     * the shaderc version it bundles.
     */
    private static final String COMPILER_ID =
            "lwjgl "
                    + Version.getVersion()
                    + " opt "
                    + OPTIMIZATION_LEVEL
                    + " vk "
                    + TARGET_VERSION;

    /** The VkShaderModule's. */
    public final long[] shaderModules;

    /** The create info for the shader stages. */
    public VkPipelineShaderStageCreateInfo.Buffer shaderStages;

    /** A reference to the state that was used during creation of the shader. */
    @NonNull private final VulkanState state;

    /**
     * Compile a module to SPIR-V, or read it from the cache if it was compiled before, and return
     * the VkShaderModule handle.
     *
     * @param moduleData The module we want to compile.
     * @param state The Vulkan state to make the module with.
     * @param compiler The shaderc compiler handle.
     * @param options The shaderc compiler options.
     * @param cache Where compiled modules are kept, or null to always compile.
     * @return The VkShaderModule handle.
     * @throws RenderException If there were compilation errors.
     */
    private static long compileModule(
            @NonNull ShaderModuleData moduleData,
            @NonNull VulkanState state,
            long compiler,
            long options,
            ShaderCache cache) {
        String sourceCode = readModule(moduleData);

        int shaderType = mapShaderTypeToShaderc(moduleData.shaderType());
        String shaderName = Paths.get(moduleData.shaderFile()).getFileName().toString();

        String key = null;
        if (cache != null) {
            key = ShaderCache.key(withIncludes(sourceCode), shaderType, COMPILER_ID);
            byte[] cached = cache.load(key);
            if (cached != null) {
                ByteBuffer spirvBytes = MemoryUtil.memAlloc(cached.length);
                try {
                    spirvBytes.put(cached).flip();
                    return createModule(state, spirvBytes);
                } catch (RenderException e) {
                    // Whole but refused, say by a new driver: compile it once below instead
                    log.warn(
                            "The cached shader {} was refused, compiling it again: {}",
                            shaderName,
                            e.getMessage());
                    cache.drop(key);
                } finally {
                    MemoryUtil.memFree(spirvBytes);
                }
            }
        }

        long result = 0;
        try {
            result =
                    shaderc_compile_into_spv(
                            compiler, sourceCode, shaderType, shaderName, ENTRY_POINT, options);

            if (shaderc_result_get_compilation_status(result)
                    != shaderc_compilation_status_success) {
                String errorMessage = shaderc_result_get_error_message(result);
                log.error("Error compiling shader: {}", errorMessage);
                throw new RenderException(errorMessage);
            }

            ByteBuffer spirvBytes = shaderc_result_get_bytes(result);
            assert spirvBytes != null;
            log.trace("Compiled shader {}", moduleData.shaderFile());
            if (key != null) {
                cache.save(key, spirvBytes);
            }
            return createModule(state, spirvBytes);
        } finally {
            shaderc_result_release(result);
        }
    }

    /**
     * A module's source followed by every file it includes, directly or through other includes,
     * each once, for a cache key. Finding includes in Java is far faster than shaderc's
     * preprocessor, which builds glslang's built-in tables on every call. An include that is
     * commented out or in an inactive branch still counts, which only means editing it compiles the
     * module again.
     *
     * @param sourceCode The module's source.
     * @return The source and its includes, each marked with its name.
     */
    private static String withIncludes(@NonNull String sourceCode) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> pending = new ArrayList<>();
        StringBuilder text = new StringBuilder(sourceCode);
        addIncludes(sourceCode, seen, pending);
        while (!pending.isEmpty()) {
            String name = pending.removeLast();
            String content = readInclude(name);
            // So a file's name and its neighbors' text can't run into each other
            text.append('\0').append(name).append('\0');
            if (content == null) {
                text.append("missing");
                continue;
            }
            text.append(content);
            addIncludes(content, seen, pending);
        }
        return text.toString();
    }

    /**
     * Queue the includes in some source not seen before.
     *
     * @param source The source.
     * @param seen The names already queued, which this adds to.
     * @param pending The names to read, which this adds to.
     */
    private static void addIncludes(
            @NonNull String source, @NonNull Set<String> seen, @NonNull List<String> pending) {
        Matcher matcher = INCLUDE.matcher(source);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (seen.add(name)) {
                pending.add(name);
            }
        }
    }

    /**
     * Read a bundled include.
     *
     * @param name The name in the include directive.
     * @return Its text, or null if it is missing or can't be read.
     */
    private static String readInclude(@NonNull String name) {
        try (InputStream stream =
                ShaderVulkan.class.getClassLoader().getResourceAsStream(INCLUDE_FOLDER + name)) {
            return stream == null
                    ? null
                    : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Make a VkShaderModule from SPIR-V.
     *
     * @param state The Vulkan state to make it with.
     * @param spirvBytes The SPIR-V, a direct buffer.
     * @return The VkShaderModule handle.
     */
    private static long createModule(@NonNull VulkanState state, @NonNull ByteBuffer spirvBytes) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkShaderModuleCreateInfo shaderModuleCreateInfo =
                    VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spirvBytes);

            LongBuffer longOutput = stack.callocLong(1);
            checkError(
                    vkCreateShaderModule(
                            state.device.logical, shaderModuleCreateInfo, null, longOutput));
            return longOutput.get(0);
        }
    }

    /**
     * Map the shader type to a Shaderc constant version.
     *
     * @param type The type of shader.
     * @return The corresponding Shaderc type.
     */
    private static int mapShaderTypeToShaderc(@NonNull Type type) {
        return switch (type) {
            case VERTEX -> shaderc_vertex_shader;
            case FRAGMENT -> shaderc_fragment_shader;
            case COMPUTE -> shaderc_compute_shader;
        };
    }

    /**
     * Map the shader type to the Vulkan shader stage bit.
     *
     * @param type The type of shader.
     * @return The corresponding Vulkan shader stage.
     */
    private static int mapShaderTypeToVulkanStage(@NonNull Type type) {
        return switch (type) {
            case VERTEX -> VK_SHADER_STAGE_VERTEX_BIT;
            case FRAGMENT -> VK_SHADER_STAGE_FRAGMENT_BIT;
            case COMPUTE -> VK_SHADER_STAGE_COMPUTE_BIT;
        };
    }

    /**
     * Log that we were missing a module and throw an exception.
     *
     * @param module The module we were missing.
     */
    private static void reportMissingModule(@NonNull ShaderModuleData module) {
        final String error =
                SafeResourceLoader.format(
                        "Shader of type {} not found at ({}) '{}'",
                        module.shaderType().toString(),
                        module.location().toString(),
                        module.shaderFile());
        log.warn(error);
        throw new ShaderException(error);
    }

    /**
     * Look up a File, based on the location type and path provided in the module data.
     *
     * @param module The module data we want to find shader code for.
     * @return The file that the module points to.
     * @throws ShaderException If the shader can not be found.
     */
    private static String readModule(@NonNull ShaderModuleData module) {
        if (module.location() == Location.BUNDLED) {
            try (InputStream stream =
                    ShaderVulkan.class.getClassLoader().getResourceAsStream(module.shaderFile())) {
                if (stream == null) {
                    reportMissingModule(module);
                } else {
                    return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                reportMissingModule(module);
            }
        } else if (module.location() == Location.DATA_FOLDER) {
            File file =
                    PluginFolder.getResource(
                            GraphicsPlugin.PLUGIN_NAME,
                            PluginFolder.ResourceType.DATA,
                            module.shaderFile());
            return FileUtils.readAsString(file);
        }
        // Won't happen (tm)
        reportMissingModule(module);
        return "";
    }

    /**
     * Find an included file for shaderc. A missing file becomes an {@code #error}, so the compile
     * fails naming it.
     *
     * @param userData Unused.
     * @param requestedSource The name in the include directive, a C string.
     * @param type Whether it was quoted or in angle brackets, which are treated the same.
     * @param requestingSource The file doing the including, a C string.
     * @param includeDepth How deeply nested the include is.
     * @return The address of a shaderc_include_result, freed by {@link #releaseInclude(long,
     *     long)}.
     */
    static long resolveInclude(
            long userData,
            long requestedSource,
            int type,
            long requestingSource,
            long includeDepth) {
        final String name = MemoryUtil.memUTF8(requestedSource);
        String content = readInclude(name);
        if (content == null) {
            content = "#error Missing include " + name + "\n";
        }
        ShadercIncludeResult result = ShadercIncludeResult.calloc();
        result.source_name(MemoryUtil.memUTF8(name, false));
        result.content(MemoryUtil.memUTF8(content, false));
        return result.address();
    }

    /**
     * Free what {@link #resolveInclude(long, long, int, long, long)} made.
     *
     * @param userData Unused.
     * @param includeResult The address of the shaderc_include_result.
     */
    static void releaseInclude(long userData, long includeResult) {
        ShadercIncludeResult result = ShadercIncludeResult.create(includeResult);
        MemoryUtil.memFree(result.source_name());
        MemoryUtil.memFree(result.content());
        result.free();
    }

    /**
     * Compile a shader program from bundled files.
     *
     * @param state The Vulkan state to make it with.
     * @param files The resource path of each module, whose type comes from its extension.
     * @return The shader program.
     * @throws ShaderException If a file is missing or isn't a shader.
     */
    public static ShaderVulkan bundled(@NonNull VulkanState state, @NonNull String... files) {
        final List<ShaderModuleData> modules = new ArrayList<>();
        for (String file : files) {
            modules.add(new ShaderModuleData(file, Type.of(file), Location.BUNDLED));
        }
        return new ShaderVulkan(modules, state);
    }

    /**
     * Create a new shader program.
     *
     * @param shaderModuleDataList The list of shader modules for the program.
     * @throws ShaderException If a new program could not be created.
     */
    public ShaderVulkan(
            @NonNull List<ShaderModuleData> shaderModuleDataList, @NonNull VulkanState state) {
        this.state = state;

        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();

        shaderc_compile_options_set_optimization_level(options, OPTIMIZATION_LEVEL);
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, TARGET_VERSION);
        ShadercIncludeResolve resolver = ShadercIncludeResolve.create(ShaderVulkan::resolveInclude);
        ShadercIncludeResultRelease releaser =
                ShadercIncludeResultRelease.create(ShaderVulkan::releaseInclude);
        shaderc_compile_options_set_include_callbacks(options, resolver, releaser, 0);

        shaderStages = VkPipelineShaderStageCreateInfo.calloc(shaderModuleDataList.size());
        ShaderCache cache = ShaderCache.fromSettings();

        try {
            shaderModules = new long[shaderModuleDataList.size()];
            for (int i = 0; i < shaderModuleDataList.size(); i++) {
                ShaderModuleData data = shaderModuleDataList.get(i);
                shaderModules[i] = compileModule(data, state, compiler, options, cache);
                shaderStages
                        .get(i)
                        .sType$Default()
                        .stage(mapShaderTypeToVulkanStage(data.shaderType()))
                        .module(shaderModules[i])
                        .pName(ENTRY_POINT_AS_BUFFER);
            }
        } catch (RuntimeException | Error e) {
            // Nobody gets a shader to free, so let go of the modules made before the one that
            // failed, and the stages: a broken hot edit would leak them each time
            free();
            throw e;
        } finally {
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
            resolver.free();
            releaser.free();
        }
    }

    /**
     * Clean up resources for the shader once totally done with it. It is no longer valid to use the
     * shader after this is called.
     */
    public void free() {
        if (shaderStages != null) {
            shaderStages.free();
            shaderStages = null;
        }
        if (shaderModules != null) {
            for (int i = 0; i < shaderModules.length; i++) {
                vkDestroyShaderModule(state.device.logical, shaderModules[i], null);
                shaderModules[i] = VK_NULL_HANDLE;
            }
        }
    }
}
