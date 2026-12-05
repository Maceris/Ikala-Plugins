package com.ikalagaming.graphics.gui.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.StyleVariable;

import org.joml.Vector2f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

class StyleVariableTest {

    /** How much precision we expect in float comparisons. */
    private static final float DELTA = 0.001f;

    static Stream<Arguments> styleVarProvider() {
        return Stream.of(StyleVariable.values()).map(Arguments::of);
    }

    /** A fresh context for each case, so cases can't see each other's style changes. */
    @BeforeEach
    void setUp() {
        final Context context = IkGui.createContext();
        // Don't read or write an .ini file
        context.io.iniFilename = null;
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    @ParameterizedTest
    @MethodSource("styleVarProvider")
    void testSetterAndGetter(StyleVariable variable) {
        final int averageValue = (variable.getMaxValue() + variable.getMinValue()) / 2;
        if (variable.getExpectedType() == Float.class) {
            if (variable.getDimensions() == 1) {
                IkGui.getContext().style.variable.setStyleVarFloat(variable, averageValue);
                assertEquals(averageValue, IkGui.getStyleVarFloat(variable));
            } else if (variable.getDimensions() == 2) {
                IkGui.getContext()
                        .style
                        .variable
                        .setStyleVarFloat2(variable, averageValue, averageValue + 1);
                Vector2f actual = new Vector2f(-10_000, -10_000);
                IkGui.getStyleVarFloat2(variable, actual);
                assertEquals(averageValue, actual.x, DELTA);
                assertEquals(averageValue + 1, actual.y, DELTA);
            } else if (variable.getDimensions() == 4) {
                IkGui.getContext()
                        .style
                        .variable
                        .setStyleVarFloat4(
                                variable,
                                averageValue,
                                averageValue + 1,
                                averageValue + 2,
                                averageValue + 3);
                Vector4f actual = new Vector4f(-10_000);
                IkGui.getStyleVarFloat4(variable, actual);
                assertEquals(averageValue, actual.x, DELTA);
                assertEquals(averageValue + 1, actual.y, DELTA);
                assertEquals(averageValue + 2, actual.z, DELTA);
                assertEquals(averageValue + 3, actual.w, DELTA);

                // Pushing and popping restores all 4 components
                IkGui.pushStyleVarFloat4(variable, 1, 2, 3, 4);
                IkGui.getStyleVarFloat4(variable, actual);
                assertEquals(4, actual.w, DELTA);
                IkGui.popStyleVar();
                IkGui.getStyleVarFloat4(variable, actual);
                assertEquals(averageValue, actual.x, DELTA);
                assertEquals(averageValue + 3, actual.w, DELTA);
            } else {
                fail("Unexpected dimensions");
            }
        } else if (variable.getExpectedType() == Integer.class) {
            if (variable.getDimensions() == 1) {
                IkGui.getContext().style.variable.setStyleVarInt(variable, averageValue);
                assertEquals(averageValue, IkGui.getStyleVarInt(variable));
            } else {
                fail("Unexpected dimensions");
            }
        } else {
            fail("Unexpected type");
        }
    }
}
