package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.junit.jupiter.api.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tests for how {@code taa.frag} reads its images, from its source, as running it takes a GPU. */
class TaaShaderTest {

    /** A filtered sample of an image. */
    private static final Pattern SAMPLE = Pattern.compile("\\btexture(Lod|Grad|Offset)?\\(");

    /**
     * The images can be larger than the area drawn, with old pixels past its edge, so every
     * filtered sample is first moved to at least half a pixel inside that area.
     */
    @Test
    void everyFilteredSampleStaysInTheDrawnArea() {
        final ShaderText shader = ShaderText.of("taa.frag");
        final String body = shader.function("sampleAt").code();

        assertEquals(1, SAMPLE.matcher(body).results().count(), body);
        assertEquals(
                1,
                SAMPLE.matcher(shader.code()).results().count(),
                "An image is sampled without going through sampleAt");
        final int clamp = body.indexOf("pixel = clamp(pixel, vec2(0.5), screenSize - 0.5);");
        final Matcher sample = SAMPLE.matcher(body);
        assertTrue(sample.find());
        assertTrue(clamp >= 0 && clamp < sample.start(), () -> "Not clamped first: " + body);
    }
}
