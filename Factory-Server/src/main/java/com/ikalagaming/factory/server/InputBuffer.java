package com.ikalagaming.factory.server;

import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.sim.PlayerInput;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One player's inputs waiting for the frames they are for. Tick thread only.
 *
 * <ul>
 *   <li>Inputs for frames already run are dropped: the frame used something else. A click in one
 *       isn't, since the player saw it happen: it is kept for {@link #duePresses}. So is a click in
 *       an input that another one for the same frame replaces, as when the client's frame clock
 *       goes back after a hitch.
 *   <li>Inputs more than {@value #MAX_AHEAD} frames ahead are dropped too, so a client running fast
 *       gains nothing: each frame still uses one input.
 *   <li>A frame with no input repeats the last one used, and counts as a miss once inputs have
 *       started arriving.
 * </ul>
 */
final class InputBuffer {

    /** How far ahead of the next frame an input may be. */
    static final int MAX_AHEAD = PlayerInputs.MAX_FRAMES;

    /** How long after its frame ran an input's clicks still count, in frames: about a second. */
    static final int MAX_LATE = PlayerInputs.MAX_FRAMES;

    /** Slots; a power of two that holds every frame from the oldest late one to the last ahead. */
    private static final int CAPACITY = 128;

    /** No frame. */
    private static final long EMPTY = Long.MIN_VALUE;

    /**
     * A click whose input wasn't used on its frame.
     *
     * @param frame The frame it was for.
     * @param input The input it was in, with where the player looked, what they had selected and
     *     only the clicks that never happened.
     */
    record Press(long frame, @NonNull PlayerInput input) {}

    /** The frame each slot holds an input for, or {@link #EMPTY}. */
    private final long[] frames = new long[CAPACITY];

    /** The inputs, by slot: what the frame used once it has run. */
    private final PlayerInput[] inputs = new PlayerInput[CAPACITY];

    /** Whether each slot's input came from the client, rather than repeating the one before. */
    private final boolean[] arrived = new boolean[CAPACITY];

    /** Clicks waiting to happen, by the slot of their frame; null for none. */
    private final Press[] presses = new Press[CAPACITY];

    /** How many clicks are waiting. */
    private int waiting;

    /** The input the last frame used. */
    private PlayerInput last = PlayerInput.NONE;

    /** Whether any input has arrived yet. */
    private boolean started;

    /** Frames that had no input, since inputs started. */
    private long misses;

    /** An empty buffer. */
    InputBuffer() {
        Arrays.fill(frames, EMPTY);
    }

    /**
     * Take an input from the client.
     *
     * @param next The frame the server runs next.
     * @param frame The frame the input is for.
     * @param input The input, already sanitized.
     * @return True if it was kept, false if it was too late or too far ahead. The clicks in a late
     *     one are kept even so.
     */
    boolean offer(long next, long frame, @NonNull PlayerInput input) {
        if (frame < next - MAX_LATE || frame >= next + MAX_AHEAD) {
            return false;
        }
        final int slot = slot(frame);
        if (frame < next) {
            // The client sends its inputs again until they are answered, so most of these were used
            if (frames[slot] == frame && !arrived[slot]) {
                arrived[slot] = true;
                keepPresses(frame, input, inputs[slot]);
            }
            return false;
        }
        if (frames[slot] == frame && !input.equals(inputs[slot])) {
            keepPresses(frame, inputs[slot], input);
        }
        frames[slot] = frame;
        inputs[slot] = input;
        arrived[slot] = true;
        started = true;
        return true;
    }

    /**
     * Keep the clicks in an input its frame doesn't use. Holding use counts as one where the frame
     * doesn't hold it, since a quick click may be over by the next.
     *
     * @param frame The frame.
     * @param unused The input that isn't used.
     * @param used The input that is.
     */
    private void keepPresses(long frame, PlayerInput unused, PlayerInput used) {
        final int clicks =
                unused.buttons()
                        & (PlayerInput.PRESSES
                                | (used.held(PlayerInput.USE) ? 0 : PlayerInput.USE));
        final int slot = slot(frame);
        if (clicks == 0 || (presses[slot] != null && presses[slot].frame() == frame)) {
            return;
        }
        if (presses[slot] == null) {
            ++waiting;
        }
        // Sneaking changes what placing does
        final int buttons = clicks | (unused.buttons() & PlayerInput.DOWN);
        presses[slot] =
                new Press(
                        frame,
                        new PlayerInput(buttons, unused.yaw(), unused.pitch(), unused.slot()));
    }

    /**
     * The clicks that should happen in a frame besides its own input's: those for it or for frames
     * before it, whose inputs came too late or were replaced. Each is returned once.
     *
     * @param frame The frame being run.
     * @return The clicks, oldest first; usually none.
     */
    List<Press> duePresses(long frame) {
        if (waiting == 0) {
            return List.of();
        }
        final List<Press> due = new ArrayList<>(waiting);
        for (long f = frame - MAX_LATE; f <= frame; ++f) {
            final int slot = slot(f);
            if (presses[slot] != null && presses[slot].frame() == f) {
                due.add(presses[slot]);
                presses[slot] = null;
                --waiting;
            }
        }
        return due;
    }

    /**
     * The input for a frame that is about to run.
     *
     * @param frame The frame.
     * @return Its input, or the last input used if none arrived in time.
     */
    PlayerInput take(long frame) {
        final int slot = slot(frame);
        if (frames[slot] == frame) {
            last = inputs[slot];
        } else {
            if (started) {
                ++misses;
            }
            // Held buttons carry on, but a press happens only in the frame it was sent for
            last = last.withoutPresses();
            frames[slot] = frame;
            inputs[slot] = last;
            arrived[slot] = false;
        }
        return last;
    }

    /**
     * How many inputs are waiting for frames after one.
     *
     * @param after The frame.
     * @return The count.
     */
    int buffered(long after) {
        int count = 0;
        for (long frame = after + 1; frame <= after + MAX_AHEAD; ++frame) {
            if (frames[slot(frame)] == frame) {
                ++count;
            }
        }
        return count;
    }

    /**
     * How many frames ran without an input, since inputs started arriving.
     *
     * @return The count.
     */
    long misses() {
        return misses;
    }

    /**
     * The slot for a frame.
     *
     * @param frame The frame.
     * @return The slot.
     */
    private static int slot(long frame) {
        return (int) (frame & (CAPACITY - 1));
    }
}
