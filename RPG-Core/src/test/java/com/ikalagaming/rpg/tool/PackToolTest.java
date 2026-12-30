package com.ikalagaming.rpg.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.TestPacks;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Tests the pack command. */
class PackToolTest {

    private static final String HEADLESS = "java.awt.headless";

    /** What the property was before these tests, null if it wasn't set. */
    private static String headlessBefore;

    @TempDir private Path folder;
    private TestPacks packs;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeAll
    static void noScreen() {
        headlessBefore = System.setProperty(HEADLESS, "true");
    }

    @AfterAll
    static void restoreScreen() {
        if (headlessBefore == null) {
            System.clearProperty(HEADLESS);
        } else {
            System.setProperty(HEADLESS, headlessBefore);
        }
    }

    @BeforeEach
    void setUp() {
        packs = new TestPacks(folder.resolve("packs"));
    }

    private int run(String... args) {
        out.reset();
        err.reset();
        final List<String> all = new ArrayList<>(List.of(args));
        all.addAll(List.of("--packs", folder.resolve("packs").toString()));
        return PackTool.run(
                all,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String said(ByteArrayOutputStream stream) {
        return stream.toString(StandardCharsets.UTF_8);
    }

    /** Arguments that make no sense get told how to use it. */
    @Test
    void nonsenseGetsUsage() {
        for (String[] args :
                new String[][] {
                    {},
                    {"dance"},
                    {"list", "all"},
                    {"draw"},
                    {"draw", "room"},
                    {"check", "--quick", "yes"},
                    {"check", "--packs", "no\0path"},
                    {"card", "mug"},
                    {"talk"},
                    {"talk", "cook"},
                    {"look", "room"},
                    {"explain", "inn:room"},
                    {"explain", "room", "kick the mug"},
                    {"draw", "inn:room", "--scale", "0"},
                    {"draw", "inn:room", "--scale", "big"}
                }) {
            assertEquals(PackTool.USAGE, run(args), String.join(" ", args));
            assertTrue(said(err).startsWith("Usage:"));
        }
    }

    /** It shows cards, and says what there is if a thing isn't. */
    @Test
    void cardsAreShown() {
        assertEquals(PackTool.GOOD, run("card", "rules:mug"), () -> said(err));
        assertEquals(
                List.of(
                        "Mug",
                        "Plain",
                        "A wooden mug.",
                        "It has been dropped before.",
                        "Not for soup.",
                        "Grit: 2 bits"),
                said(out).lines().toList());
        assertEquals(PackTool.BAD, run("card", "rules:mugg"));
        assertTrue(said(err).contains("rules:mug"), () -> said(err));
    }

    /** It shows what someone who comes to a map reads. */
    @Test
    void mapsAreLookedAt() {
        assertEquals(PackTool.GOOD, run("look", "inn:room"), () -> said(err));
        assertTrue(said(out).startsWith("The first time: A room. Also "), () -> said(out));
        assertEquals(PackTool.BAD, run("look", "inn:attic"));
        assertTrue(said(err).contains("inn:attic"), () -> said(err));
    }

    /** Conversations are written as one text, with the words they have. */
    @Test
    void conversationsAreShown() {
        assertEquals(PackTool.GOOD, run("talk", "inn:cook"), () -> said(err));
        final List<String> lines = said(out).lines().toList();
        assertEquals("inn:cook", lines.getFirst());
        assertTrue(lines.contains("    \"I need a cup, {actor}.\""), () -> said(out));
        assertTrue(lines.contains("    does: set_quest inn:cup!mentioned"), () -> said(out));
        assertTrue(
                lines.contains("    - Look around  [if remembers(actor, asked)]  (ends)"),
                () -> said(out));
        assertEquals(PackTool.BAD, run("talk", "inn:cok"));
        assertTrue(said(err).contains("inn:cook"), () -> said(err));
    }

    /** A thing with another name in a theme is no longer called what it was. */
    @Test
    void themesReplaceWords() {
        packs.withTheme();
        assertEquals(PackTool.GOOD, run("explain", "inn:room", "kick the burning tin cup"));
        assertEquals("rules:kick(patient inn:room/mug)", said(out).lines().toList().getLast());
        assertEquals(PackTool.GOOD, run("explain", "inn:room", "kick the mug"));
        assertEquals("doesn't know \"mug\"", said(out).lines().toList().getLast());
    }

    /** It lists packs with their versions. */
    @Test
    void packsAreListed() {
        assertEquals(PackTool.GOOD, run("list"));
        assertEquals(3, said(out).lines().count());
        assertTrue(said(out).startsWith("inn 0.1.0 (campaign)"));
    }

    /** It tells how a text is understood, and what is in the way if it isn't. */
    @Test
    void textsAreExplained() {
        assertEquals(PackTool.GOOD, run("explain", "inn:room", "Kick the burning mug"));
        assertEquals("", said(err));
        assertTrue(said(out).startsWith("Read as: kick the burning mug"), said(out));
        assertTrue(said(out).contains("mug at 17: noun kind rules:mug"), said(out));
        assertEquals("rules:kick(patient inn:room/mug)", said(out).lines().toList().getLast());
        assertEquals(PackTool.GOOD, run("explain", "inn:room", "kick the moon"));
        assertEquals("doesn't know \"moon\"", said(out).lines().toList().getLast());
        assertEquals(PackTool.BAD, run("explain", "inn:attic", "kick the mug"));
        assertTrue(said(err).contains("inn:attic"), said(err));
        assertEquals(PackTool.BAD, run("explain", "inn:room", "kick the mug", "--language", "de"));
        assertTrue(said(err).contains("language.yml"), said(err));
    }

    /** Checking fails on errors, and on warnings if asked to. */
    @Test
    void checkingFailsOnErrors() {
        assertEquals(PackTool.GOOD, run("check", "--strict"));
        assertEquals("", said(err));
        packs.write("road/links.yml", "");
        assertEquals(PackTool.GOOD, run("check"));
        assertTrue(said(err).startsWith("warning: road/maps/lane.yml: "), said(err));
        assertEquals(PackTool.BAD, run("check", "--strict"));
        assertEquals(PackTool.GOOD, run("check", "inn", "--strict"));
        packs.change(TestPacks.ROOM_FILE, "rules:goose", "rules:gose");
        assertEquals(PackTool.BAD, run("check"));
        assertTrue(said(err).contains("Did you mean rules:goose?"), said(err));
        assertEquals(PackTool.BAD, run("check", "missing"));
    }

    /** Maps are drawn at the size asked for, with everything on them. */
    @Test
    void mapsAreDrawn() throws IOException {
        final Path file = folder.resolve("pictures/room.png");
        assertEquals(
                PackTool.GOOD, run("draw", "inn:room", "--scale", "100", "-o", file.toString()));
        final BufferedImage picture = ImageIO.read(file.toFile());
        // 8 m of room and the margin of 0.8 m on both sides
        assertEquals(960, picture.getWidth());
        assertEquals(0x4A3A2E, picture.getRGB(80 + 600, 80) & 0xFFFFFF, "the top wall");
        assertEquals(0xE0913A, picture.getRGB(80 + 800, 80 + 340) & 0xFFFFFF, "the door");
        assertEquals(0x7FB069, picture.getRGB(80 + 85, 80 + 520) & 0xFFFFFF, "the cook");
        assertEquals(0xD9BE94, picture.getRGB(80 + 550, 80 + 550) & 0xFFFFFF, "the floor");
    }

    /** A map with mistakes is still drawn, but says so. */
    @Test
    void brokenMapsAreStillDrawn() {
        final Path file = folder.resolve("lane.png");
        packs.change("road/maps/lane.yml", "0.5", "0.4");
        assertEquals(PackTool.BAD, run("draw", "road:lane", "-o", file.toString()));
        assertTrue(Files.isRegularFile(file));
        assertTrue(said(err).contains("0.25"));
        assertEquals(PackTool.BAD, run("draw", "road:line", "-o", file.toString()));
        assertTrue(said(err).contains("Did you mean road:lane?"));
    }

    /** A map that would make a huge picture is refused. */
    @Test
    void hugePicturesAreRefused() {
        packs.write(
                "road/maps/lane.yml",
                "{ rooms: { verge: { box: [0, 0, 90000, 90000], floor: rules:grass } } }");
        final Path file = folder.resolve("lane.png");
        assertEquals(PackTool.BAD, run("draw", "road:lane", "-o", file.toString()));
        assertTrue(said(err).contains("--scale"), said(err));
    }
}
