package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tests for how {@code taa.frag} reads its images, from its source, as running it takes a GPU. */
class TaaShaderTest {

    /** The function filtered samples go through, up to the brace that ends it. */
    private static final Pattern SAMPLE_AT =
            Pattern.compile(
                    "vec4 sampleAt\\(int index, vec2 pixel\\)\\s*\\{(.*?)\\n}", Pattern.DOTALL);

    /** A filtered sample of an image. */
    private static final Pattern SAMPLE = Pattern.compile("\\btexture(Lod|Grad|Offset)?\\(");

    /**
     * The images can be larger than the area drawn, with old pixels past its edge, so every
     * filtered sample is first moved to at least half a pixel inside that area.
     *
     * @throws IOException If the shader can't be read.
     */
    @Test
    void everyFilteredSampleStaysInTheDrawnArea() throws IOException {
        final String source;
        try (InputStream in = TaaShaderTest.class.getResourceAsStream("/shaders/taa.frag")) {
            assertNotNull(in, "No shader");
            source =
                    new String(in.readAllBytes(), StandardCharsets.UTF_8)
                            .replace("\r", "")
                            .replaceAll("//[^\\n]*", "");
        }
        final Matcher sampleAt = SAMPLE_AT.matcher(source);
        assertTrue(sampleAt.find(), "No sampleAt");
        final String body = sampleAt.group(1);

        assertEquals(1, SAMPLE.matcher(body).results().count(), body);
        assertEquals(
                1,
                SAMPLE.matcher(source).results().count(),
                "An image is sampled without going through sampleAt");
        final int clamp = body.indexOf("pixel = clamp(pixel, vec2(0.5), screenSize - 0.5);");
        final Matcher sample = SAMPLE.matcher(body);
        assertTrue(sample.find());
        assertTrue(clamp >= 0 && clamp < sample.start(), () -> "Not clamped first: " + body);
    }
}
