package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.texgraph.OutputNodes;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Tests baking the graphs that read a shared file. */
class GraphToolTest {
    /** A graph with a node of a type that doesn't exist would ship without what it makes. */
    @Test
    void aGraphThatCannotAllBeReadIsNotBaked(@TempDir Path folder) throws IOException {
        final TextureGraph texture = new TextureGraph(TextureLibraries.standard());
        texture.setData(".");
        texture.setTexture("made");
        final Graph graph = texture.getGraph();
        final String noise = graph.add("noise/white", 0, 0).getId();
        final String cells = graph.add("noise/value", 0, 100).getId();
        final String output = graph.add(OutputNodes.ALL, 200, 0).getId();
        graph.link(noise, "value", output, "color");
        graph.link(cells, "value", output, "roughness");
        final Path file = folder.resolve("made" + TextureGraph.SUFFIX);
        Files.writeString(file, texture.write().replace("noise/value", "noise/gone"));
        final Path shipped = folder.resolve("textures/made.ika");

        final List<String> problems = new ArrayList<>();
        assertEquals(0, GraphTool.bakeUser(file, problems));
        assertTrue(problems.getFirst().contains("noise/gone"), problems.toString());
        assertFalse(Files.exists(shipped));

        problems.clear();
        Files.writeString(file, texture.write());
        assertEquals(1, GraphTool.bakeUser(file, problems), problems.toString());
        assertEquals(List.of(), problems);
        assertTrue(Files.exists(shipped));
    }
}
