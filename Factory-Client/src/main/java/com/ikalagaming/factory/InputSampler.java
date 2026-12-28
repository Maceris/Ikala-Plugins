package com.ikalagaming.factory;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.client.GameControls;
import com.ikalagaming.factory.client.PlacePresses;
import com.ikalagaming.factory.client.Prediction;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.Window;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.input.Controls;
import com.ikalagaming.graphics.scene.Camera;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

/**
 * Samples what the player is doing from the keys and the camera, one input for each command frame.
 * It remembers which keys were down, so there is a new one for each game. Main thread only.
 */
@RequiredArgsConstructor
final class InputSampler {

    /** Radians in a turn. */
    private static final double TURN_RADIANS = 2 * Math.PI;

    /** How many command frames apart two jump presses can be to toggle flight: about 0.3 s. */
    private static final int DOUBLE_TAP_FRAMES = 18;

    /** The session the input is for. */
    private final @NonNull ClientSession session;

    /** Whether the player has creative flight on, toggled by tapping jump twice. */
    @Getter private boolean flying;

    /** Whether jump was down when the last input was sampled, to see presses. */
    private boolean jumpWasDown;

    /** The command frame jump was last pressed on, to see double taps. */
    private long lastJumpPress = Long.MIN_VALUE / 2;

    /** Whether a throw key was down when input was last sampled, so holding throws once. */
    private boolean dropWasDown;

    /** When holding the place button places. */
    private final PlacePresses placePresses = new PlacePresses();

    /**
     * No buttons, looking where the camera looks, for frames while a menu has the keys.
     *
     * @return The input.
     */
    PlayerInput still() {
        // Flight stays as it was, so a flying player doesn't drop while in a menu
        return sampleLook(flying ? PlayerInput.FLY : 0);
    }

    /**
     * What the player is doing now: the keys held in the scene window, unless a window is taking
     * the keyboard, and where the camera looks.
     *
     * @return The input.
     */
    PlayerInput sample() {
        int buttons = 0;
        final Window window = GraphicsManager.getSceneWindow();
        if (window != null && !IkGui.getIO().wantCaptureKeyboard) {
            final Controls controls = GraphicsManager.getControls();
            buttons |= controls.isDown(GameControls.FORWARD) ? PlayerInput.FORWARD : 0;
            buttons |= controls.isDown(GameControls.BACK) ? PlayerInput.BACK : 0;
            buttons |= controls.isDown(GameControls.LEFT) ? PlayerInput.LEFT : 0;
            buttons |= controls.isDown(GameControls.RIGHT) ? PlayerInput.RIGHT : 0;
            buttons |= controls.isDown(GameControls.JUMP) ? PlayerInput.UP : 0;
            buttons |= controls.isDown(GameControls.SNEAK) ? PlayerInput.DOWN : 0;
            buttons |= controls.isDown(GameControls.SPRINT) ? PlayerInput.SPRINT : 0;
            updateFlight(controls.isDown(GameControls.JUMP));
            final boolean aiming =
                    !controls.isDown(GameControls.FREE_MOUSE) && !IkGui.getIO().wantCaptureMouse;
            final boolean place = controls.isDown(GameControls.PLACE) && aiming;
            buttons |= placePresses.press(place, nextFrame()) ? PlayerInput.PLACE : 0;
            buttons |= controls.isDown(GameControls.USE) && aiming ? PlayerInput.USE : 0;
            // Ctrl+Q holds only the throw-all binding, which outranks plain Q
            final boolean dropAll = controls.isDown(GameControls.DROP_ALL);
            final boolean drop = dropAll || controls.isDown(GameControls.DROP);
            if (drop && !dropWasDown) {
                buttons |= PlayerInput.DROP | (dropAll ? PlayerInput.DROP_ALL : 0);
            }
            dropWasDown = drop;
        }
        buttons |= flying ? PlayerInput.FLY : 0;
        return sampleLook(buttons);
    }

    /**
     * Toggle creative flight on a double tap of jump, and let go of it on landing or outside
     * creative, from the predicted state before the frame being sampled.
     *
     * @param jump Whether jump is held.
     */
    private void updateFlight(boolean jump) {
        final Prediction prediction = session.getPrediction();
        if (prediction == null) {
            return;
        }
        final long frame = prediction.getFrame() + 1;
        final boolean creative = prediction.gameMode() == GameMode.CREATIVE;
        if (jump && !jumpWasDown) {
            if (creative && frame - lastJumpPress <= DOUBLE_TAP_FRAMES) {
                flying = !flying;
                lastJumpPress = Long.MIN_VALUE / 2;
            } else {
                lastJumpPress = frame;
            }
        }
        jumpWasDown = jump;
        final Movement now = prediction.movement(prediction.getFrame());
        if (!creative || (flying && now.mode() == MoveMode.FLYING && now.onGround())) {
            flying = false;
        }
    }

    /**
     * The frame the input being sampled is for.
     *
     * @return The frame, or 0 before joining.
     */
    private long nextFrame() {
        final Prediction prediction = session.getPrediction();
        return prediction == null ? 0 : prediction.getFrame() + 1;
    }

    /**
     * An input with buttons, looking where the camera looks.
     *
     * @param buttons The buttons held.
     * @return The input.
     */
    private PlayerInput sampleLook(int buttons) {
        final Camera camera = GraphicsManager.getScene().getCamera();
        final int yaw = Angle.wrap(Math.round(camera.getRotation().y / TURN_RADIANS * Angle.TURN));
        final int pitch =
                Math.clamp(
                        Math.round(camera.getRotation().x / TURN_RADIANS * Angle.TURN),
                        -Angle.QUARTER,
                        Angle.QUARTER);
        final ClientInventory inventory = session.getInventory();
        final int slot = inventory.getShownBar() * Hotbars.SLOTS + inventory.getSelectedSlot();
        return new PlayerInput(buttons, yaw, pitch, slot);
    }
}
