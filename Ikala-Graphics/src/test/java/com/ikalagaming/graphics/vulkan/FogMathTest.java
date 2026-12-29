package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ShaderText;

import org.junit.jupiter.api.Test;

/** The math of volumetric fog, against cases with known answers. */
class FogMathTest {

    /** Slices of a view distance, as the froxel volume has them. */
    private static double[] sliceLengths(double viewDistance) {
        final float logScale = VoxelOitMath.logScale(viewDistance);
        final double[] lengths = new double[VoxelOitMath.SLICES];
        for (int slice = 0; slice < lengths.length; ++slice) {
            lengths[slice] =
                    FogMath.sliceDepth(slice + 1, logScale) - FogMath.sliceDepth(slice, logScale);
        }
        return lengths;
    }

    /** Slice depths undo the slice coordinate, from the first depth to the view distance. */
    @Test
    void testSliceDepthUndoesSliceCoordinate() {
        final float logScale = VoxelOitMath.logScale(500);
        assertEquals(VoxelOitMath.FIRST_DEPTH, FogMath.sliceDepth(0, logScale), 1e-9);
        assertEquals(500, FogMath.sliceDepth(VoxelOitMath.SLICES, logScale), 0.01);
        for (double depth : new double[] {1, 7.5, 42, 300}) {
            final double slice = VoxelOitMath.sliceCoordinate((float) depth, logScale);
            assertEquals(depth, FogMath.sliceDepth(slice, logScale), depth * 1e-5);
        }
    }

    /**
     * Even fog with no light lets e^(-sigma d) through to each depth, and with light s per meter
     * gathers s / sigma (1 - e^(-sigma d)), however long the slices are.
     */
    @Test
    void testEvenFogMatchesTheClosedForm() {
        final double sigma = 0.02;
        final double light = 3;
        final double[] lengths = sliceLengths(1000);
        final int n = lengths.length;
        final double[] extinction = new double[n];
        final double[] scattered = new double[n * FogMath.CHANNELS];
        java.util.Arrays.fill(extinction, sigma);
        java.util.Arrays.fill(scattered, light);
        final double[] gathered = new double[n * FogMath.CHANNELS];
        final double[] through = new double[n];
        FogMath.integrate(scattered, extinction, lengths, gathered, through);
        double depth = VoxelOitMath.FIRST_DEPTH;
        for (int slice = 0; slice < n; ++slice) {
            depth += lengths[slice];
            final double d = depth - VoxelOitMath.FIRST_DEPTH;
            assertEquals(Math.exp(-sigma * d), through[slice], 1e-9);
            for (int c = 0; c < FogMath.CHANNELS; ++c) {
                assertEquals(
                        light / sigma * (1 - Math.exp(-sigma * d)),
                        gathered[slice * FogMath.CHANNELS + c],
                        1e-6);
            }
        }
    }

    /** Clear media gather light by length, and let everything through. */
    @Test
    void testClearMediaGatherByLength() {
        final double[] lengths = {1, 2, 4};
        final double[] gathered = new double[9];
        final double[] through = new double[3];
        FogMath.integrate(
                new double[] {1, 1, 1, 1, 1, 1, 1, 1, 1},
                new double[3],
                lengths,
                gathered,
                through);
        assertEquals(7, gathered[6], 1e-12);
        assertEquals(1, through[2], 1e-12);
    }

    /**
     * A surface behind fog keeps its light where the fog lets it through and takes the fog's in the
     * rest: deep fog shows only the fog's own light.
     */
    @Test
    void testApplyBlendsTowardTheFog() {
        final double[] out = new double[3];
        FogMath.apply(new double[] {1, 0.5, 0}, new double[] {0.2, 0.2, 0.2}, 0.25, out);
        assertEquals(0.45, out[0], 1e-12);
        assertEquals(0.325, out[1], 1e-12);
        assertEquals(0.2, out[2], 1e-12);
    }

    /**
     * Fogging each translucent layer at its own depth, then blending the layers over one another,
     * gives what fogging the whole ray once does: the fog in front of a pane counts once, and the
     * fog between it and what is behind shows through it as much as the pane lets through. This is
     * why translucent surfaces and volume bricks look up the fog at each sample's depth rather than
     * having it added after blending.
     */
    @Test
    void testFoggedLayersBlendLikeTheWholeRay() {
        final double[] lengths = sliceLengths(500);
        final int n = lengths.length;
        final double[] extinction = new double[n];
        final double[] scattered = new double[n * FogMath.CHANNELS];
        for (int slice = 0; slice < n; ++slice) {
            // Thin fog with a dense, colored bank in the middle slices
            final boolean bank = slice > n / 3 && slice < n / 2;
            extinction[slice] = bank ? 0.05 : 0.004;
            for (int c = 0; c < FogMath.CHANNELS; ++c) {
                scattered[slice * FogMath.CHANNELS + c] = extinction[slice] * (0.5 + 0.2 * c);
            }
        }
        final double[] gathered = new double[n * FogMath.CHANNELS];
        final double[] through = new double[n];
        FogMath.integrate(scattered, extinction, lengths, gathered, through);

        final int near = n / 4;
        final int middle = (n * 3) / 5;
        final int far = n - 2;
        final double[] nearPane = {0.9, 0.2, 0.1};
        final double nearAlpha = 0.4;
        final double[] farPane = {0.1, 0.6, 0.9};
        final double farAlpha = 0.7;
        final double[] wall = {0.3, 0.3, 0.3};

        final double[] fogNear = fogged(nearPane, gathered, through, near);
        final double[] fogMiddle = fogged(farPane, gathered, through, middle);
        final double[] fogWall = fogged(wall, gathered, through, far);
        for (int c = 0; c < FogMath.CHANNELS; ++c) {
            // Blended back to front, each layer fogged at its own depth
            final double behind = farAlpha * fogMiddle[c] + (1 - farAlpha) * fogWall[c];
            final double blended = nearAlpha * fogNear[c] + (1 - nearAlpha) * behind;

            // The ray walked front to back: fog to the near pane, the pane, fog between the panes
            // seen through it, and so on
            final double toNear = gathered[near * FogMath.CHANNELS + c];
            final double toMiddle = gathered[middle * FogMath.CHANNELS + c];
            final double toFar = gathered[far * FogMath.CHANNELS + c];
            final double nearToMiddle = (toMiddle - toNear) / through[near];
            final double middleToFar = (toFar - toMiddle) / through[middle];
            final double betweenThrough = through[middle] / through[near];
            final double lastThrough = through[far] / through[middle];
            final double fromMiddle =
                    farAlpha * farPane[c] + (1 - farAlpha) * (middleToFar + lastThrough * wall[c]);
            final double fromNear =
                    nearAlpha * nearPane[c]
                            + (1 - nearAlpha) * (nearToMiddle + betweenThrough * fromMiddle);
            final double walked = toNear + through[near] * fromNear;
            assertEquals(walked, blended, 1e-12, "channel " + c);
        }
    }

    /** A surface's color fogged at the far end of a slice. */
    private static double[] fogged(double[] color, double[] gathered, double[] through, int slice) {
        final double[] out = new double[FogMath.CHANNELS];
        FogMath.apply(
                color,
                java.util.Arrays.copyOfRange(
                        gathered, slice * FogMath.CHANNELS, (slice + 1) * FogMath.CHANNELS),
                through[slice],
                out);
        return out;
    }

    /** The phase function integrates to 1 over the sphere, and is even when g is 0. */
    @Test
    void testPhaseIntegratesToOne() {
        assertEquals(1 / (4 * Math.PI), FogMath.henyeyGreenstein(0.3, 0), 1e-12);
        for (double g : new double[] {0, 0.5, -0.3, 0.8}) {
            final int steps = 20_000;
            double sum = 0;
            for (int i = 0; i < steps; ++i) {
                final double mu = -1 + (i + 0.5) * 2.0 / steps;
                sum += FogMath.henyeyGreenstein(mu, g) * 2 * Math.PI * 2.0 / steps;
            }
            assertEquals(1, sum, 1e-3, "g " + g);
        }
        assertTrue(FogMath.henyeyGreenstein(1, 0.5) > FogMath.henyeyGreenstein(-1, 0.5));
    }

    /**
     * Multiple scattering is single scattering in thin media, brightens the sunlit skin of thick
     * media, and keeps their insides from going black.
     */
    @Test
    void testMultipleScattering() {
        final double g = 0.6;
        final double cos = 0.2;
        final double thick = 4;
        for (double albedo : new double[] {0, 0.5, 1}) {
            assertEquals(
                    FogMath.henyeyGreenstein(cos, g),
                    FogMath.multipleScattering(0, 0, cos, g, albedo),
                    1e-12);
        }
        assertTrue(
                FogMath.multipleScattering(0, thick, cos, g, 0.9)
                        > 1.2 * FogMath.henyeyGreenstein(cos, g),
                "the skin of thick smoke gets light back from inside");
        final double depth = 6;
        final double single = FogMath.henyeyGreenstein(cos, g) * Math.exp(-depth);
        assertEquals(single, FogMath.multipleScattering(depth, thick, cos, g, 0), 1e-12);
        final double multiple = FogMath.multipleScattering(depth, thick, cos, g, 0.9);
        assertTrue(multiple > 10 * single, "dense smoke stays lit: " + multiple);
        assertTrue(
                multiple > FogMath.multipleScattering(depth, thick, cos, g, 0.3),
                "whiter smoke is brighter inside");
    }

    /**
     * The sky's light is whole outside a medium, e^-depth in thin or dark media, and reaches
     * further into thick white smoke.
     */
    @Test
    void testAmbientScattering() {
        final double thick = 4;
        final double depth = 3;
        for (double albedo : new double[] {0, 0.5, 1}) {
            assertEquals(1, FogMath.ambientScattering(0, thick, albedo), 1e-12);
            assertEquals(Math.exp(-depth), FogMath.ambientScattering(depth, 0, albedo), 1e-12);
        }
        assertEquals(Math.exp(-depth), FogMath.ambientScattering(depth, thick, 0), 1e-12);
        final double white = FogMath.ambientScattering(depth, thick, 0.9);
        assertTrue(white > 3 * Math.exp(-depth), "light reaches into white smoke: " + white);
        assertTrue(white < 1);
        assertTrue(white > FogMath.ambientScattering(2 * depth, thick, 0.9));
    }

    /** Height fog is its density at and below the base, and falls off by e every 1 / falloff. */
    @Test
    void testHeightFog() {
        assertEquals(0.1, FogMath.heightFog(-20, 0.1, 0.05, 0), 1e-12);
        assertEquals(0.1, FogMath.heightFog(0, 0.1, 0.05, 0), 1e-12);
        assertEquals(0.1 / Math.E, FogMath.heightFog(20, 0.1, 0.05, 0), 1e-12);
        assertEquals(0.1, FogMath.heightFog(500, 0.1, 0, 0), 1e-12);
    }

    /** Shapes' signed distances and soft edges. */
    @Test
    void testShapes() {
        assertEquals(-1, FogMath.boxDistance(0, 0, 0, 1, 2, 3), 1e-12);
        assertEquals(1, FogMath.boxDistance(2, 0, 0, 1, 2, 3), 1e-12);
        assertEquals(Math.sqrt(2), FogMath.boxDistance(2, 3, 0, 1, 2, 3), 1e-12);
        assertEquals(-2, FogMath.sphereDistance(0, 1, 0, 3), 1e-12);
        assertEquals(1, FogMath.cylinderDistance(3, 0, 0, 2, 5), 1e-12);
        assertEquals(1, FogMath.cylinderDistance(0, 6, 0, 2, 5), 1e-12);
        assertEquals(-2, FogMath.cylinderDistance(0, 0, 0, 2, 5), 1e-12);
        assertEquals(0, FogMath.edgeWeight(0.5, 2), 1e-12);
        assertEquals(1, FogMath.edgeWeight(-3, 2), 1e-12);
        assertEquals(0.5, FogMath.edgeWeight(-1, 2), 1e-12);
        assertEquals(1, FogMath.edgeWeight(-0.01, 0), 1e-12);
    }

    /** The shaders have the same math for scattering. */
    @Test
    void testShaderScattersTheSame() {
        final ShaderText fog = ShaderText.of("include/fog.glsl");
        assertEquals(FogMath.SCATTER_OCTAVES, fog.constant("SCATTER_OCTAVES"));
        assertEquals((float) FogMath.SCATTER_ATTENUATION, fog.constant("SCATTER_ATTENUATION"));
        assertEquals((float) FogMath.SCATTER_CONTRIBUTION, fog.constant("SCATTER_CONTRIBUTION"));
        assertEquals((float) FogMath.SCATTER_ECCENTRICITY, fog.constant("SCATTER_ECCENTRICITY"));
        fog.function("henyeyGreenstein")
                .assertHas(
                        "gg = g * g",
                        "denominator = 1 + gg - 2 * g * cosTheta",
                        "(1 - gg) / (4 * 3.14159265359 * denominator * sqrt(denominator))");
        final String scattered = "scattered = albedo * (1 - exp(-thickness))";
        final String attenuation = "attenuation *= SCATTER_ATTENUATION";
        final String contribution = "contribution *= SCATTER_CONTRIBUTION * scattered";
        fog.function("multipleScattering")
                .assertHas(
                        scattered,
                        "total += contribution * henyeyGreenstein(cosTheta, g * eccentricity)"
                                + " * exp(-attenuation * opticalDepth)",
                        attenuation,
                        contribution,
                        "eccentricity *= SCATTER_ECCENTRICITY");
        fog.function("ambientScattering")
                .assertHas(
                        scattered,
                        "total += contribution * exp(-attenuation * opticalDepth)",
                        "weights += contribution",
                        attenuation,
                        contribution,
                        "return total / weights");
    }

    /** The shaders have the same slices, and sum them and lay them over surfaces the same way. */
    @Test
    void testShadersIntegrateTheSame() {
        assertEquals(
                VoxelOitMath.FIRST_DEPTH,
                ShaderText.of("include/oit_volume.glsl").constant("FIRST_DEPTH"));
        final ShaderText fog = ShaderText.of("include/fog.glsl");
        fog.function("sliceDepth").assertHas("FIRST_DEPTH * exp(slice / logScale)");
        fog.function("fogApply").assertHas("color * seen.through + seen.light");
        final ShaderText integrate = ShaderText.of("fog_integrate.comp");
        assertEquals((float) FogMath.CLEAR, integrate.constant("CLEAR"));
        integrate
                .function("main")
                .assertHas(
                        "slab = exp(-extinction * segment)",
                        "within = mix(light * (1 - slab) / max(extinction, vec3(CLEAR)),"
                                + " light * segment, lessThan(extinction, vec3(CLEAR)))",
                        "gathered += through * within; through *= slab;");
    }

    /** The shaders have the same height fog and shapes. */
    @Test
    void testShadersShapeMediaTheSame() {
        ShaderText.of("include/fog_inject_main.glsl")
                .assertHas(
                        "fog.density * exp(-fog.shape.x"
                                + " * max(0, renderPosition.y - fog.shape.y))");
        ShaderText.of("include/fog.glsl")
                .function("edgeWeight")
                .assertHas(
                        "return signedDistance <= 0 ? 1 : 0",
                        "t = clamp(-signedDistance / edge, 0, 1)",
                        "return t * t * (3 - 2 * t)");
        ShaderText.of("include/media_shapes.glsl")
                .function("shapeDistance")
                .assertHas(
                        "q = abs(p) - halfSize",
                        "length(max(q, 0)) + min(max(q.x, max(q.y, q.z)), 0)",
                        "length(p) - halfSize.x",
                        "d = vec2(length(p.xz) - halfSize.x, abs(p.y) - halfSize.y)",
                        "length(max(d, 0)) + min(max(d.x, d.y), 0)");
    }
}
