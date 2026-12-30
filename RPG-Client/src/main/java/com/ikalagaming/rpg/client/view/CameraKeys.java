package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.input.Controls;
import com.ikalagaming.graphics.input.InputAction;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.scene.MapCamera;

import lombok.NonNull;

import java.util.function.IntConsumer;

/** Moves the camera with keys and the mouse, all of which players can change. */
final class CameraKeys {

    private static final String FORWARD = "rpg:camera_forward";
    private static final String BACK = "rpg:camera_back";
    private static final String LEFT = "rpg:camera_left";
    private static final String RIGHT = "rpg:camera_right";
    private static final String TURN_LEFT = "rpg:camera_turn_left";
    private static final String TURN_RIGHT = "rpg:camera_turn_right";
    private static final String DRAG = "rpg:camera_drag";
    private static final String CLOSER = "rpg:camera_closer";
    private static final String FURTHER = "rpg:camera_further";
    private static final String DOWN = "rpg:camera_down";
    private static final String FOLLOW = "rpg:camera_follow";

    /** How far it turns for each pixel the mouse moves, in degrees. */
    private static final double MOUSE_TURN = 0.3;

    /** How far it turns with keys, in degrees a second. */
    private static final double KEY_TURN = 110;

    /** How many steps it zooms with keys in a second. The wheel does one with each notch. */
    private static final double KEY_ZOOM = 8;

    /**
     * Let players use and change the keys.
     *
     * @param graphics The plugin's graphics.
     */
    static void register(@NonNull GraphicsContext graphics) {
        register(graphics, FORWARD, "w", "arrow_up");
        register(graphics, BACK, "s", "arrow_down");
        register(graphics, LEFT, "a", "arrow_left");
        register(graphics, RIGHT, "d", "arrow_right");
        register(graphics, TURN_LEFT, "q", "end");
        register(graphics, TURN_RIGHT, "e", "delete");
        register(graphics, DRAG, "mouse_middle", KeyBinding.NONE_TEXT);
        register(graphics, CLOSER, KeyBinding.WHEEL_UP_TEXT, "page_up");
        register(graphics, FURTHER, KeyBinding.WHEEL_DOWN_TEXT, "page_down");
        register(graphics, FOLLOW, "home", KeyBinding.NONE_TEXT);
        register(graphics, DOWN, "o", KeyBinding.NONE_TEXT);
    }

    private static void register(
            @NonNull GraphicsContext graphics,
            @NonNull String id,
            @NonNull String key,
            @NonNull String second) {
        graphics.registerAction(
                new InputAction(
                        id,
                        ClientStrings.format("KEYS_CAMERA"),
                        ClientStrings.format(id.substring(id.indexOf(':') + 1)),
                        KeyBinding.parse(key),
                        KeyBinding.parse(second)));
    }

    /**
     * Do what the player holds down. What is meant for a window or a text box isn't for the camera.
     *
     * @param camera The camera.
     * @param seconds How long it has been.
     */
    static void apply(@NonNull MapCamera camera, float seconds) {
        final Controls keys = GraphicsManager.getControls();
        final IkIO io = IkGui.getIO();
        if (!io.wantCaptureKeyboard) {
            camera.move(way(keys, RIGHT, LEFT), way(keys, FORWARD, BACK), seconds);
            camera.turn(way(keys, TURN_RIGHT, TURN_LEFT) * KEY_TURN * seconds, 0);
            camera.zoom((zooming(keys, CLOSER) - zooming(keys, FURTHER)) * KEY_ZOOM * seconds);
        }
        if (!io.wantCaptureMouse) {
            if (keys.isDown(DRAG)) {
                camera.turn(io.mouseDelta.x * MOUSE_TURN, io.mouseDelta.y * MOUSE_TURN);
            }
        }
    }

    /**
     * Do what was pressed since the keys were read last, which can be more often than there are
     * frames.
     *
     * @param camera The camera.
     * @param turned Told how many notches the wheel was turned if that is for something else than
     *     zooming, or null.
     */
    static void poll(@NonNull MapCamera camera, IntConsumer turned) {
        final Controls keys = GraphicsManager.getControls();
        final IkIO io = IkGui.getIO();
        if (!io.wantCaptureKeyboard && keys.wasPressed(FOLLOW)) {
            camera.follow();
        }
        if (!io.wantCaptureKeyboard && keys.wasPressed(DOWN)) {
            camera.toggleDown();
        }
        if (turned != null) {
            turned.accept(notches(keys, CLOSER) - notches(keys, FURTHER));
        } else if (!io.wantCaptureMouse) {
            camera.zoom(notches(keys, CLOSER) - notches(keys, FURTHER));
        }
    }

    /** Whether a key is held for it, rather than the wheel turned. */
    private static int zooming(@NonNull Controls keys, @NonNull String id) {
        return keys.isDown(id) && keys.heldBinding(id).wheel() == 0 ? 1 : 0;
    }

    /** Whether the wheel was turned for it. */
    private static int notches(@NonNull Controls keys, @NonNull String id) {
        return keys.wasPressed(id) && keys.heldBinding(id).wheel() != 0 ? 1 : 0;
    }

    private static double way(@NonNull Controls keys, @NonNull String one, @NonNull String other) {
        return (keys.isDown(one) ? 1 : 0) - (keys.isDown(other) ? 1 : 0);
    }

    private CameraKeys() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
