package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Tests finding and running partgen for a part graph. */
class PartgenSenderTest {
    /** partgen is the first folder up from the graph with its script. */
    @Test
    void testFindsPartgen(@TempDir Path folder) throws IOException {
        final Path partgen = folder.resolve("tools/partgen");
        final Path hand = Files.createDirectories(partgen.resolve("hand"));
        final Path graph = hand.resolve("leg.modelgraph.yml");
        assertNull(PartgenSender.folderFor(graph));
        Files.writeString(partgen.resolve(PartgenSender.SCRIPT), "");
        assertEquals(partgen, PartgenSender.folderFor(graph));
    }

    /** It runs with the ComfyUI venv's Python its config names, else plain python. */
    @Test
    void testPython(@TempDir Path folder) throws IOException {
        assertEquals("python", PartgenSender.python(folder));
        final Path comfy = folder.resolve("comfy");
        final Path venv = comfy.resolve(".venv/Scripts/python.exe");
        Files.createDirectories(venv.getParent());
        Files.writeString(venv, "");
        Files.writeString(
                folder.resolve(PartgenSender.CONFIG),
                "{\"comfy\": \"" + comfy.toString().replace('\\', '/') + "\", \"work\": \"w\"}");
        assertEquals(venv.toString(), Path.of(PartgenSender.python(folder)).toString());
        assertEquals(
                List.of("py", PartgenSender.SCRIPT, PartgenSender.COMMAND, venv.toString()),
                PartgenSender.command("py", venv));
    }

    /** With no partgen beside the graph, sending says how to point at it. */
    @Test
    void testNoPartgen(@TempDir Path folder) {
        final List<String> news = new ArrayList<>();
        final PartgenSender sender = new PartgenSender(Runnable::run);
        assertFalse(sender.send(folder.resolve("leg.modelgraph.yml"), news::add));
        assertTrue(news.getFirst().contains(PartgenSender.DIR_PROPERTY), news.toString());
        assertFalse(sender.busy());
    }
}
