package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.BackendFlags;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for navigating with a gamepad. Headless. */
class IkGuiGamepadTest extends IkGuiHeadless {
    /** How long to hold activate to type into an item, and then some, in milliseconds. */
    private static final long HOLD_TO_TYPE = 700;

    private final float[] value = {0.5f};
    private boolean menuOpen;
    private int pressed;
    private int sliderID;

    @BeforeEach
    void setUp() {
        context.io.configInputTrickleEventQueue = false;
        context.io.configFlags |= ConfigFlags.NAV_ENABLE_GAMEPAD;
        context.io.backendFlags |= BackendFlags.HAS_GAMEPAD;
    }

    /** A window with a slider that has a context menu, a button, and enough below to scroll. */
    private void ui() {
        IkGui.setNextWindowPos(100, 100, Condition.ONCE);
        IkGui.setNextWindowSize(300, 200, Condition.ONCE);
        IkGui.begin("Host");
        IkGui.sliderFloat("Slider", value, 0, 1);
        sliderID = context.lastItemData.id;
        menuOpen = IkGui.beginPopupContextItem("Context");
        if (menuOpen) {
            IkGui.selectable("Choice");
            IkGui.endPopup();
        }
        if (IkGui.button("Button")) {
            ++pressed;
        }
        IkGui.dummy(10, 2000);
        IkGui.end();
    }

    private void hold(Key key, long milliseconds) {
        context.io.addKeyEvent(key, true);
        for (long time = 0; time < milliseconds; time += FRAME_TIME) {
            frame(this::ui);
        }
    }

    private void release(Key key) {
        context.io.addKeyEvent(key, false);
        frame(this::ui);
    }

    private Window host() {
        final Window window = IkGuiInternal.findWindowByName("Host");
        assertNotNull(window);
        return window;
    }

    /** Put the navigation cursor on the slider. */
    private void focusSlider() {
        frames(3, this::ui);
        press(Key.GAMEPAD_DPAD_DOWN, this::ui);
        press(Key.GAMEPAD_DPAD_UP, this::ui);
        assertEquals(sliderID, context.navID);
    }

    @Test
    void testTopFaceButtonOpensTheContextMenu() {
        focusSlider();
        press(Key.GAMEPAD_FACE_UP, this::ui);
        frame(this::ui);
        assertTrue(menuOpen);
        assertEquals(0, context.tempInputID);
    }

    @Test
    void testHoldingActivateStartsTyping() {
        focusSlider();
        hold(Key.GAMEPAD_FACE_DOWN, HOLD_TO_TYPE / 2);
        assertEquals(0, context.tempInputID);
        hold(Key.GAMEPAD_FACE_DOWN, HOLD_TO_TYPE);
        assertEquals(sliderID, context.tempInputID);
        release(Key.GAMEPAD_FACE_DOWN);
    }

    @Test
    void testHoldingActivatePressesAButtonOnce() {
        focusSlider();
        press(Key.GAMEPAD_DPAD_DOWN, this::ui);
        assertNotEquals(sliderID, context.navID);
        hold(Key.GAMEPAD_FACE_DOWN, HOLD_TO_TYPE * 2);
        release(Key.GAMEPAD_FACE_DOWN);
        frames(3, this::ui);
        assertEquals(1, pressed);
    }

    @Test
    void testStickScrollsByHowFarItIsPushed() {
        focusSlider();
        context.io.addKeyAnalogEvent(Key.GAMEPAD_LSTICK_DOWN, true, 0.5f);
        frames(10, this::ui);
        final float half = host().scrollPosition.y;
        assertTrue(half > 0);
        context.io.addKeyAnalogEvent(Key.GAMEPAD_LSTICK_DOWN, true, 1.0f);
        frames(10, this::ui);
        final float full = host().scrollPosition.y - half;
        assertTrue(full > half * 1.5f, full + " after " + half);
        context.io.addKeyAnalogEvent(Key.GAMEPAD_LSTICK_DOWN, false, 0.0f);
        frame(this::ui);
        final float stopped = host().scrollPosition.y;
        frames(3, this::ui);
        assertEquals(stopped, host().scrollPosition.y, 0.001f);
    }

    @Test
    void testStickMovesTheWindowWhileSwitching() {
        focusSlider();
        final float startX = host().position.x;
        final float startY = host().position.y;
        hold(Key.GAMEPAD_FACE_LEFT, 500);
        assertNotNull(context.navWindowingTarget);
        context.io.addKeyAnalogEvent(Key.GAMEPAD_LSTICK_RIGHT, true, 1.0f);
        frames(10, this::ui);
        assertTrue(host().position.x > startX + 50, "Moved to " + host().position.x);
        assertEquals(startY, host().position.y, 0.001f);
        assertFalse(host().scrollPosition.y > 0);
    }
}
