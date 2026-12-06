package com.ikalagaming.factory.world;

import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.NonNull;

import java.util.HashSet;
import java.util.Set;

/**
 * The rules for where a player's placed block goes, the same on the server and on clients, which
 * predict it. See the Block States design doc, "Placing and Breaking". Immutable.
 */
public final class Placing {

    /**
     * The fewest command frames between one place and the next, about 0.2 s: holding the button
     * places again this often, and the server refuses anything faster.
     */
    public static final int REPEAT_FRAMES = (int) Frames.ofMillis(200);

    /** The tag of blocks a placed block takes the place of, like a tuft of grass. */
    public static final String REPLACEABLE_TAG = "replaceable";

    /** The blocks at positions, by full name. */
    @FunctionalInterface
    public interface BlockNames {
        /**
         * The block at a position.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The block's full name, or null where the blocks aren't known.
         */
        String name(int x, int y, int z);
    }

    /**
     * Where a block goes.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     */
    public record Target(int x, int y, int z) {}

    /** Blocks that can be placed: those with an item of the same name. */
    private final Set<String> placeable;

    /** Blocks a placed block takes the place of, besides air. */
    private final Set<String> replaceable;

    /**
     * Rules from lists of blocks.
     *
     * @param placeable The blocks that can be placed, each from the item of its name.
     * @param replaceable The blocks a placed block may take the place of; air always is.
     */
    public Placing(@NonNull Set<String> placeable, @NonNull Set<String> replaceable) {
        this.placeable = Set.copyOf(placeable);
        this.replaceable = Set.copyOf(replaceable);
    }

    /**
     * The rules for loaded definitions: every block with an item of its name can be placed, and
     * fluids and blocks tagged {@value #REPLACEABLE_TAG} are replaced.
     *
     * @param registries The definitions.
     * @return The rules.
     */
    public static Placing of(@NonNull Registries registries) {
        final Set<String> placeable = new HashSet<>();
        final Set<String> replaceable = new HashSet<>();
        final var blocks = registries.getBlockRegistry();
        final var items = registries.getItemRegistry();
        for (String name : blocks.getNames()) {
            if (items.containsKey(name)) {
                placeable.add(name);
            }
            final BlockDefinition definition = blocks.find(name).orElseThrow();
            if (definition.medium() == Medium.FLUID
                    || blocks.blockHasTag(definition, REPLACEABLE_TAG)) {
                replaceable.add(name);
            }
        }
        return new Placing(placeable, replaceable);
    }

    /**
     * Whether an item places a block, the block of its own name.
     *
     * @param item The item's full name.
     * @return True if it does.
     */
    public boolean placeable(@NonNull String item) {
        return placeable.contains(item);
    }

    /**
     * Whether a placed block takes the place of a block.
     *
     * @param block The block's full name.
     * @return True for air, fluids and blocks tagged {@value #REPLACEABLE_TAG}.
     */
    public boolean replaceable(@NonNull String block) {
        return World.AIR_NAME.equals(block) || replaceable.contains(block);
    }

    /**
     * Where a block placed on an aimed face goes: into the aimed cell if what is there is
     * replaceable, otherwise into the cell beside the face, if that one is.
     *
     * @param hit What is aimed at.
     * @param blocks The blocks.
     * @return Where it goes, or null if nowhere.
     */
    public Target target(@NonNull Aim.Hit hit, @NonNull BlockNames blocks) {
        final String aimed = blocks.name(hit.x(), hit.y(), hit.z());
        if (aimed == null) {
            return null;
        }
        if (replaceable(aimed)) {
            return new Target(hit.x(), hit.y(), hit.z());
        }
        final String beside = blocks.name(hit.besideX(), hit.besideY(), hit.besideZ());
        return beside != null && replaceable(beside)
                ? new Target(hit.besideX(), hit.besideY(), hit.besideZ())
                : null;
    }

    /**
     * Whether a block's shape at a position would overlap a player's box. Touching isn't
     * overlapping, so a block can go right under a player's feet.
     *
     * @param shape The block's shape.
     * @param target Where it goes.
     * @param player Where the player is.
     * @return True if any of its boxes overlaps the player.
     */
    public static boolean overlaps(
            @NonNull BlockShape shape, @NonNull Target target, @NonNull Movement player) {
        final long minX = player.x() - PlayerSimulation.HALF_WIDTH;
        final long maxX = player.x() + PlayerSimulation.HALF_WIDTH;
        final long minY = player.y();
        final long maxY = player.y() + PlayerSimulation.HEIGHT;
        final long minZ = player.z() - PlayerSimulation.HALF_WIDTH;
        final long maxZ = player.z() + PlayerSimulation.HALF_WIDTH;
        final long cellX = (long) target.x() << Fixed.SHIFT;
        final long cellY = (long) target.y() << Fixed.SHIFT;
        final long cellZ = (long) target.z() << Fixed.SHIFT;
        for (int box = 0; box < shape.boxCount(); ++box) {
            if (cellX + shape.get(box, BlockShape.MIN_X) * Fixed.GRID < maxX
                    && cellX + shape.get(box, BlockShape.MAX_X) * Fixed.GRID > minX
                    && cellY + shape.get(box, BlockShape.MIN_Y) * Fixed.GRID < maxY
                    && cellY + shape.get(box, BlockShape.MAX_Y) * Fixed.GRID > minY
                    && cellZ + shape.get(box, BlockShape.MIN_Z) * Fixed.GRID < maxZ
                    && cellZ + shape.get(box, BlockShape.MAX_Z) * Fixed.GRID > minZ) {
                return true;
            }
        }
        return false;
    }
}
