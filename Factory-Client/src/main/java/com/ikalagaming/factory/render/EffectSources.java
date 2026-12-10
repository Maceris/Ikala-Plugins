package com.ikalagaming.factory.render;

import com.ikalagaming.factory.render.looks.BlockLook;
import com.ikalagaming.factory.sim.Orientation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * The lights and particle effects of the blocks in loaded chunks whose looks give them, like fire:
 * where each is in the world, which are nearest a place, and how a light flickers. Knows nothing of
 * graphics, so {@link BlockEffects} can keep only the nearest drawn. Not thread safe.
 */
public final class EffectSources {

    /** Sixteenths in a meter, the unit of places in a cell. */
    private static final double SIXTEENTHS = 16;

    /** The middle of a cell, in sixteenths. */
    private static final double MIDDLE = 8;

    /** The flicker's waves, in cycles a second: slow sway, quicker licks, fast crackle. */
    private static final double[] FLICKER_RATES = {1.7, 4.3, 9.1};

    /** How much of the flicker each wave makes up; they add to 1. */
    private static final double[] FLICKER_WEIGHTS = {0.5, 0.3, 0.2};

    /** Spreads one source's seed into each wave's phase. */
    private static final long[] PHASE_MIXES = {
        0x9E3779B97F4A7C15L, 0xC2B2AE3D27D4EB4FL, 0x165667B19E3779F9L
    };

    /** What blocks look like and how they are turned. */
    public interface Looks {
        /**
         * A block's look, if it gives off light or shows effects.
         *
         * @param block The block, with its state.
         * @return The look, or null if it has neither.
         */
        BlockLook look(@NonNull Block block);

        /**
         * How a block's state turns it.
         *
         * @param block The block, with its state.
         * @return The orientation.
         */
        Orientation orientation(@NonNull Block block);

        /**
         * The form a block's state takes, which may have a light and effects of its own.
         *
         * @param block The block, with its state.
         * @return The form's name, or null for a block without forms.
         */
        default String form(@NonNull Block block) {
            return null;
        }
    }

    /**
     * One light or effect of one block.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param light The light, or null for an effect.
     * @param effect The effect, or null for a light.
     * @param worldX Where it is in the world, x.
     * @param worldY Where it is in the world, y.
     * @param worldZ Where it is in the world, z.
     */
    public record Source(
            long x,
            long y,
            long z,
            BlockLook.Light light,
            BlockLook.Effect effect,
            double worldX,
            double worldY,
            double worldZ) {

        /**
         * The square of the distance to a place.
         *
         * @param px The place's x.
         * @param py The place's y.
         * @param pz The place's z.
         * @return The squared distance.
         */
        public double distanceSquared(double px, double py, double pz) {
            final double dx = worldX - px;
            final double dy = worldY - py;
            final double dz = worldZ - pz;
            return dx * dx + dy * dy + dz * dz;
        }

        /**
         * A number to tell its flicker from its neighbors'.
         *
         * @return The seed, from its block's position.
         */
        public long seed() {
            return x * 0x632BE59BD9B4E019L ^ y * 0x85157AF5L ^ z * 0x9E3779B97F4A7C15L;
        }
    }

    /** The blocks' looks. */
    private final Looks looks;

    /** The sources in each chunk that has any. */
    private final Map<ChunkPos, List<Source>> chunks = new HashMap<>();

    /**
     * Sources from blocks' looks.
     *
     * @param looks What blocks look like.
     */
    public EffectSources(@NonNull Looks looks) {
        this.looks = looks;
    }

    /**
     * Find a chunk's sources, replacing any it had. Chunks without a block whose look gives off
     * light or shows effects are passed over without looking at their cells.
     *
     * @param pos Where it is.
     * @param chunk The chunk.
     */
    public void chunkAdded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        final List<Block> palette = chunk.paletteBlocks();
        final BlockLook[] found = new BlockLook[palette.size()];
        boolean any = false;
        for (int i = 0; i < found.length; ++i) {
            final Block block = palette.get(i);
            if (!World.AIR_NAME.equals(block.getName())) {
                found[i] = looks.look(block);
                any |= found[i] != null;
            }
        }
        if (!any) {
            chunks.remove(pos);
            return;
        }
        final List<Source> sources = new ArrayList<>();
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final int index = chunk.paletteIndex(x, y, z);
                    if (found[index] != null) {
                        add(
                                sources,
                                found[index],
                                looks.form(palette.get(index)),
                                looks.orientation(palette.get(index)),
                                pos.blockX() + x,
                                pos.blockY() + y,
                                pos.blockZ() + z);
                    }
                }
            }
        }
        // A palette can still list a block no cell holds any more
        if (sources.isEmpty()) {
            chunks.remove(pos);
        } else {
            chunks.put(pos, List.copyOf(sources));
        }
    }

    /**
     * Forget a chunk's sources.
     *
     * @param pos Where it was.
     */
    public void chunkRemoved(@NonNull ChunkPos pos) {
        chunks.remove(pos);
    }

    /**
     * Every source in loaded chunks.
     *
     * @return The sources, by chunk.
     */
    public Collection<List<Source>> all() {
        return chunks.values();
    }

    /**
     * Add a block's light and effects.
     *
     * @param sources Where to add them.
     * @param look The block's look.
     * @param form The block's form, or null.
     * @param turn How the block is turned.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     */
    private static void add(
            List<Source> sources,
            BlockLook look,
            String form,
            Orientation turn,
            long x,
            long y,
            long z) {
        final BlockLook.Light light = look.lightOf(form);
        if (light != null) {
            final double[] at = inWorld(light.at(), turn, x, y, z);
            sources.add(new Source(x, y, z, light, null, at[0], at[1], at[2]));
        }
        for (BlockLook.Effect effect : look.effectsOf(form)) {
            final double[] at = inWorld(effect.at(), turn, x, y, z);
            sources.add(new Source(x, y, z, null, effect, at[0], at[1], at[2]));
        }
    }

    /**
     * Where a place in a block's cell is in the world, turned with the block about its middle.
     *
     * @param at The place, as the block faces north.
     * @param turn How the block is turned.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The world x, y and z.
     */
    static double[] inWorld(
            @NonNull BlockLook.Point at, @NonNull Orientation turn, long x, long y, long z) {
        final double[] in = {at.x() - MIDDLE, at.y() - MIDDLE, at.z() - MIDDLE};
        final double[] out = new double[3];
        for (int row = 0; row < 3; ++row) {
            double sum = 0;
            for (int column = 0; column < 3; ++column) {
                sum += turn.get(row, column) * in[column];
            }
            out[row] = (sum + MIDDLE) / SIXTEENTHS;
        }
        out[0] += x;
        out[1] += y;
        out[2] += z;
        return out;
    }

    /**
     * The nearest sources of one kind within a distance of a place.
     *
     * @param sources The sources, by chunk.
     * @param lights True for lights, false for effects.
     * @param px The place's x.
     * @param py The place's y.
     * @param pz The place's z.
     * @param distance The farthest a source may be, in meters.
     * @param most How many to give at most.
     * @return The nearest, nearest first.
     */
    public static List<Source> nearest(
            @NonNull Collection<List<Source>> sources,
            boolean lights,
            double px,
            double py,
            double pz,
            double distance,
            int most) {
        final double limit = distance * distance;
        // The farthest kept on top, so a nearer one replaces it
        final PriorityQueue<Source> kept =
                new PriorityQueue<>(
                        (a, b) ->
                                Double.compare(
                                        b.distanceSquared(px, py, pz),
                                        a.distanceSquared(px, py, pz)));
        for (List<Source> chunk : sources) {
            for (Source source : chunk) {
                if ((source.light() != null) != lights
                        || source.distanceSquared(px, py, pz) > limit) {
                    continue;
                }
                kept.add(source);
                if (kept.size() > most) {
                    kept.poll();
                }
            }
        }
        final List<Source> nearest = new ArrayList<>(kept);
        nearest.sort(
                (a, b) ->
                        Double.compare(
                                a.distanceSquared(px, py, pz), b.distanceSquared(px, py, pz)));
        return nearest;
    }

    /**
     * How bright a flickering light is at a time: a sum of waves of different speeds, each source
     * out of step with the others.
     *
     * @param seconds The time.
     * @param seed The source's {@link Source#seed()}.
     * @param flicker The most of the intensity a flicker takes away, 0 to 1.
     * @return The share of the full intensity, from {@code 1 - flicker} to 1.
     */
    public static double flicker(double seconds, long seed, double flicker) {
        if (flicker <= 0) {
            return 1;
        }
        double wave = 0;
        for (int i = 0; i < FLICKER_RATES.length; ++i) {
            final double phase =
                    (double) ((seed * PHASE_MIXES[i]) >>> 11) / (1L << 53) * 2 * Math.PI;
            wave += FLICKER_WEIGHTS[i] * Math.sin(2 * Math.PI * FLICKER_RATES[i] * seconds + phase);
        }
        // Wave is -1 to 1; dimmer for half of it
        return 1 - flicker * (wave + 1) / 2;
    }
}
