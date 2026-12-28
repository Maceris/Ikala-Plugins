package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;
import com.ikalagaming.converter.texgraph.OutputNodes.Side;
import com.ikalagaming.converter.texture.TextureConvert;
import com.ikalagaming.graphics.Srgb;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.TextureSection;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** The texture graph engine: evaluation, caching, seeds, files, layouts and bakes. */
class TextureGraphTest {
    /** The content fixture's texture graph, under its tree. */
    private static final String GRAPH = "art/textures/block/stone.texgraph.yml";

    private final TextureLibrary library = TextureLibraries.standard();

    private final Evaluator.Settings settings = new Evaluator.Settings(16, 16, 7, null);

    @Test
    void srgbBytesSurviveTheTripThroughLinear() {
        for (int value = 0; value <= 255; ++value) {
            assertEquals(value, Srgb.encodeByte(Srgb.decodeByte(value)));
        }
    }

    @Test
    void outputsAreCachedAndOnlyDownstreamRunsAgain() {
        Graph graph = library.newGraph();
        String noise = graph.add("noise/value", 0, 0).getId();
        String constant = graph.add(CoreNodes.CONSTANT, 0, 100).getId();
        String add = graph.add("math/add", 200, 0).getId();
        graph.link(noise, "value", add, "a");
        graph.link(constant, "value", add, "b");
        Evaluator evaluator = new Evaluator(library);

        Plane first = evaluator.output(graph, settings, add, "result");
        assertNotNull(first);
        assertEquals(3, evaluator.getRuns());
        assertEquals(first, evaluator.output(graph, settings, add, "result"));
        assertEquals(3, evaluator.getRuns(), "Nothing changed, so nothing ran");

        graph.setParam(constant, "value", "0.25");
        Plane second = evaluator.output(graph, settings, add, "result");
        assertEquals(5, evaluator.getRuns(), "The constant and the add ran; the noise didn't");
        assertEquals(first.get(3, 4, 0) + 0.25f, second.get(3, 4, 0), 1e-6f);
    }

    @Test
    void addingANodeDoesNotReshuffleTheOthersSeeds() {
        Graph graph = library.newGraph();
        String noise = graph.add("noise/gradient", 0, 0).getId();
        Plane before = new Evaluator(library).output(graph, settings, noise, "value");
        graph.add("noise/gradient", 0, 200);
        Plane after = new Evaluator(library).output(graph, settings, noise, "value");
        assertEquals(before, after);
        assertNotEquals(
                before,
                new Evaluator(library)
                        .output(graph, new Evaluator.Settings(16, 16, 8, null), noise, "value"),
                "Another graph seed gives other noise");
    }

    @Test
    void noiseStaysInRangeAndVaries() {
        for (String kind : List.of("noise/value", "noise/gradient", "noise/cells")) {
            Graph graph = library.newGraph();
            String noise = graph.add(kind, 0, 0).getId();
            graph.setParam(noise, "octaves", "3");
            Plane small = new Evaluator(library).output(graph, settings, noise, "value");
            float low = 1;
            float high = 0;
            for (int y = 0; y < 16; ++y) {
                for (int x = 0; x < 16; ++x) {
                    float value = small.get(x, y, 0);
                    assertTrue(value >= 0 && value <= 1, kind + " is 0..1, not " + value);
                    low = Math.min(low, value);
                    high = Math.max(high, value);
                }
            }
            assertTrue(high - low > 0.2f, kind + " varies");
        }
    }

    @Test
    void reroutesAndNamedReroutesCarryValues() {
        Graph graph = library.newGraph();
        String constant = graph.add(CoreNodes.CONSTANT, 0, 0).getId();
        graph.setParam(constant, "value", "0.5");
        String send = graph.add("graph/send", 200, 0).getId();
        graph.setParam(send, "name", "half");
        String receive = graph.add("graph/receive", 0, 200).getId();
        graph.setParam(receive, "name", "half");
        String reroute = graph.add("graph/reroute", 100, 200).getId();
        String abs = graph.add("math/abs", 200, 200).getId();
        graph.link(constant, "value", send, "in");
        graph.link(receive, "out", reroute, "in");
        graph.link(reroute, "out", abs, "value");
        Plane out = new Evaluator(library).output(graph, settings, abs, "result");
        assertEquals(0.5f, out.get(0, 0, 0));
    }

    @Test
    void errorsStayOnTheirNodeAndBlockWhatUsesThem() {
        Graph graph = library.newGraph();
        String image = graph.add(CoreNodes.IMAGE, 0, 0).getId();
        String split = graph.add("channels/split", 200, 0).getId();
        graph.link(image, "color", split, "color");
        Evaluator evaluator = new Evaluator(library);
        assertNull(evaluator.output(graph, settings, split, "r"));
        assertEquals("Choose an image file", evaluator.getErrors().get(image));
        assertTrue(evaluator.getErrors().get(split).contains("has an error"));
    }

    @Test
    void theFileRoundTrips() {
        TextureGraph graph = new TextureGraph(library);
        graph.setWidth(32);
        graph.setSeed(42);
        graph.setTexture("block/test");
        graph.setModel("block/cube_column");
        String noise = graph.getGraph().add("noise/cells", 0, 0).getId();
        String output = graph.getGraph().add(OutputNodes.COLUMN, 240, 0).getId();
        graph.getGraph().link(noise, "value", output, "side_height");
        String text = graph.write();

        TextureGraph read = new TextureGraph(library);
        assertTrue(read.read(text).isEmpty());
        assertEquals(32, read.getWidth());
        assertEquals(42, read.getSeed());
        assertEquals("block/cube_column", read.getModel());
        assertEquals(text, read.write());
    }

    @Test
    void layoutsComeFromTheModels(@TempDir Path temp) throws IOException {
        Path data = ContentFixture.create(temp).data();
        FaceLayout all = Baker.layout(data, "block/cube_all");
        assertEquals(1, all.tiles());
        assertEquals(Map.of(Side.SIDE, 0, Side.UP, 0, Side.DOWN, 0), all.tileOf());
        FaceLayout column = Baker.layout(data, "block/cube_column");
        assertEquals(2, column.tiles());
        assertEquals(Map.of(Side.SIDE, 0, Side.UP, 1, Side.DOWN, 1), column.tileOf());
        assertEquals(List.of(0, 1), column.place(OutputNodes.faces(OutputNodes.COLUMN)));
        assertFalse(placeFails(all, OutputNodes.ALL));
        assertTrue(placeFails(all, OutputNodes.COLUMN), "A column needs two tiles");
        assertTrue(
                placeFails(column, OutputNodes.BOTTOM_TOP),
                "The column's model shows one tile for both ends");
        assertTrue(placeFails(column, OutputNodes.ALL), "One face can't fill two tiles");
    }

    private static boolean placeFails(FaceLayout layout, String output) {
        try {
            layout.place(OutputNodes.faces(output));
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    @Test
    void aGraphBakesTheTextureItsBuildWrote(@TempDir Path temp) throws IOException {
        ContentFixture fixture = ContentFixture.create(temp.resolve("fixture"));
        Path file = fixture.file(GRAPH);
        TextureGraph graph = new TextureGraph(library);
        assertEquals(List.of(), graph.read(Files.readString(file), file.getParent()));
        for (Graph.Node node : graph.getGraph().nodes()) {
            assertNotEquals(CoreNodes.IMAGE, node.getType(), "It is made from nodes");
        }
        // Bake again into another folder, with the models the layout comes from
        Path again = temp.resolve("again");
        ContentFixture.copy(fixture.data().resolve("models"), again.resolve("models"));
        Baker.Result result = Baker.bake(graph, new Evaluator(library), file.getParent(), again);
        assertTrue(result.ok(), result.problems().toString());
        Path shipped = Baker.shipped(graph, file.getParent());
        assertTrue(Files.isRegularFile(shipped), shipped + " was built");
        assertTrue(
                TextureConvert.same(
                        TextureConvert.read(
                                again.resolve("textures").resolve(graph.getTexture() + Baker.PNG)),
                        TextureSection.read(AssetFile.open(shipped))),
                "A bake makes the texture its build wrote");
    }

    @Test
    void aNodeBuiltTextureBakesTheSameBytesEveryRun(@TempDir Path temp) throws Exception {
        String first = bakeNodeBuilt(temp.resolve("one"));
        String second = bakeNodeBuilt(temp.resolve("two"));
        assertEquals(first, second);
        for (String suffix : List.of("", Baker.HEIGHT_SUFFIX, Baker.NORMAL_SUFFIX)) {
            String file = "textures/block/golden" + suffix + Baker.PNG;
            assertEquals(
                    -1L,
                    Files.mismatch(
                            temp.resolve("one").resolve(file), temp.resolve("two").resolve(file)),
                    file + " is the same file every run");
        }
    }

    @Test
    void aNodeBuiltTextureMakesTheSamePixels(@TempDir Path temp) throws Exception {
        bakeNodeBuilt(temp);
        List<String> actual = new ArrayList<>();
        boolean same = true;
        for (Sample sample : SAMPLES) {
            int[] channels = sample.read(temp);
            actual.add(sample.with(channels));
            for (int c = 0; c < channels.length; ++c) {
                same &= Math.abs(channels[c] - sample.channels()[c]) <= TOLERANCE;
            }
        }
        assertTrue(
                same,
                "The pixels changed. If a node's math was meant to change, refresh SAMPLES with:\n"
                        + String.join(",\n", actual));
    }

    /**
     * A pixel of a baked map, to notice a change in what nodes make.
     *
     * @param suffix The map's suffix, like {@link Baker#NORMAL_SUFFIX}; empty for the color.
     * @param x The pixel's column.
     * @param y The pixel's row.
     * @param channels Its channels, 0 to 255; a 16-bit height is scaled to 8 bits.
     */
    private record Sample(String suffix, int x, int y, int... channels) {
        /**
         * Read the pixel from a bake.
         *
         * @param data Where the texture was baked.
         * @return Its channels, as {@link #channels()} has them.
         * @throws IOException If the map can't be read.
         */
        int[] read(Path data) throws IOException {
            BufferedImage image =
                    TextureGraphTest.read(
                            data.resolve("textures/block/golden" + suffix + Baker.PNG));
            int[] pixel = image.getRaster().getPixel(x, y, (int[]) null);
            int bits = image.getColorModel().getComponentSize(0);
            int[] channels = new int[Math.min(pixel.length, 3)];
            for (int c = 0; c < channels.length; ++c) {
                channels[c] = bits > 8 ? Math.round(pixel[c] / 257f) : pixel[c];
            }
            return channels;
        }

        /**
         * This sample with other channels, written as code for {@link #SAMPLES}.
         *
         * @param read The channels.
         * @return The code.
         */
        String with(int[] read) {
            String map =
                    suffix.isEmpty()
                            ? "\"\""
                            : Baker.HEIGHT_SUFFIX.equals(suffix)
                                    ? "Baker.HEIGHT_SUFFIX"
                                    : "Baker.NORMAL_SUFFIX";
            StringBuilder code = new StringBuilder("new Sample(" + map + ", " + x + ", " + y);
            for (int value : read) {
                code.append(", ").append(value);
            }
            return code.append(')').toString();
        }
    }

    /** How far a channel may be from its sample, out of 255, for floating point differences. */
    private static final int TOLERANCE = 1;

    /**
     * Pixels of the node-built texture: color, height and normal maps. Change them only when a node
     * is meant to change what it makes. To refresh them, run this test, check the new texture looks
     * right, and paste the list the failure prints here.
     */
    private static final List<Sample> SAMPLES =
            List.of(
                    new Sample("", 2, 3, 110, 100, 89),
                    new Sample("", 9, 12, 132, 121, 108),
                    new Sample("", 14, 5, 106, 96, 85),
                    new Sample("", 7, 7, 113, 104, 92),
                    new Sample(Baker.HEIGHT_SUFFIX, 4, 10, 96),
                    new Sample(Baker.HEIGHT_SUFFIX, 11, 1, 163),
                    new Sample(Baker.NORMAL_SUFFIX, 5, 5, 140, 165, 249),
                    new Sample(Baker.NORMAL_SUFFIX, 12, 14, 145, 152, 251));

    /**
     * Bake a texture made only from nodes, and hash its files.
     *
     * @param data Where to bake.
     * @return The hash of the color, height and normal maps' pixels.
     * @throws Exception If it can't be baked or hashed.
     */
    private String bakeNodeBuilt(Path data) throws Exception {
        TextureGraph texture = new TextureGraph(library);
        texture.setSeed(3);
        texture.setTexture("block/golden");
        Graph graph = texture.getGraph();
        String cells = graph.add("noise/cells", 0, 0).getId();
        graph.setParam(cells, "size", "5");
        String grain = graph.add("noise/gradient", 0, 160).getId();
        graph.setParam(grain, "octaves", "3");
        String height = graph.add("math/lerp", 200, 0).getId();
        graph.link(cells, "value", height, "a");
        graph.link(grain, "value", height, "b");
        String dark = graph.add(CoreNodes.COLOR_INPUT, 200, 160).getId();
        graph.setParam(dark, "color", "#4a4038");
        String light = graph.add(CoreNodes.COLOR_INPUT, 200, 320).getId();
        graph.setParam(light, "color", "#9a8f80");
        String blend = graph.add("ops/blend", 400, 160).getId();
        graph.link(dark, "color", blend, "base");
        graph.link(light, "color", blend, "top");
        graph.link(height, "result", blend, "mask");
        String output = graph.add(OutputNodes.ALL, 600, 0).getId();
        graph.link(blend, "color", output, "color");
        graph.link(height, "result", output, "height");
        Baker.Result result = Baker.bake(texture, new Evaluator(library), data, data);
        assertTrue(result.ok(), result.problems().toString());
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String suffix : List.of("", Baker.HEIGHT_SUFFIX, Baker.NORMAL_SUFFIX)) {
            // Pixels, not file bytes, so a JDK whose PNG encoder packs differently still passes
            BufferedImage image = read(data.resolve("textures/block/golden" + suffix + Baker.PNG));
            for (int value :
                    image.getRaster()
                            .getPixels(0, 0, image.getWidth(), image.getHeight(), (int[]) null)) {
                digest.update((byte) value);
                digest.update((byte) (value >> 8));
            }
        }
        return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }

    private static BufferedImage read(Path file) throws IOException {
        return ImageIO.read(file.toFile());
    }

    /** A map that can't be written is a problem, and leaves the one that was there. */
    @Test
    void aFailedBakeLeavesTheOldMap(@TempDir Path data) throws IOException {
        TextureGraph texture = new TextureGraph(library);
        texture.setTexture("plain");
        Graph graph = texture.getGraph();
        String color = graph.add(CoreNodes.COLOR_INPUT, 0, 0).getId();
        graph.setParam(color, "color", "#4a4038");
        String output = graph.add(OutputNodes.ALL, 200, 0).getId();
        graph.link(color, "color", output, "color");
        Path map = data.resolve("textures").resolve("plain" + Baker.PNG);
        assertTrue(Baker.bake(texture, new Evaluator(library), data, data).ok());
        byte[] before = Files.readAllBytes(map);
        graph.setParam(color, "color", "#9a8f80");
        // A folder where the new map would go first makes the write fail
        Path inTheWay = map.resolveSibling(map.getFileName() + SafeFiles.TEMPORARY);
        Files.createDirectories(inTheWay.resolve("full"));
        assertFalse(Baker.bake(texture, new Evaluator(library), data, data).ok());
        assertArrayEquals(before, Files.readAllBytes(map));
    }
}
