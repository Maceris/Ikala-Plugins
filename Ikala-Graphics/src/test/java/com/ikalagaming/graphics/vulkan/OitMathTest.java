package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Order independent transparency's sums and resolve. */
class OitMathTest {

    private static final float EPSILON = 1e-4f;

    private static Vector3f composite(Vector3f background, OitLayer... layers) {
        // JOML starts w at 1, and the sums start at nothing
        Vector4f accum = new Vector4f(0, 0, 0, 0);
        float extinction = 0;
        for (OitLayer layer : layers) {
            extinction =
                    OitMath.add(accum, extinction, layer.color(), layer.alpha(), layer.depth());
        }
        return OitMath.resolve(accum, extinction, new Vector3f(background));
    }

    @Test
    void oneLayerIsOrdinaryAlphaBlending() {
        Vector3f background = new Vector3f(0.2f, 0.5f, 0.9f);
        OitLayer glass = new OitLayer(new Vector3f(0.8f, 0.3f, 0.1f), 0.4f, 12);
        Vector3f expected = OitLayer.sorted(background, glass);
        Vector3f actual = composite(background, glass);
        assertTrue(expected.equals(actual, EPSILON), expected + " vs " + actual);
    }

    @Test
    void theOrderDrawnDoesNotMatter() {
        Vector3f background = new Vector3f(0.1f, 0.1f, 0.1f);
        OitLayer a = new OitLayer(new Vector3f(1, 0, 0), 0.3f, 4);
        OitLayer b = new OitLayer(new Vector3f(0, 1, 0), 0.6f, 9);
        OitLayer c = new OitLayer(new Vector3f(0, 0, 1), 0.2f, 30);
        Vector3f abc = composite(background, a, b, c);
        Vector3f cab = composite(background, c, a, b);
        Vector3f bca = composite(background, b, c, a);
        assertTrue(abc.equals(cab, EPSILON) && abc.equals(bca, EPSILON));
    }

    @Test
    void theBackgroundShowsThroughExactly() {
        // Black layers, so the result is only how much background gets through
        Vector3f white = new Vector3f(1, 1, 1);
        float[] alphas = {0.1f, 0.5f, 0.25f, 0.7f, 0.05f};
        OitLayer[] layers = new OitLayer[alphas.length];
        float through = 1;
        for (int i = 0; i < alphas.length; ++i) {
            layers[i] = new OitLayer(new Vector3f(), alphas[i], 3 + 7 * i);
            through *= 1 - alphas[i];
        }
        assertEquals(through, composite(white, layers).x, EPSILON);
    }

    @Test
    void nothingDrawnLeavesTheBackground() {
        Vector3f background = new Vector3f(0.3f, 0.6f, 0.9f);
        assertEquals(background, composite(background));
    }

    @Test
    void nearerLayersWeighMore() {
        assertTrue(OitMath.weight(0.5f, 1) > OitMath.weight(0.5f, 50));
        assertTrue(OitMath.weight(0.5f, 50) > OitMath.weight(0.5f, 500));
        assertTrue(OitMath.weight(0.5f, 10_000) > 0, "Clamped, never zero");
    }

    @ParameterizedTest
    @CsvSource({
        "include/translucent_main.glsl, MAX_OPACITY",
        "include/particle_fragment.glsl, PARTICLE_MAX_OPACITY",
        "include/particle_light_main.glsl, MAX_OPACITY",
        "oit_splat.frag, MAX_OPACITY",
        "smoke_shadow.vert, MAX_OPACITY",
        "translucent_shadow.frag, MAX_OPACITY"
    })
    void everyShaderCapsOpacityAlike(String shader, String constant) {
        assertEquals(OitMath.MAX_OPACITY, ShaderText.of(shader).constant(constant));
    }

    @Test
    void theShadersHaveTheSameMath() {
        ShaderText.of("include/translucent_main.glsl")
                .function("depthWeight")
                .assertHas(
                        "alpha * clamp(10 / (1e-5 + pow(depth / 5, 2) + pow(depth / 200, 6)),"
                                + " 1e-2, 3e3)");
        ShaderText.of("oit_resolve.frag")
                .function("main")
                .assertHas(
                        "transmittance = exp(-extinction)",
                        "average = accum.rgb / max(accum.a, 1e-5)",
                        "vec4(average * (1 - transmittance), transmittance)");
    }
}
