package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.graphics.DebugDraw;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.scene.debug.DebugBox;

import lombok.NonNull;
import org.joml.Vector3d;

import java.util.function.Supplier;

/**
 * Outlines the block the player aims at, the one placing builds against, with the boxes of its
 * outline: its collision, or the boxes a block without collision gives. Drawn each frame from the
 * latest predicted frame. Main thread only.
 */
public final class AimOutline {

    /** The outline's color: dark, and mostly opaque. */
    private static final int COLOR = Color.rgba(20, 20, 20, 220);

    /** How far the outline stands off the block's faces, in meters, so it isn't hidden by them. */
    private static final double GAP = 0.002;

    /** One grid step of a shape's boxes, in meters. */
    private static final double GRID = 1.0 / BlockShape.CELL;

    /** The session being played, or null. */
    private final Supplier<ClientSession> session;

    /** Draws. */
    private final GraphicsContext graphics;

    /**
     * Start outlining.
     *
     * @param graphics The graphics to draw with.
     * @param session The session being played, or null between games.
     */
    public AimOutline(@NonNull GraphicsContext graphics, @NonNull Supplier<ClientSession> session) {
        this.graphics = graphics;
        this.session = session;
        graphics.addFrameTask(this::draw);
    }

    /** Draw the outline for the next frame, if a block is aimed at. */
    private void draw() {
        if (graphics.isClosed()) {
            return;
        }
        final ClientSession playing = session.get();
        if (playing == null) {
            return;
        }
        final Aim.Hit hit = playing.aimed();
        if (hit == null) {
            return;
        }
        final BlockShape shape = playing.outlineAt(hit.x(), hit.y(), hit.z());
        final DebugDraw draw = graphics.debug();
        for (int box = 0; box < shape.boxCount(); ++box) {
            draw.draw(
                    DebugBox.fromCorners(
                            new Vector3d(
                                    hit.x() + shape.get(box, BlockShape.MIN_X) * GRID - GAP,
                                    hit.y() + shape.get(box, BlockShape.MIN_Y) * GRID - GAP,
                                    hit.z() + shape.get(box, BlockShape.MIN_Z) * GRID - GAP),
                            new Vector3d(
                                    hit.x() + shape.get(box, BlockShape.MAX_X) * GRID + GAP,
                                    hit.y() + shape.get(box, BlockShape.MAX_Y) * GRID + GAP,
                                    hit.z() + shape.get(box, BlockShape.MAX_Z) * GRID + GAP),
                            COLOR));
        }
    }
}
