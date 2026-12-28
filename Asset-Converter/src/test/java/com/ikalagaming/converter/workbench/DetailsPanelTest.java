package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.enums.MouseButton;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests the details panel's controls. */
class DetailsPanelTest {
    /** The numbers edited, more than any test shows. */
    private final float[] values = new float[4];

    /** The middle of the numbers' boxes, down the screen. */
    private float y;

    /** The boxes' left and right edges. */
    private float left;

    private float right;

    @BeforeEach
    void setUp() {
        IkGui.createContext();
        final IkIO io = IkGui.getIO();
        // Don't read or write an .ini file
        io.iniFilename = null;
        io.displaySize.set(1000, 1000);
        io.mouseInsideWindow = true;
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    private void frame(int count) {
        IkGui.newFrame();
        IkGui.setNextWindowPos(0, 0);
        IkGui.setNextWindowSize(600, 200);
        IkGui.begin("Test");
        left = IkGui.getCursorScreenPosX();
        right = left + IkGui.calcItemWidth();
        y = IkGui.getCursorScreenPosY() + IkGui.getFrameHeight() / 2;
        DetailsPanel.dragNumbers("range", values, count);
        IkGui.end();
        IkGui.render();
    }

    /** Every number of a list has a box, so the last one can be dragged at the right end. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void everyNumberHasABox(int count) {
        frame(count);
        frame(count);
        final float x = right - (right - left) / count / 2;
        IkGui.getIO().addMousePosEvent(x, y);
        frame(count);
        IkGui.getIO().addMouseButtonEvent(MouseButton.LEFT, true);
        frame(count);
        IkGui.getIO().addMousePosEvent(x + 50, y);
        frame(count);
        frame(count);
        for (int i = 0; i < count - 1; ++i) {
            assertEquals(0, values[i], "Number " + i + " wasn't dragged");
        }
        assertNotEquals(0, values[count - 1], "The last number was");
    }
}
