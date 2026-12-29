package com.ikalagaming.converter.modelgraph.recipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tests that every model node type and each of its settings says what it does, and that node types
 * are listed in the search by what they do: shapes apart from the nodes that change parts.
 */
class ModelHelpTest {
    /** The node types. */
    private final ModelLibrary library = new ModelLibrary();

    /**
     * The model node types.
     *
     * @return Them.
     */
    private List<NodeTypes.NodeType> types() {
        final List<NodeTypes.NodeType> types =
                library.getNodeTypes().all().stream()
                        .filter(
                                type ->
                                        type.id().startsWith("model/")
                                                || type.id().startsWith("field/"))
                        .toList();
        assertFalse(types.isEmpty());
        return types;
    }

    /** Every node type and setting has help text. */
    @Test
    void testEverythingDescribed() {
        final List<String> missing = new ArrayList<>();
        for (NodeTypes.NodeType type : types()) {
            if (ModelHelp.node(type.id()) == null) {
                missing.add(type.id());
            }
            for (NodeTypes.Param param : type.params()) {
                if (ModelHelp.param(type.id(), param.name()) == null) {
                    missing.add(type.id() + "/" + param.name());
                }
            }
        }
        assertTrue(missing.isEmpty(), "no help for " + missing);
    }

    /** A setting that means something else on one node says so there. */
    @Test
    void testOverrides() {
        assertNotEquals(
                ModelHelp.param(ModelLibrary.BOX, ModelLibrary.FROM),
                ModelHelp.param(ModelLibrary.PLANE, ModelLibrary.FROM));
        assertEquals(
                ModelHelp.param(ModelLibrary.BOX, ModelLibrary.FROM),
                ModelHelp.param(ShapeNodes.FRAME, ModelLibrary.FROM));
    }

    /** Shapes, transforms, combining nodes and the output are listed apart. */
    @Test
    void testCategories() {
        final Map<String, String> expected =
                Map.of(
                        ModelLibrary.BOX, ModelLibrary.SHAPES,
                        ShapeNodes.LATHE, ModelLibrary.SHAPES,
                        FieldNode.FIELD, ModelLibrary.SHAPES,
                        ModelLibrary.MIRROR, ModelLibrary.TRANSFORMS,
                        ShapeNodes.ARRAY, ModelLibrary.TRANSFORMS,
                        ModelLibrary.CONDITION, ModelLibrary.TRANSFORMS,
                        ModelLibrary.JOIN, ModelLibrary.COMBINING,
                        ShapeNodes.COMBINE, ModelLibrary.COMBINING,
                        ModelLibrary.OUTPUT, ModelLibrary.OUTPUTS);
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            assertEquals(
                    entry.getValue(),
                    library.getNodeTypes().get(entry.getKey()).category(),
                    entry.getKey());
        }
        // Every node without inputs makes parts or a field, so it is a shape
        for (NodeTypes.NodeType type : types()) {
            assertEquals(
                    type.inputs().isEmpty(),
                    ModelLibrary.SHAPES.equals(type.category())
                            || SdfNodes.FIELDS.equals(type.category()),
                    type.id() + " in " + type.category());
        }
    }
}
