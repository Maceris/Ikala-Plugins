package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsPlugin;
import com.ikalagaming.launcher.AppPaths;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Who made the game and what is in it, with the licenses that ask to be shown. */
@Slf4j
final class Credits {

    /** The license many of them share, which Ikala-Core brings along. */
    private static final String APACHE = "/LICENSE-gson";

    /**
     * Something in the game that others made.
     *
     * @param name What it is called.
     * @param license What its license is called.
     * @param owner A class of the plugin or program that brings the text along, or null if it is a
     *     file where the game is installed.
     * @param text Where the text is.
     */
    record Part(
            @NonNull String name, @NonNull String license, Class<?> owner, @NonNull String text) {

        /**
         * Read the license.
         *
         * @return The text, or a note that it is missing.
         */
        String read() {
            try {
                if (owner == null) {
                    return Files.readString(AppPaths.install().resolve(text));
                }
                try (InputStream in = owner.getResourceAsStream(text)) {
                    if (in != null) {
                        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            } catch (IOException e) {
                log.warn("Can't read the license of {}", name, e);
            }
            return GameStrings.format("LICENSE_MISSING");
        }
    }

    /** The game itself. */
    static final Part GAME = new Part("RPG", "All rights reserved", null, "LICENSE");

    /** All that others made, by name. */
    static final List<Part> PARTS =
            List.of(
                    core("ANTLR", "BSD", "/LICENSE-antlr"),
                    core("bnd annotations", "Apache 2.0", APACHE),
                    graphics("Dear ImGui", "MIT", "imgui"),
                    graphics("Dear ImGui Test Engine", "MIT", "imgui_test_suite"),
                    core("Error Prone annotations", "Apache 2.0", APACHE),
                    own("FreeType", "FreeType License", "freetype"),
                    graphics("GLFW", "zlib", "GLFW"),
                    core("Gson", "Apache 2.0", APACHE),
                    own("Ikala-Core", "MIT", "ikala_core"),
                    own("Ikala-Plugins", "MIT", "ikala_plugins"),
                    core("Java SemVer", "MIT", "/LICENSE-jsemver"),
                    core("JetBrains annotations", "Apache 2.0", APACHE),
                    graphics("JOML", "MIT", "joml"),
                    core("JSR 305 annotations", "Apache 2.0", APACHE),
                    core("Kotlin", "Apache 2.0", APACHE),
                    core("Log4j", "Apache 2.0", "/LICENSE-log4j2"),
                    core("Lombok", "MIT", "/LICENSE-lombok"),
                    core("LuaJ", "MIT", "/LICENSE-luaj"),
                    graphics("LWJGL", "BSD", "lwjgl"),
                    graphics("LWJGL book", "Apache 2.0", "lwjglbook"),
                    core("MoltenVK", "Apache 2.0", APACHE),
                    core("Netty", "Apache 2.0", APACHE),
                    new Part(
                            "Noto Sans",
                            "SIL Open Font License",
                            null,
                            "plugins/Ikala-Graphics/data/fonts/OFL.txt"),
                    core("OSGi annotations", "Apache 2.0", APACHE),
                    graphics("PNGDecoder", "BSD", "pngdecoder"),
                    core("shaderc", "Apache 2.0", APACHE),
                    core("SLF4J", "MIT", "/LICENSE-slf4j"),
                    core("SnakeYAML", "Apache 2.0", "/LICENSE-snakeyaml"),
                    own("SpotBugs annotations", "LGPL 2.1", "lgpl"),
                    own("stb", "MIT", "stb"),
                    own("Vulkan Memory Allocator", "MIT", "vma"));

    private static Part core(@NonNull String name, @NonNull String license, @NonNull String text) {
        return new Part(name, license, AppPaths.class, text);
    }

    private static Part graphics(
            @NonNull String name, @NonNull String license, @NonNull String text) {
        return new Part(name, license, GraphicsPlugin.class, "/licenses/LICENSE-" + text);
    }

    private static Part own(@NonNull String name, @NonNull String license, @NonNull String text) {
        return new Part(name, license, Credits.class, "/licenses/LICENSE-" + text);
    }

    private Credits() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
