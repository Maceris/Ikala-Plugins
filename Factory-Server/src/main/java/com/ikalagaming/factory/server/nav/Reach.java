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
 * @param doors For a profile, whether it opens doors; for a link, whether it goes into a door,
 *     which a profile that doesn't open doors may still take while the door is open.
 * @param harm For a profile, whether it goes into harmful places at all; for a link, whether it
 *     goes into one.
 * @param fly Whether it flies; for a link, whether it is a flying move.
 * @param swim Whether it swims; for a link, whether it is a swimming move.
 * @param leap The longest leap, in blocks across; for a link, how far it leaps.
 * @param leapHeight How high a leap rises, in grid steps; for a link, the rise of the leap it was
 *     made with.
 * @param glide How far it glides across for each block it sinks, in sixteenths; for a link, the
 *     ratio it was made with.
 * @param blink How far it blinks, in whole blocks; for a link, how far the blink goes, rounded up.
 */
public record Reach(
        int jump,
        int gap,
        int safeDrop,
        int maxDrop,
        int climb,
        boolean doors,
        boolean harm,
        boolean fly,
        boolean swim,
        int leap,
        int leapHeight,
        int glide,
        int blink) {

    /** Nothing beyond walking: what a walk needs. */
    public static final Reach NONE = new Reach(0, 0, 0, 0, 0);

    /** What a climbing move needs: climbable faces. */
    private static final int CLIMBABLE = MovementProfile.Climbing.CLIMBABLE.ordinal();

    /** What a wall climb needs: any solid face. */
    private static final int ANY = MovementProfile.Climbing.ANY.ordinal();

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
     * A reach that doesn't open doors or go into harmful places.
     *
     * @param jump The highest ledge it jumps onto, in grid steps.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt, in grid steps.
     * @param maxDrop The highest drop it takes, in grid steps.
     * @param climb What it climbs, as {@link MovementProfile.Climbing#ordinal()}.
     */
    public Reach(int jump, int gap, int safeDrop, int maxDrop, int climb) {
        this(jump, gap, safeDrop, maxDrop, climb, false, false);
    }

    /**
     * A reach that doesn't fly.
     *
     * @param jump The highest ledge it jumps onto, in grid steps.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt, in grid steps.
     * @param maxDrop The highest drop it takes, in grid steps.
     * @param climb What it climbs, as {@link MovementProfile.Climbing#ordinal()}.
     * @param doors Whether it opens doors, or goes into one.
     * @param harm Whether it goes into harmful places.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less flying
    public Reach(
            int jump, int gap, int safeDrop, int maxDrop, int climb, boolean doors, boolean harm) {
        this(jump, gap, safeDrop, maxDrop, climb, doors, harm, false, false);
    }

    /**
     * A reach without special moves.
     *
     * @param jump The highest ledge it jumps onto, in grid steps.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt, in grid steps.
     * @param maxDrop The highest drop it takes, in grid steps.
     * @param climb What it climbs, as {@link MovementProfile.Climbing#ordinal()}.
     * @param doors Whether it opens doors, or goes into one.
     * @param harm Whether it goes into harmful places.
     * @param fly Whether it flies.
     * @param swim Whether it swims.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less the special moves
    public Reach(
            int jump,
            int gap,
            int safeDrop,
            int maxDrop,
            int climb,
            boolean doors,
            boolean harm,
            boolean fly,
            boolean swim) {
        this(jump, gap, safeDrop, maxDrop, climb, doors, harm, fly, swim, 0, 0, 0, 0);
    }

    /** What a flying move needs. */
    public static final Reach FLYING = new Reach(0, 0, 0, 0, 0, false, false, true, false);

    /** What a swimming move needs. */
    public static final Reach SWIMMING = new Reach(0, 0, 0, 0, 0, false, false, false, true);

    /**
     * This need, going into a place with some marks: into a door, or a harmful place.
     *
     * @param marks The place's {@link NavView#marks} bits.
     * @return The need.
     */
    public Reach entering(int marks) {
        final boolean door = (marks & NavView.MARK_DOOR) != 0;
        final boolean harmful = (marks & NavView.MARK_HARMFUL) != 0;
        if (!door && !harmful) {
            return this;
        }
        return new Reach(
                jump,
                gap,
                safeDrop,
                maxDrop,
                climb,
                doors || door,
                harm || harmful,
                fly,
                swim,
                leap,
                leapHeight,
                glide,
                blink);
    }

    /**
     * Whether this reach makes a link now: it covers the link's need, or the only thing missing is
     * opening a door that is open.
     *
     * @param need What the link needs.
     * @param marks The {@link NavView#marks} of the place the link goes into, for whether its door
     *     is closed.
     * @return True if it does.
     */
    public boolean allows(@NonNull Reach need, int marks) {
        if (covers(need)) {
            return true;
        }
        return need.doors
                && !doors
                && (marks & NavView.MARK_CLOSED) == 0
                && withDoors().covers(need);
    }

    /**
     * This reach as groups are joined with: never into harmful places, so they are groups of their
     * own and a search sees what going into them costs, even when every profile goes in.
     *
     * @return The reach.
     */
    public Reach joining() {
        return harm
                ? new Reach(
                        jump,
                        gap,
                        safeDrop,
                        maxDrop,
                        climb,
                        doors,
                        false,
                        fly,
                        swim,
                        leap,
                        leapHeight,
                        glide,
                        blink)
                : this;
    }

    /**
     * This reach, opening doors.
     *
     * @return The reach.
     */
    private Reach withDoors() {
        return new Reach(
                jump,
                gap,
                safeDrop,
                maxDrop,
                climb,
                true,
                harm,
                fly,
                swim,
                leap,
                leapHeight,
                glide,
                blink);
    }

    /**
     * Which leaves it moves in.
     *
     * @return {@link NavView#AIR_LEAVES} and {@link NavView#WATER_LEAVES} bits.
     */
    public int leaves() {
        return (fly ? NavView.AIR_LEAVES : 0) | (swim ? NavView.WATER_LEAVES : 0);
    }

    /**
     * Whether it climbs: ladders, or any surface.
     *
     * @return True if it does.
     */
    public boolean climbs() {
        return climb >= CLIMBABLE;
    }

    /**
     * Whether it climbs any solid wall.
     *
     * @return True if it does.
     */
    public boolean clings() {
        return climb >= ANY;
    }

    /**
     * A profile's reach.
     *
     * @param profile The profile.
     * @return Its reach.
     */
    public static Reach of(@NonNull MovementProfile profile) {
        final MovementProfile.Specials specials = profile.specials();
        return new Reach(
                steps(profile.jumpHeight()),
                profile.gap(),
                steps(profile.safeDrop()),
                steps(profile.maxDrop()),
                profile.climbing().ordinal(),
                profile.opensDoors(),
                profile.harmful() != MovementProfile.Harmful.REFUSE,
                profile.flies(),
                profile.swims(),
                specials.leap(),
                specials.leaps() ? steps(specials.leapHeight()) : 0,
                (int) Math.floor(specials.glideRatio() * BlockShape.CELL),
                // A teleport with a cooldown is never planned with
                specials.blinks() ? (int) Math.floor(specials.teleport()) : 0);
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
            case WALL_UP, WALL_DOWN -> new Reach(0, 0, 0, 0, ANY);
            case TAKE_OFF, FLY, LAND -> FLYING;
            case SWIM_IN, SWIM, SWIM_OUT -> SWIMMING;
            case LEAP -> special(across(move, fromX, fromZ), move.special(), 0, 0);
            case GLIDE -> special(0, 0, move.special(), 0);
            case BLINK -> special(0, 0, 0, move.special());
            default -> NONE;
        };
    }

    /**
     * How many blocks across a move goes, along the farther of x and z.
     *
     * @param move The move.
     * @param fromX The x it starts at.
     * @param fromZ The z it starts at.
     * @return The blocks.
     */
    private static int across(Move move, int fromX, int fromZ) {
        return Math.max(Math.abs(move.x() - fromX), Math.abs(move.z() - fromZ));
    }

    /**
     * What a special move needs, and nothing else.
     *
     * @param leap How far it leaps, in blocks.
     * @param leapHeight How high the leap rises, in grid steps.
     * @param glide The glide ratio, in sixteenths.
     * @param blink How far it blinks, in blocks.
     * @return The need.
     */
    private static Reach special(int leap, int leapHeight, int glide, int blink) {
        return new Reach(
                0, 0, 0, 0, 0, false, false, false, false, leap, leapHeight, glide, blink);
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
                && climb >= need.climb
                && (doors || !need.doors)
                && (harm || !need.harm)
                && (fly || !need.fly)
                && (swim || !need.swim)
                && leap >= need.leap
                && leapHeight >= need.leapHeight
                && glide >= need.glide
                && blink >= need.blink;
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
                Math.max(climb, other.climb),
                doors || other.doors,
                harm || other.harm,
                fly || other.fly,
                swim || other.swim,
                Math.max(leap, other.leap),
                Math.max(leapHeight, other.leapHeight),
                Math.max(glide, other.glide),
                Math.max(blink, other.blink));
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
                Math.min(climb, other.climb),
                doors && other.doors,
                harm && other.harm,
                fly && other.fly,
                swim && other.swim,
                Math.min(leap, other.leap),
                Math.min(leapHeight, other.leapHeight),
                Math.min(glide, other.glide),
                Math.min(blink, other.blink));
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
                player.climbSpeed(),
                doors,
                harm ? MovementProfile.Harmful.AVOID : MovementProfile.Harmful.REFUSE,
                MovementProfile.HARMFUL_COST,
                // Flying and swimming are costed at walking speed, so links compare by distance
                fly ? player.walkSpeed() : 0,
                swim ? player.walkSpeed() : 0,
                true,
                new MovementProfile.Specials(
                        leap,
                        (double) leapHeight / BlockShape.CELL,
                        // Glides too, at walking speed, sinking as the ratio says
                        glide > 0 ? player.walkSpeed() : 0,
                        glide > 0 ? player.walkSpeed() * BlockShape.CELL / glide : 0,
                        blink,
                        // A blink costs what walking its length would
                        blink > 0 ? blink / player.walkSpeed() : 0,
                        0));
    }
}
