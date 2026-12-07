package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

import java.util.Locale;

/**
 * How far a body gets with each move that needs more than walking, in whole grid steps and blocks,
 * as the move generator rounds a profile's numbers. A profile has one, and so does every link
 * between groups: the least a profile needs to make it. A profile makes a link when its reach
 * covers the link's. See the Navigation design doc, "Hierarchy".
 *
 * @param jump The highest ledge it jumps onto, in grid steps.
 * @param gap The most empty blocks in a row it jumps across.
 * @param safeDrop The highest drop that doesn't hurt, in grid steps; a gap lands at most this low.
 * @param maxDrop The highest drop it takes, in grid steps.
 * @param climb What it climbs, as {@link MovementProfile.Climbing#ordinal()}: 0 for nothing, 1 for
 *     climbable faces, 2 for any solid face.
 */
public record Reach(int jump, int gap, int safeDrop, int maxDrop, int climb) {

    /** Nothing beyond walking: what a walk needs. */
    public static final Reach NONE = new Reach(0, 0, 0, 0, 0);

    /** What a climbing move needs: climbable faces. */
    private static final int CLIMBABLE = MovementProfile.Climbing.CLIMBABLE.ordinal();

    /**
     * A reach without climbing.
     *
     * @param jump The highest ledge it jumps onto, in grid steps.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt, in grid steps.
     * @param maxDrop The highest drop it takes, in grid steps.
     */
    public Reach(int jump, int gap, int safeDrop, int maxDrop) {
        this(jump, gap, safeDrop, maxDrop, 0);
    }

    /**
     * Whether it climbs at all.
     *
     * @return True if it climbs climbable faces at least.
     */
    public boolean climbs() {
        return climb >= CLIMBABLE;
    }

    /**
     * A profile's reach.
     *
     * @param profile The profile.
     * @return Its reach.
     */
    public static Reach of(@NonNull MovementProfile profile) {
        return new Reach(
                steps(profile.jumpHeight()),
                profile.gap(),
                steps(profile.safeDrop()),
                steps(profile.maxDrop()),
                profile.climbing().ordinal());
    }

    /**
     * What a move needs.
     *
     * @param move The move.
     * @param fromX The x of the place it starts at.
     * @param fromZ The z of the place it starts at.
     * @param fromFeet The feet where it starts, in grid steps.
     * @return The least reach that makes it.
     */
    public static Reach of(@NonNull Move move, int fromX, int fromZ, int fromFeet) {
        return switch (move.kind()) {
            case JUMP_UP -> new Reach(move.feet() - fromFeet, 0, 0, 0);
            case GAP -> {
                final int across = Math.max(Math.abs(move.x() - fromX), Math.abs(move.z() - fromZ));
                yield new Reach(0, across - 1, fromFeet - move.feet(), 0);
            }
            case DROP -> new Reach(0, 0, 0, fromFeet - move.feet());
            case CLIMB_UP, CLIMB_DOWN, CLIMB_ON -> new Reach(0, 0, 0, 0, CLIMBABLE);
            default -> NONE;
        };
    }

    /**
     * Meters in whole grid steps, rounded down, as the move generator rounds them.
     *
     * @param meters The distance.
     * @return The steps.
     */
    static int steps(double meters) {
        return (int) Math.floor(meters * BlockShape.CELL);
    }

    /**
     * Whether this reach makes every move another needs.
     *
     * @param need The other reach.
     * @return True if each number is at least the other's.
     */
    public boolean covers(@NonNull Reach need) {
        return jump >= need.jump
                && gap >= need.gap
                && safeDrop >= need.safeDrop
                && maxDrop >= need.maxDrop
                && climb >= need.climb;
    }

    /**
     * The larger of each number.
     *
     * @param other The other reach.
     * @return A reach covering both.
     */
    public Reach max(@NonNull Reach other) {
        return new Reach(
                Math.max(jump, other.jump),
                Math.max(gap, other.gap),
                Math.max(safeDrop, other.safeDrop),
                Math.max(maxDrop, other.maxDrop),
                Math.max(climb, other.climb));
    }

    /**
     * The smaller of each number.
     *
     * @param other The other reach.
     * @return A reach both cover.
     */
    public Reach min(@NonNull Reach other) {
        return new Reach(
                Math.min(jump, other.jump),
                Math.min(gap, other.gap),
                Math.min(safeDrop, other.safeDrop),
                Math.min(maxDrop, other.maxDrop),
                Math.min(climb, other.climb));
    }

    /**
     * A profile of a size class with this reach, for building a class's links: speeds come from the
     * player's, since links keep what each move needs, not what it costs a given profile.
     *
     * @param size The class.
     * @return The profile.
     */
    MovementProfile profile(@NonNull SizeClass size) {
        final MovementProfile player = MovementProfile.PLAYER;
        return new MovementProfile(
                "reach." + size.name().toLowerCase(Locale.ROOT),
                size,
                player.walkSpeed(),
                player.sprintSpeed(),
                (double) jump / BlockShape.CELL,
                gap,
                (double) safeDrop / BlockShape.CELL,
                (double) maxDrop / BlockShape.CELL,
                player.hurtCost(),
                MovementProfile.Climbing.values()[climb],
                player.climbSpeed());
    }
}
