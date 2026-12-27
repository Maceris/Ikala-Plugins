package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.content.Units;

import lombok.NonNull;

/**
 * A square meter of ground.
 *
 * @param x Its left edge, in meters.
 * @param y Its top edge, in meters.
 */
public record Cell(int x, int y) implements Comparable<Cell> {

    /**
     * The cell a place is in.
     *
     * @param point The place.
     * @return The cell. A place on the line between two is in the right or lower one.
     */
    public static Cell at(@NonNull Point point) {
        return new Cell(
                Math.floorDiv(point.x(), Units.THOUSAND), Math.floorDiv(point.y(), Units.THOUSAND));
    }

    @Override
    public int compareTo(@NonNull Cell other) {
        return y == other.y ? Integer.compare(x, other.x) : Integer.compare(y, other.y);
    }
}
