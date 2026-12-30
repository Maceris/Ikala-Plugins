package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.client.play.Goal;
import com.ikalagaming.rpg.client.play.Handling;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.List;

/**
 * What the mouse carries from one window to another, or between them and the map. Windows say where
 * they are and what can be dropped on them each time they are drawn.
 */
@RequiredArgsConstructor
final class Carrying {

    private final Pointing pointing;
    private final Belongings belongings;
    private final Handling handling;

    /** What covers the map. */
    private List<Area> covers = new ArrayList<>();

    /** The same as it is being drawn. */
    private List<Area> nextCovers = new ArrayList<>();

    /** Where things can be dropped, the last of those over each other in front. */
    private List<Area> goals = new ArrayList<>();

    /** The same as it is being drawn. */
    private List<Area> nextGoals = new ArrayList<>();

    /** What was pressed in a window and may be dragged, or null. */
    private ThingId pressed;

    /** What is dragged from a window. */
    private List<ThingId> things = List.of();

    /** A part of the screen, and what dropping something there means, or null for nothing. */
    private record Area(float left, float top, float right, float bottom, Goal goal) {
        private boolean has(@NonNull Vector2f at) {
            return at.x >= left && at.x < right && at.y >= top && at.y < bottom;
        }
    }

    /** Take what the windows said since the last time for how it is now. */
    void begin() {
        final List<Area> oldCovers = covers;
        covers = nextCovers;
        nextCovers = oldCovers;
        nextCovers.clear();
        final List<Area> oldGoals = goals;
        goals = nextGoals;
        nextGoals = oldGoals;
        nextGoals.clear();
        if (pressed != null && !IkGui.isMouseDown(MouseButton.LEFT)) {
            pressed = null;
        }
        if (pressed != null && IkGui.isMouseDragging(MouseButton.LEFT)) {
            things = belongings.dragged(pressed);
            pressed = null;
            // The map only shows what whoever is played would do
            if (things.size() == 1 && isAtHand(things.getFirst())) {
                pointing.drag(things.getFirst());
            }
        }
    }

    private boolean isAtHand(@NonNull ThingId thing) {
        final Moment now = pointing.getNow();
        return now.world().carrier(thing).map(owner -> owner.equals(now.self())).orElse(true);
    }

    /**
     * Drop what is dragged on the map, unless {@link Pointing} does that.
     *
     * @param then Whether to do it after what characters do already.
     */
    void dropOnMap(boolean then) {
        if (things.size() == 1 && !isAtHand(things.getFirst())) {
            pointing.dropOf(things.getFirst(), then);
        }
        stop();
    }

    /** Say that the window that is drawn covers the map. */
    void cover() {
        final Vector2f at = IkGui.getWindowPos();
        final Vector2f size = IkGui.getWindowSize();
        nextCovers.add(new Area(at.x, at.y, at.x + size.x, at.y + size.y, null));
    }

    /**
     * Say that something can be dropped somewhere.
     *
     * @param left The left edge.
     * @param top The top.
     * @param right The right edge.
     * @param bottom The bottom.
     * @param goal What it means.
     */
    void accept(float left, float top, float right, float bottom, @NonNull Goal goal) {
        nextGoals.add(new Area(left, top, right, bottom, goal));
    }

    /**
     * Say that a thing in a window was pressed.
     *
     * @param thing The thing.
     */
    void press(@NonNull ThingId thing) {
        pressed = thing;
    }

    /**
     * Whether something is dragged from a window.
     *
     * @return True if so.
     */
    boolean isDragging() {
        return !things.isEmpty();
    }

    /** Stop dragging. */
    void stop() {
        pressed = null;
        things = List.of();
    }

    /**
     * Whether the mouse is over a window, even while something is dragged.
     *
     * @return True if so.
     */
    boolean isOverWindow() {
        final Vector2f mouse = IkGui.getIO().mousePosition;
        return covers.stream().anyMatch(area -> area.has(mouse));
    }

    /**
     * Drop what is dragged on what is under the mouse.
     *
     * @param now What the player knows.
     * @param fromMap What is dragged from the map, or null.
     * @param then Whether to do it after what characters do already.
     */
    void drop(@NonNull Moment now, ThingId fromMap, boolean then) {
        final Goal goal = goal();
        final List<ThingId> all = things.isEmpty() && fromMap != null ? List.of(fromMap) : things;
        if (goal != null && handling.move(now, all, goal, then) > 0) {
            belongings.clear();
        }
        stop();
    }

    /** Whether a thing is over whoever has it, which neither does anything nor is wrong. */
    private static boolean isWithOwner(
            @NonNull Moment now, @NonNull ThingId thing, @NonNull Goal goal) {
        return goal.where() == Goal.Where.CREATURE
                && now.world().carrier(thing).filter(goal.of()::equals).isPresent();
    }

    private Goal goal() {
        final Vector2f mouse = IkGui.getIO().mousePosition;
        return goals.reversed().stream()
                .filter(area -> area.has(mouse))
                .map(Area::goal)
                .findFirst()
                .orElse(null);
    }

    /**
     * Show what is dragged next to the mouse, and where it would go.
     *
     * @param now What the player knows.
     * @param fromMap What is dragged from the map, or null.
     * @param grid Draws items.
     */
    void draw(@NonNull Moment now, ThingId fromMap, @NonNull ItemGrid grid) {
        final List<ThingId> all = things.isEmpty() && fromMap != null ? List.of(fromMap) : things;
        if (all.isEmpty() || !IkGui.isMousePosValid()) {
            return;
        }
        final Vector2f mouse = IkGui.getIO().mousePosition;
        final DrawList on = IkGui.getForegroundDrawList();
        final Goal goal = goal();
        if (goal != null && !isWithOwner(now, all.getFirst(), goal)) {
            final Handling.Task task = Handling.task(now, all.getFirst(), goal);
            final int color = task != null && task.reason() == null ? Tints.PLAIN : Tints.BAD;
            goals.reversed().stream()
                    .filter(area -> area.has(mouse))
                    .findFirst()
                    .ifPresent(
                            area ->
                                    on.addRect(
                                            area.left(),
                                            area.top(),
                                            area.right(),
                                            area.bottom(),
                                            color,
                                            4));
        }
        if (!things.isEmpty() && isOverWindow()) {
            grid.item(on, all.getFirst(), mouse.x - ItemGrid.SLOT / 2, mouse.y - ItemGrid.SLOT / 2);
            if (all.size() > 1) {
                on.addText(
                        IkGui.getFontSize(),
                        mouse.x + ItemGrid.SLOT / 2 + 4,
                        mouse.y,
                        Tints.PLAIN,
                        "x" + all.size());
            }
        }
    }
}
