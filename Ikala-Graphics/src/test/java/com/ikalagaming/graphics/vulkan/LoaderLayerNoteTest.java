package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT;
import static org.lwjgl.vulkan.EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT;

import org.junit.jupiter.api.Test;

/** Tests which loader messages are logged as info rather than warnings. */
class LoaderLayerNoteTest {
    private static final String LAYER_NOTE =
            "Layer VK_LAYER_OW_OVERLAY uses API version 1.2 which is older than the application"
                    + " specified API version of 1.3. May cause issues.";

    /** The loader's notes about other programs' layers are info. */
    @Test
    void layerNoteIsInfo() {
        assertTrue(
                VulkanInstance.isLoaderLayerNote(
                        VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT,
                        VulkanInstance.LOADER_MESSAGE_ID,
                        LAYER_NOTE));
    }

    /** Other loader messages, validation messages and missing text still warn. */
    @Test
    void othersStillWarn() {
        assertFalse(
                VulkanInstance.isLoaderLayerNote(
                        VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT,
                        VulkanInstance.LOADER_MESSAGE_ID,
                        "vkCreateInstance: Found no drivers!"));
        assertFalse(
                VulkanInstance.isLoaderLayerNote(
                        VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT,
                        VulkanInstance.LOADER_MESSAGE_ID,
                        LAYER_NOTE));
        assertFalse(
                VulkanInstance.isLoaderLayerNote(
                        VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT, "VUID-something", LAYER_NOTE));
        assertFalse(
                VulkanInstance.isLoaderLayerNote(
                        VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT,
                        VulkanInstance.LOADER_MESSAGE_ID,
                        null));
    }
}
