package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.StyleVariable;
import com.ikalagaming.graphics.gui.flags.ItemFlags;
import com.ikalagaming.graphics.gui.util.Color;

import org.joml.Vector2f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

/** Tests for mixed values, pushing one component of a style variable, and float style colors. */
class IkGuiMixedValueTest extends IkGuiHeadless {

    /** Run some widgets in a window, returning the text they rendered. */
    private String renderedText(Runnable widgets) {
        final Runnable ui =
                host(
                        () -> {
                            widgets.run();
                        });
        frame(ui);
        frame(
                host(
                        () -> {
                            IkGui.logToClipboard();
                            widgets.run();
                            IkGui.logFinish();
                        }));
        return IkGui.getClipboardText();
    }

    @Test
    void testPushStyleVarX() {
        final Vector2f before = new Vector2f(context.style.variable.framePadding);
        frame(
                () -> {
                    IkGui.pushStyleVarX(StyleVariable.FRAME_PADDING, 13);
                    assertEquals(13, context.style.variable.framePadding.x);
                    assertEquals(before.y, context.style.variable.framePadding.y);
                    IkGui.pushStyleVarY(StyleVariable.FRAME_PADDING, 7);
                    assertEquals(new Vector2f(13, 7), context.style.variable.framePadding);
                    IkGui.popStyleVar(2);
                });
        assertEquals(before, context.style.variable.framePadding);
    }

    @Test
    void testPushStyleVarXNeedsTwoFloats() {
        expectErrors("is not 2 floats");
        final float before = context.style.variable.frameRounding;
        frame(() -> IkGui.pushStyleVarX(StyleVariable.FRAME_ROUNDING, 5));
        // Nothing was pushed, or the end of the frame would report a missing popStyleVar()
        assertEquals(before, context.style.variable.frameRounding);
    }

    @Test
    void testGetStyleColorVec4() {
        assertEquals(new Vector4f(1, 1, 1, 1), IkGui.getStyleColorVec4(ColorType.TEXT));
        frame(
                () -> {
                    IkGui.pushStyleColor(ColorType.TEXT, Color.rgba(255, 0, 0, 255));
                    final Vector4f pushed = new Vector4f();
                    IkGui.getStyleColorVec4(ColorType.TEXT, pushed);
                    assertEquals(new Vector4f(1, 0, 0, 1), pushed);
                    IkGui.popStyleColor();
                });
        assertEquals(new Vector4f(1, 1, 1, 1), IkGui.getStyleColorVec4(ColorType.TEXT));
    }

    @Test
    void testDragsAndSlidersShowTheMixedLabel() {
        final float[] value = {12.0f};
        final Runnable widgets =
                () -> {
                    IkGui.dragFloat("Drag", value);
                    IkGui.sliderFloat("Slider", value, 0, 100);
                    IkGui.vSliderFloat("VSlider", 20, 80, value, 0, 100);
                };
        final String normal = renderedText(widgets);
        assertTrue(normal.contains("{ 12.000 }"), normal);
        assertFalse(normal.contains("{ - }"), normal);

        final String mixed =
                renderedText(
                        () -> {
                            IkGui.pushItemFlag(ItemFlags.MIXED_VALUE, true);
                            widgets.run();
                            IkGui.popItemFlag();
                        });
        assertFalse(mixed.contains("12.000"), mixed);
        // The drag and the slider, the vertical slider doesn't decorate its value
        assertTrue(mixed.contains("{ - } Drag"), mixed);
        assertTrue(mixed.contains("{ - } Slider"), mixed);
        assertTrue(mixed.contains("- VSlider"), mixed);

        context.mixedValueLabel = "(various)";
        final String custom =
                renderedText(
                        () -> {
                            IkGui.pushItemFlag(ItemFlags.MIXED_VALUE, true);
                            widgets.run();
                            IkGui.popItemFlag();
                        });
        assertTrue(custom.contains("{ (various) }"), custom);
    }

    private static long circlesInColor(int color) {
        return DrawnShape.of(find("Host").drawList).stream()
                .filter(shape -> shape.type() == DrawList.ElementType.CIRCLE)
                .filter(shape -> shape.color() == color)
                .count();
    }

    @Test
    void testMixedRadioButtonHasNoMark() {
        final int markColor = Color.rgba(1, 2, 3, 255);
        context.style.color.set(ColorType.CHECK_MARK, markColor);
        final boolean[] mixed = {false};
        final Runnable ui =
                host(
                        () -> {
                            IkGui.pushItemFlag(ItemFlags.MIXED_VALUE, mixed[0]);
                            IkGui.radioButton("Radio", true);
                            IkGui.popItemFlag();
                        });
        frame(ui);
        frame(ui);
        assertEquals(1, circlesInColor(markColor));
        mixed[0] = true;
        frame(ui);
        assertEquals(0, circlesInColor(markColor));
    }

    @Test
    void testMixedValuesDemo() {
        final float[] backup = IkGuiDemo.mixedValuesItems.clone();
        try {
            final Runnable section =
                    () -> {
                        IkGui.setNextItemOpen(true, Condition.ALWAYS);
                        IkGuiDemo.showWidgetsMixedValues();
                    };
            // The values differ, so the reference widgets show the mixed label
            final String mixed = renderedText(section);
            assertTrue(mixed.contains("{ - }"), mixed);

            Arrays.fill(IkGuiDemo.mixedValuesItems, 5.0f);
            final String same = renderedText(section);
            assertTrue(same.contains("{ 5.000 }"), same);
        } finally {
            System.arraycopy(backup, 0, IkGuiDemo.mixedValuesItems, 0, backup.length);
        }
    }
}
