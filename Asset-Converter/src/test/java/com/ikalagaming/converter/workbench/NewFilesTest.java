package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.ModelGraphFile;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Tests making folders and starter graphs from the Files panel. */
class NewFilesTest {
    /** The name the tests type. */
    private static final String LADDER = "ladder";

    /** A model graph gets its suffix, and its text reads back as a graph with an output. */
    @Test
    void testModelGraph(@TempDir Path folder) throws IOException {
        final Path made = NewFiles.make(folder, NewFiles.MODEL_GRAPH, " " + LADDER + " ");
        assertEquals(LADDER + ModelGraphFile.SUFFIX, made.getFileName().toString());
        final var read = ModelGraphFile.read(new ModelLibrary(), Files.readString(made));
        assertTrue(
                read.graph().nodes().stream()
                        .anyMatch(node -> ModelLibrary.OUTPUT.equals(node.getType())),
                "no output");
        // Typed with the suffix, it isn't added again
        assertEquals(
                "pot" + ModelGraphFile.SUFFIX,
                NewFiles.MODEL_GRAPH.fileName("pot" + ModelGraphFile.SUFFIX));
    }

    /** A texture graph reads back. */
    @Test
    void testTextureGraph(@TempDir Path folder) throws IOException {
        final Path made = NewFiles.make(folder, NewFiles.TEXTURE_GRAPH, LADDER);
        assertEquals(LADDER + TextureGraph.SUFFIX, made.getFileName().toString());
        final TextureGraph read = new TextureGraph(TextureLibraries.standard());
        read.read(Files.readString(made));
        assertEquals(TextureGraph.DEFAULT_SIZE, read.getWidth());
    }

    /** A folder is made, and names that would land elsewhere or on a file are refused. */
    @Test
    void testFolderAndProblems(@TempDir Path folder) throws IOException {
        assertTrue(Files.isDirectory(NewFiles.make(folder, NewFiles.FOLDER, LADDER)));
        assertNotNull(NewFiles.problem(folder, NewFiles.FOLDER, LADDER), "already there");
        assertNotNull(NewFiles.problem(folder, NewFiles.MODEL_GRAPH, " "));
        assertNotNull(NewFiles.problem(folder, NewFiles.MODEL_GRAPH, "../out"));
        assertNotNull(NewFiles.problem(folder, NewFiles.MODEL_GRAPH, ModelGraphFile.SUFFIX));
        assertNull(NewFiles.problem(folder, NewFiles.MODEL_GRAPH, LADDER));
        NewFiles.make(folder, NewFiles.MODEL_GRAPH, LADDER);
        assertThrows(IOException.class, () -> NewFiles.make(folder, NewFiles.MODEL_GRAPH, LADDER));
    }
}
