package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Tests that every texture node type in the standard library and each setting says what it does.
 */
class TextureHelpTest {
    /** Every node type and setting has help text. */
    @Test
    void testEverythingDescribed() {
        final List<String> missing = new ArrayList<>();
        for (NodeTypes.NodeType type : TextureLibraries.standard().getNodeTypes().all()) {
            if (TextureHelp.node(type.id()) == null) {
                missing.add(type.id());
            }
            for (NodeTypes.Param param : type.params()) {
                if (TextureHelp.param(type.id(), param.name()) == null) {
                    missing.add(type.id() + "/" + param.name());
                }
            }
        }
        assertTrue(missing.isEmpty(), "no help for " + missing);
    }

    /** A setting that means something else on one node says so there, and shared ones agree. */
    @Test
    void testOverrides() {
        assertNotEquals(
                TextureHelp.param("noise/white", "size"), TextureHelp.param("noise/value", "size"));
        assertEquals(
                TextureHelp.param("noise/value", "octaves"),
                TextureHelp.param("noise/ridged", "octaves"));
        assertEquals(
                TextureHelp.param("pattern/bricks", Evaluator.SEED),
                TextureHelp.param("coords/cells", Evaluator.SEED));
    }

    /** Subgraph inputs and outputs of any pin type are described; unknown types aren't. */
    @Test
    void testSubgraphsAndUnknown() {
        assertNotNull(TextureHelp.node("subgraph/input/someday"));
        assertNotNull(TextureHelp.param("subgraph/output/someday", "name"));
        assertNull(TextureHelp.node("no/such/node"));
        assertNull(TextureHelp.param("no/such/node", "nothing"));
    }
}
