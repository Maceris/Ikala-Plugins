package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * A kind of tree: its blocks, a shape type from code and the ranges each tree draws its own values
 * from, so no two trees of a species match. Growing a tree is a pure function of its seed.
 *
 * <p>The {@link Shape#BROADLEAF} shape grows by space colonization: points are scattered through a
 * crown envelope, and branches grow a step at a time toward the points near them, until the points
 * are used up. Leaves gather around the branches' tips. {@link Shape#CONIFER} is a straight trunk
 * with whorls of branches that shorten toward the top, and {@link Shape#STALKS} a clump of thin
 * stalks with tufts of leaves, like bamboo. The {@link Form} adds what only some species have: a
 * crown's shape, a thick trunk, forks, buttress roots and hanging vines.
 *
 * @param id The data ID.
 * @param shape How it grows.
 * @param trunk The block of its trunk and branches.
 * @param leaves The block of its leaves.
 * @param height How tall it grows, in blocks: min and max.
 * @param crownStart How far up the trunk its crown starts, as a share of its height: min and max.
 * @param crownRadius How wide its crown spreads from the trunk, in blocks: min and max.
 * @param leafRadius How thick the leaves are around each branch tip, in blocks: min and max.
 * @param form What only some species have.
 */
public record TreeSpecies(
        @NonNull String id,
        @NonNull Shape shape,
        @NonNull Block trunk,
        @NonNull Block leaves,
        double @NonNull [] height,
        double @NonNull [] crownStart,
        double @NonNull [] crownRadius,
        double @NonNull [] leafRadius,
        @NonNull Form form) {

    /** Shape types, from code. */
    public enum Shape {
        /** A spreading crown grown by space colonization, like an oak. */
        BROADLEAF,
        /** A straight trunk with whorls of branches shortening toward the top, like a pine. */
        CONIFER,
        /** A clump of thin stalks with tufts of leaves, like bamboo. */
        STALKS
    }

    /** The envelope a broadleaf crown fills. */
    public enum Crown {
        /** A ball or an upright oval, as tall as its height allows: oak, maple, birch. */
        ROUND,
        /** A wide, thin disc at the top: acacia, kapok. */
        FLAT,
        /** Narrow at the bottom, widening to the top: cherry, elm. */
        VASE
    }

    /**
     * Leaves or vines hanging from under the crown.
     *
     * @param block The hanging block.
     * @param chance The chance each block of the crown's underside has some, from 0 to 1.
     * @param length How long they hang, in blocks: min and max.
     */
    public record Hang(@NonNull Block block, double chance, int @NonNull [] length) {
        /**
         * Check the values.
         *
         * @throws IllegalArgumentException If the chance or the lengths are out of range.
         */
        public Hang {
            if (!(chance >= 0 && chance <= 1)) {
                throw new IllegalArgumentException("hang chance must be from 0 to 1");
            }
            if (length.length != 2
                    || length[0] < 1
                    || length[0] > length[1]
                    || length[1] > MAX_HANG) {
                throw new IllegalArgumentException(
                        "hang length must be two numbers from 1 to " + MAX_HANG + ", lowest first");
            }
            length = length.clone();
        }
    }

    /**
     * What only some species have. {@link #DEFAULT} grows a plain broadleaf, as oaks are.
     *
     * @param crown The envelope a broadleaf crown fills.
     * @param trunkWidth 1 for a one-block trunk, 2 for a 2 x 2 trunk.
     * @param forks How many stems a broadleaf trunk splits into below its crown: min and max; 0 or
     *     1 for none.
     * @param roots How far buttress roots reach out from the trunk's foot, in blocks: min and max;
     *     0 for none.
     * @param hang What hangs from under the crown, or null for nothing.
     * @param tiers How far apart a conifer's whorls of branches are, in blocks: min and max.
     * @param flatTiers Whether a conifer's whorls are flat plates of nearly the same width, like a
     *     cedar's, rather than a cone.
     * @param stalks How many stalks a clump has: min and max.
     */
    public record Form(
            @NonNull Crown crown,
            int trunkWidth,
            int @NonNull [] forks,
            double @NonNull [] roots,
            Hang hang,
            double @NonNull [] tiers,
            boolean flatTiers,
            int @NonNull [] stalks) {

        /** A plain broadleaf's form: a round crown on a one-block trunk. */
        public static final Form DEFAULT =
                new Form(
                        Crown.ROUND,
                        1,
                        new int[] {0, 0},
                        new double[] {0, 0},
                        null,
                        new double[] {2, 3},
                        false,
                        new int[] {1, 1});

        /**
         * Check the values.
         *
         * @throws IllegalArgumentException If any is out of range.
         */
        public Form {
            if (trunkWidth < 1 || trunkWidth > 2) {
                throw new IllegalArgumentException("trunk_width must be 1 or 2");
            }
            forks = checkInts("forks", forks, 0, MAX_FORKS);
            roots = check("roots", roots, 0, OFFSET / 4.0);
            tiers = check("tiers", tiers, 1, OFFSET / 4.0);
            stalks = checkInts("stalks", stalks, 1, MAX_STALKS);
        }
    }

    /**
     * A plain broadleaf species, as oaks are.
     *
     * @param id The data ID.
     * @param shape How it grows.
     * @param trunk The block of its trunk and branches.
     * @param leaves The block of its leaves.
     * @param height How tall it grows, in blocks: min and max.
     * @param crownStart How far up the trunk its crown starts, as a share of its height.
     * @param crownRadius How wide its crown spreads from the trunk, in blocks.
     * @param leafRadius How thick the leaves are around each branch tip, in blocks.
     */
    public TreeSpecies(
            @NonNull String id,
            @NonNull Shape shape,
            @NonNull Block trunk,
            @NonNull Block leaves,
            double @NonNull [] height,
            double @NonNull [] crownStart,
            double @NonNull [] crownRadius,
            double @NonNull [] leafRadius) {
        this(id, shape, trunk, leaves, height, crownStart, crownRadius, leafRadius, Form.DEFAULT);
    }

    /**
     * What a tree is made of, relative to the open position at its foot.
     *
     * @param xs Each block's x offset.
     * @param ys Each block's y offset, 0 at the foot.
     * @param zs Each block's z offset.
     * @param blocks Each block.
     */
    public record Grown(int[] xs, int[] ys, int[] zs, Block[] blocks) {
        /**
         * How many blocks.
         *
         * @return The count.
         */
        public int size() {
            return blocks.length;
        }
    }

    /** How many crown points per cubic block of crown, before the limits. */
    private static final double POINTS_PER_BLOCK = 0.5;

    /** The fewest crown points. */
    private static final int MIN_POINTS = 40;

    /** The most crown points. */
    private static final int MAX_POINTS = 400;

    /** How far a branch grows each step, in blocks. */
    private static final double STEP = 1;

    /** Points this close to a branch are used up. */
    private static final double KILL_DISTANCE = 1.6;

    /** How much branches lean up as they grow. */
    private static final double UPWARD = 0.3;

    /** The most growth steps. */
    private static final int MAX_ITERATIONS = 200;

    /** Branches carrying at least this many tips are trunk-thick: a plus shape. */
    private static final int THICK_TIPS = 40;

    /** The share of leaves left out inside the leaf ball, for gaps. */
    private static final double LEAF_GAPS = 0.12;

    /** The share left out at the leaf ball's surface, for a ragged edge. */
    private static final double LEAF_EDGE_GAPS = 0.45;

    /** How thick the leaf ball's ragged surface is, in blocks. */
    private static final double LEAF_EDGE = 0.7;

    /** Bits to shift for the y part of a packed position. */
    private static final int Y_SHIFT = 16;

    /** Bits to shift for the x part of a packed position. */
    private static final int X_SHIFT = 8;

    /** Added to offsets so they pack as positive numbers. */
    private static final int OFFSET = 128;

    /** Added to y offsets so they pack as positive numbers. */
    private static final int Y_OFFSET = 1024;

    /** The mask of one packed part. */
    private static final int PART = 0xff;

    /** Mixed into leaf gap rolls. */
    private static final long LEAF_SALT = 0x2545_F491_4F6C_DD1DL;

    /** How far up to grow past the trunk if no crown point reaches it. */
    private static final int MAX_TRUNK_EXTENSION = 64;

    /** The longest anything hangs from a crown, in blocks. */
    private static final int MAX_HANG = 32;

    /** The most stems a trunk forks into. */
    private static final int MAX_FORKS = 6;

    /** The most stalks in a clump. */
    private static final int MAX_STALKS = 64;

    /** How high a forked trunk splits, as a share of the way up to its crown. */
    private static final double FORK_HEIGHT = 0.55;

    /** How far a fork's stem leans out, as a share of the crown's radius. */
    private static final double FORK_SPREAD = 0.45;

    /** How thick a flat crown is, as a share of its radius. */
    private static final double FLAT_THICKNESS = 0.22;

    /** How wide a vase crown is at its bottom, as a share of its top. */
    private static final double VASE_BOTTOM = 0.3;

    /** How many buttress roots a big trunk has, fewest. */
    private static final int MIN_ROOTS = 3;

    /** How many buttress roots a big trunk has, most. */
    private static final int MAX_ROOTS = 5;

    /** How high a buttress climbs the trunk for each block it reaches out. */
    private static final double ROOT_RISE = 1.3;

    /** How many branches each conifer whorl has, fewest. */
    private static final int MIN_WHORL = 4;

    /** How many branches each conifer whorl has, most. */
    private static final int MAX_WHORL = 7;

    /** How much a conifer's branches rise for each block out. */
    private static final double BRANCH_RISE = 0.15;

    /** The share of a cone's whorl width left at its top. */
    private static final double CONE_TOP = 0.1;

    /** The share of a flat-tiered conifer's whorl width left at its top. */
    private static final double FLAT_TOP = 0.5;

    /** How far apart leaf clusters along a conifer branch are, in blocks. */
    private static final double NEEDLE_SPACING = 1.5;

    /** How far apart tufts up a stalk are, in blocks. */
    private static final int TUFT_SPACING = 2;

    /** The shortest a clump's stalks are, as a share of the clump's height. */
    private static final double SHORT_STALK = 0.6;

    /**
     * Check the ranges.
     *
     * @throws IllegalArgumentException If a range isn't two numbers with the first no more than the
     *     second, or is out of bounds.
     */
    public TreeSpecies {
        height = check("height", height, 1, OFFSET * 4.0);
        crownStart = check("crown_start", crownStart, 0, 1);
        crownRadius = check("crown_radius", crownRadius, 0.5, OFFSET / 2.0);
        leafRadius = check("leaf_radius", leafRadius, 0, OFFSET / 4.0);
    }

    /**
     * Check one range.
     *
     * @param name Its name, for the message.
     * @param range The range.
     * @param low The lowest allowed value.
     * @param high The highest allowed value.
     * @return A copy.
     */
    private static double[] check(String name, double[] range, double low, double high) {
        if (range.length != 2 || range[0] > range[1] || range[0] < low || range[1] > high) {
            throw new IllegalArgumentException(
                    name + " must be two numbers from " + low + " to " + high + ", lowest first");
        }
        return range.clone();
    }

    /**
     * How far from the trunk any tree of the species can reach, in blocks.
     *
     * @return The distance.
     */
    public int maxRadius() {
        return (int) Math.ceil(Math.max(crownRadius[1] + leafRadius[1], form.roots()[1]))
                + form.trunkWidth()
                + 1;
    }

    /**
     * How high above its foot any tree of the species can reach, in blocks.
     *
     * @return The height.
     */
    public int maxHeight() {
        return (int) Math.ceil(height[1] + leafRadius[1]) + 2;
    }

    /**
     * Grow one tree.
     *
     * @param seed The tree's own seed.
     * @return Its blocks, within {@link #maxRadius()} of the trunk and {@link #maxHeight()} above
     *     its foot.
     */
    public Grown grow(long seed) {
        return switch (shape) {
            case BROADLEAF -> growBroadleaf(seed);
            case CONIFER -> growConifer(seed);
            case STALKS -> growStalks(seed);
        };
    }

    /**
     * Grow a broadleaf tree by space colonization.
     *
     * @param seed The tree's own seed.
     * @return Its blocks.
     */
    private Grown growBroadleaf(long seed) {
        final SplittableRandom random = new SplittableRandom(seed);
        final double treeHeight = draw(random, height);
        final double crownBottom = treeHeight * draw(random, crownStart);
        final double radius = draw(random, crownRadius);
        final double leafBall = draw(random, leafRadius);
        final double crownHalf =
                form.crown() == Crown.FLAT
                        ? Math.max(
                                1,
                                Math.min((treeHeight - crownBottom) / 2, radius * FLAT_THICKNESS))
                        : Math.max(1, (treeHeight - crownBottom) / 2);
        final double crownMiddle =
                form.crown() == Crown.FLAT ? treeHeight - crownHalf : crownBottom + crownHalf;

        final int pointCount =
                (int)
                        Math.clamp(
                                4.0
                                        / 3.0
                                        * Math.PI
                                        * radius
                                        * radius
                                        * crownHalf
                                        * POINTS_PER_BLOCK,
                                MIN_POINTS,
                                MAX_POINTS);
        final List<double[]> points = new ArrayList<>();
        while (points.size() < pointCount) {
            final double x = random.nextDouble() * 2 - 1;
            final double y = random.nextDouble() * 2 - 1;
            final double z = random.nextDouble() * 2 - 1;
            if (x * x + y * y + z * z <= 1) {
                // A vase narrows toward its bottom
                final double spread =
                        form.crown() == Crown.VASE
                                ? VASE_BOTTOM + (1 - VASE_BOTTOM) * (y + 1) / 2
                                : 1;
                points.add(
                        new double[] {
                            x * radius * spread, crownMiddle + y * crownHalf, z * radius * spread
                        });
            }
        }

        final List<double[]> nodes = new ArrayList<>();
        final List<Integer> parents = new ArrayList<>();
        nodes.add(new double[] {0, 0, 0});
        parents.add(-1);
        final int forks = drawInt(random, form.forks());
        final int straight = forks > 1 ? (int) (crownBottom * FORK_HEIGHT) : (int) crownBottom;
        for (int y = 1; y <= straight; ++y) {
            nodes.add(new double[] {0, y, 0});
            parents.add(nodes.size() - 2);
        }
        final int trunkNodes = nodes.size();
        if (forks > 1) {
            fork(random, nodes, parents, forks, straight, crownBottom, radius * FORK_SPREAD);
        }
        colonize(points, nodes, parents, Math.max(radius, crownHalf) + 2, treeHeight);
        final Map<Integer, Block> out = new HashMap<>();
        broadleafBlocks(seed, nodes, parents, leafBall, crownBottom, trunkNodes, out);
        roots(random, out);
        hang(random, out);
        return grown(out);
    }

    /**
     * Split the trunk into leaning stems up to the crown.
     *
     * @param random The tree's random numbers.
     * @param nodes The branch nodes; the stems are added.
     * @param parents Each node's parent.
     * @param forks How many stems.
     * @param from The height the trunk splits at.
     * @param to The height the stems reach.
     * @param spread How far out the stems lean, in blocks.
     */
    private static void fork(
            SplittableRandom random,
            List<double[]> nodes,
            List<Integer> parents,
            int forks,
            int from,
            double to,
            double spread) {
        final int split = nodes.size() - 1;
        final double turn = random.nextDouble() * 2 * Math.PI;
        final int steps = Math.max(1, (int) Math.ceil(to - from));
        for (int f = 0; f < forks; ++f) {
            final double angle = turn + 2 * Math.PI * f / forks;
            final double dx = Math.cos(angle) * spread;
            final double dz = Math.sin(angle) * spread;
            int parent = split;
            for (int s = 1; s <= steps; ++s) {
                final double t = (double) s / steps;
                nodes.add(new double[] {dx * t, from + (to - from) * t, dz * t});
                parents.add(parent);
                parent = nodes.size() - 1;
            }
        }
    }

    /**
     * Grow a conifer: a straight trunk with whorls of branches, each with needles along it.
     *
     * @param seed The tree's own seed.
     * @return Its blocks.
     */
    private Grown growConifer(long seed) {
        final SplittableRandom random = new SplittableRandom(seed);
        final double treeHeight = draw(random, height);
        final double crownBottom = treeHeight * draw(random, crownStart);
        final double radius = draw(random, crownRadius);
        final double needles = draw(random, leafRadius);
        final double spacing = draw(random, form.tiers());
        final Map<Integer, Block> out = new HashMap<>();
        final int reach = maxRadius();
        final int top = maxHeight();
        final int trunkTop = (int) Math.floor(treeHeight);
        // Each whorl, from the bottom of the crown up
        final double span = Math.max(1, treeHeight - crownBottom);
        for (double y = crownBottom; y < treeHeight - 1; y += spacing) {
            final double up = (y - crownBottom) / span;
            final double width =
                    form.flatTiers()
                            ? radius * (FLAT_TOP + (1 - FLAT_TOP) * (1 - up))
                            : radius * (CONE_TOP + (1 - CONE_TOP) * (1 - up));
            final int count = MIN_WHORL + random.nextInt(MAX_WHORL - MIN_WHORL + 1);
            final double turn = random.nextDouble() * 2 * Math.PI;
            for (int b = 0; b < count; ++b) {
                final double angle = turn + 2 * Math.PI * (b + random.nextDouble() * 0.5) / count;
                final double length = width * (0.75 + 0.25 * random.nextDouble());
                final double dx = Math.cos(angle);
                final double dz = Math.sin(angle);
                final double[] start = {0, y, 0};
                final double[] end = {dx * length, y + length * BRANCH_RISE, dz * length};
                logs(start, end, false, out, reach, top);
                for (double d = needles; d <= length + 0.01; d += NEEDLE_SPACING) {
                    final double[] at = {dx * d, y + d * BRANCH_RISE, dz * d};
                    needles(seed, at, needles, out, reach, top);
                }
            }
        }
        // A tuft at the top
        needles(seed, new double[] {0, treeHeight, 0}, Math.max(1, needles), out, reach, top);
        for (int y = 0; y <= trunkTop; ++y) {
            trunk(out, 0, y, 0, reach, top);
        }
        roots(random, out);
        hang(random, out);
        return grown(out);
    }

    /**
     * Grow a clump of stalks, each with tufts of leaves up its top part.
     *
     * @param seed The clump's own seed.
     * @return Its blocks.
     */
    private Grown growStalks(long seed) {
        final SplittableRandom random = new SplittableRandom(seed);
        final double clumpHeight = draw(random, height);
        final double radius = draw(random, crownRadius);
        final double tuft = draw(random, leafRadius);
        final int count = drawInt(random, form.stalks());
        final Map<Integer, Block> out = new HashMap<>();
        final Map<Integer, Block> stalks = new HashMap<>();
        final int reach = maxRadius();
        final int top = maxHeight();
        for (int s = 0; s < count; ++s) {
            int x = 0;
            int z = 0;
            if (s > 0) {
                final double angle = random.nextDouble() * 2 * Math.PI;
                final double distance = Math.sqrt(random.nextDouble()) * radius;
                x = (int) Math.round(Math.cos(angle) * distance);
                z = (int) Math.round(Math.sin(angle) * distance);
            }
            final int tall =
                    (int)
                            Math.round(
                                    clumpHeight
                                            * (SHORT_STALK
                                                    + (1 - SHORT_STALK) * random.nextDouble()));
            for (int y = 0; y < tall; ++y) {
                put(stalks, x, y, z, trunk, reach, top);
            }
            final int firstTuft = (int) (tall * draw(random, crownStart));
            for (int y = Math.max(1, firstTuft); y <= tall; y += TUFT_SPACING) {
                leaves(seed, new double[] {x, y, z}, tuft, out, reach, top);
            }
        }
        // Stalks win over their neighbors' tufts
        out.putAll(stalks);
        return grown(out);
    }

    /**
     * Grow branches toward the crown points until they are used up or nothing grows.
     *
     * @param points The crown points; used ones are removed.
     * @param nodes The branch nodes, the trunk first; grown ones are added.
     * @param parents Each node's parent, -1 for the root.
     * @param influence How far a point pulls a node from.
     * @param treeHeight The tree's height, the most the trunk extends to reach the crown.
     */
    private static void colonize(
            List<double[]> points,
            List<double[]> nodes,
            List<Integer> parents,
            double influence,
            double treeHeight) {
        int extended = 0;
        for (int iteration = 0; iteration < MAX_ITERATIONS && !points.isEmpty(); ++iteration) {
            final Map<Integer, double[]> pulls = new HashMap<>();
            for (int p = points.size() - 1; p >= 0; --p) {
                final double[] point = points.get(p);
                int nearest = -1;
                double best = influence * influence;
                boolean used = false;
                for (int n = 0; n < nodes.size(); ++n) {
                    final double d = distanceSquared(point, nodes.get(n));
                    if (d < KILL_DISTANCE * KILL_DISTANCE) {
                        used = true;
                        break;
                    }
                    if (d < best) {
                        best = d;
                        nearest = n;
                    }
                }
                if (used) {
                    points.remove(p);
                    continue;
                }
                if (nearest >= 0) {
                    final double[] node = nodes.get(nearest);
                    final double length = Math.sqrt(best);
                    final double[] pull = pulls.computeIfAbsent(nearest, k -> new double[3]);
                    for (int axis = 0; axis < 3; ++axis) {
                        pull[axis] += (point[axis] - node[axis]) / length;
                    }
                }
            }
            if (pulls.isEmpty()) {
                // Nothing reaches the crown yet: grow the trunk's tip straight up
                final int tip = nodes.size() - 1;
                if (extended >= MAX_TRUNK_EXTENSION || nodes.get(tip)[1] >= treeHeight) {
                    return;
                }
                final double[] top = nodes.get(tip);
                nodes.add(new double[] {top[0], top[1] + STEP, top[2]});
                parents.add(tip);
                ++extended;
                continue;
            }
            // Grow in node order, so the result doesn't depend on the map's order
            final List<Integer> growing = new ArrayList<>(pulls.keySet());
            growing.sort(null);
            for (int n : growing) {
                final double[] pull = pulls.get(n);
                pull[1] += UPWARD;
                final double length =
                        Math.sqrt(pull[0] * pull[0] + pull[1] * pull[1] + pull[2] * pull[2]);
                if (length == 0) {
                    continue;
                }
                final double[] from = nodes.get(n);
                nodes.add(
                        new double[] {
                            from[0] + pull[0] / length * STEP,
                            from[1] + pull[1] / length * STEP,
                            from[2] + pull[2] / length * STEP
                        });
                parents.add(n);
            }
        }
    }

    /**
     * Turn branches into logs and leaves.
     *
     * @param seed The tree's seed, for gaps in the leaves.
     * @param nodes The branch nodes.
     * @param parents Each node's parent.
     * @param leafBall How thick the leaves are around tips.
     * @param crownBottom Where the crown starts, above which every few nodes carry leaves too.
     * @param trunkNodes How many nodes, from the first, are the straight trunk.
     * @param out The blocks so far, added to.
     */
    private void broadleafBlocks(
            long seed,
            List<double[]> nodes,
            List<Integer> parents,
            double leafBall,
            double crownBottom,
            int trunkNodes,
            Map<Integer, Block> out) {
        final int count = nodes.size();
        final int[] children = new int[count];
        final int[] tips = new int[count];
        for (int n = 1; n < count; ++n) {
            ++children[parents.get(n)];
        }
        // Children always come after their parents, so walking backwards sums each subtree
        for (int n = count - 1; n >= 0; --n) {
            if (children[n] == 0) {
                ++tips[n];
            }
            if (parents.get(n) >= 0) {
                tips[parents.get(n)] += tips[n];
            }
        }
        final int reach = maxRadius();
        final int top = maxHeight();
        for (int n = 0; n < count; ++n) {
            if (children[n] == 0 || (nodes.get(n)[1] > crownBottom && n % 3 == 0)) {
                leaves(seed, nodes.get(n), leafBall, out, reach, top);
            }
        }
        for (int n = 1; n < count; ++n) {
            logs(nodes.get(parents.get(n)), nodes.get(n), tips[n] >= THICK_TIPS, out, reach, top);
        }
        if (form.trunkWidth() > 1) {
            for (int n = 0; n < trunkNodes; ++n) {
                final double[] node = nodes.get(n);
                trunk(
                        out,
                        (int) node[0],
                        (int) Math.floor(node[1] + 0.5),
                        (int) node[2],
                        reach,
                        top);
            }
        }
        if (count == 1) {
            put(out, 0, 0, 0, trunk, reach, top);
        }
    }

    /**
     * Put a piece of the trunk: one log, or a 2 x 2 square of them for a thick trunk.
     *
     * @param out The blocks.
     * @param x The x offset of its first log.
     * @param y The y offset.
     * @param z The z offset of its first log.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     */
    private void trunk(Map<Integer, Block> out, int x, int y, int z, int reach, int top) {
        for (int dz = 0; dz < form.trunkWidth(); ++dz) {
            for (int dx = 0; dx < form.trunkWidth(); ++dx) {
                put(out, x + dx, y, z + dz, trunk, reach, top);
            }
        }
    }

    /**
     * Add buttress roots: fins of logs reaching out from the trunk's foot, lower the farther out.
     *
     * @param random The tree's random numbers.
     * @param out The blocks so far.
     */
    private void roots(SplittableRandom random, Map<Integer, Block> out) {
        if (form.roots()[1] < 1) {
            return;
        }
        final double length = draw(random, form.roots());
        if (length < 1) {
            return;
        }
        final int reach = maxRadius();
        final int top = maxHeight();
        final int count = MIN_ROOTS + random.nextInt(MAX_ROOTS - MIN_ROOTS + 1);
        final double turn = random.nextDouble() * 2 * Math.PI;
        // The trunk's middle: between the logs of a 2 x 2 trunk
        final double middle = (form.trunkWidth() - 1) / 2.0;
        for (int r = 0; r < count; ++r) {
            final double angle = turn + 2 * Math.PI * (r + random.nextDouble() * 0.4) / count;
            final double dx = Math.cos(angle);
            final double dz = Math.sin(angle);
            for (double d = 0; d <= length; d += 0.5) {
                final int x = (int) Math.floor(middle + dx * (d + form.trunkWidth() / 2.0) + 0.5);
                final int z = (int) Math.floor(middle + dz * (d + form.trunkWidth() / 2.0) + 0.5);
                final int rise = (int) Math.round((length - d) * ROOT_RISE);
                for (int y = 0; y <= rise; ++y) {
                    put(out, x, y, z, trunk, reach, top);
                }
            }
        }
    }

    /**
     * Hang blocks down from the crown's underside: under each leaf with open space below it, by
     * chance.
     *
     * @param random The tree's random numbers.
     * @param out The blocks so far.
     */
    private void hang(SplittableRandom random, Map<Integer, Block> out) {
        final Hang hanging = form.hang();
        if (hanging == null) {
            return;
        }
        final int reach = maxRadius();
        final int top = maxHeight();
        final List<Integer> keys = new ArrayList<>(out.keySet());
        keys.sort(null);
        for (int key : keys) {
            if (out.get(key) != leaves) {
                continue;
            }
            final int y = (key >>> Y_SHIFT) - Y_OFFSET;
            final int x = ((key >>> X_SHIFT) & PART) - OFFSET;
            final int z = (key & PART) - OFFSET;
            if (y < 1
                    || out.containsKey(pack(x, y - 1, z))
                    || random.nextDouble() >= hanging.chance()) {
                continue;
            }
            final int length = drawInt(random, hanging.length());
            for (int d = 1; d <= length && y - d >= 1; ++d) {
                if (out.containsKey(pack(x, y - d, z))) {
                    break;
                }
                put(out, x, y - d, z, hanging.block(), reach, top);
            }
        }
    }

    /**
     * Sort a tree's blocks into the arrays it is made of.
     *
     * @param out The blocks by packed offset.
     * @return The tree.
     */
    private static Grown grown(Map<Integer, Block> out) {
        final List<Integer> keys = new ArrayList<>(out.keySet());
        keys.sort(null);
        final int[] xs = new int[keys.size()];
        final int[] ys = new int[keys.size()];
        final int[] zs = new int[keys.size()];
        final Block[] blocks = new Block[keys.size()];
        for (int i = 0; i < keys.size(); ++i) {
            final int key = keys.get(i);
            ys[i] = (key >>> Y_SHIFT) - Y_OFFSET;
            xs[i] = ((key >>> X_SHIFT) & PART) - OFFSET;
            zs[i] = (key & PART) - OFFSET;
            blocks[i] = out.get(key);
        }
        return new Grown(xs, ys, zs, blocks);
    }

    /**
     * Fill a ball of leaves, with gaps, where there is nothing yet.
     *
     * @param seed The tree's seed.
     * @param center The ball's center.
     * @param ball Its radius.
     * @param out The blocks so far.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     */
    private void leaves(
            long seed, double[] center, double ball, Map<Integer, Block> out, int reach, int top) {
        leaves(seed, center, ball, out, reach, top, (int) Math.ceil(ball));
    }

    /**
     * Fill a ball of leaves, cut to a few layers above and below its center, with gaps, where there
     * is nothing yet.
     *
     * @param seed The tree's seed.
     * @param center The ball's center.
     * @param ball Its radius.
     * @param out The blocks so far.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     * @param layers How many layers above and below the center to fill.
     */
    private void leaves(
            long seed,
            double[] center,
            double ball,
            Map<Integer, Block> out,
            int reach,
            int top,
            int layers) {
        final int r = (int) Math.ceil(ball);
        final int cx = (int) Math.floor(center[0] + 0.5);
        final int cy = (int) Math.floor(center[1] + 0.5);
        final int cz = (int) Math.floor(center[2] + 0.5);
        final int rows = Math.min(r, layers);
        for (int dy = -rows; dy <= rows; ++dy) {
            for (int dz = -r; dz <= r; ++dz) {
                for (int dx = -r; dx <= r; ++dx) {
                    final double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (distance > ball) {
                        continue;
                    }
                    final int x = cx + dx;
                    final int y = cy + dy;
                    final int z = cz + dz;
                    final double roll =
                            (WorldgenHash.combine(
                                                    seed ^ LEAF_SALT,
                                                    WorldgenHash.combine(
                                                            x, WorldgenHash.combine(y, z)))
                                            >>> 11)
                                    * 0x1.0p-53;
                    final double gaps = distance > ball - LEAF_EDGE ? LEAF_EDGE_GAPS : LEAF_GAPS;
                    if (roll < gaps) {
                        continue;
                    }
                    if (inside(x, y, z, reach, top) && !out.containsKey(pack(x, y, z))) {
                        out.put(pack(x, y, z), leaves);
                    }
                }
            }
        }
    }

    /**
     * Fill a ball of needles around a point of a conifer's branch, flattened for flat tiers.
     *
     * @param seed The tree's seed.
     * @param center The ball's center.
     * @param ball Its radius.
     * @param out The blocks so far.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     */
    private void needles(
            long seed, double[] center, double ball, Map<Integer, Block> out, int reach, int top) {
        if (!form.flatTiers()) {
            leaves(seed, center, ball, out, reach, top);
            return;
        }
        // A flat plate: one layer thick, with a few on top
        final double[] low = center.clone();
        leaves(seed, low, ball, out, reach, top, 0);
        final double[] high = {center[0], center[1] + 1, center[2]};
        leaves(seed, high, ball * 0.6, out, reach, top, 0);
    }

    /**
     * Lay logs along a branch, replacing leaves.
     *
     * @param from The branch's start.
     * @param to Its end.
     * @param thick Whether it is trunk-thick.
     * @param out The blocks so far.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     */
    private void logs(
            double[] from,
            double[] to,
            boolean thick,
            Map<Integer, Block> out,
            int reach,
            int top) {
        final int samples = 4;
        for (int s = 0; s <= samples; ++s) {
            final double t = (double) s / samples;
            final int x = (int) Math.floor(from[0] + (to[0] - from[0]) * t + 0.5);
            final int y = (int) Math.floor(from[1] + (to[1] - from[1]) * t + 0.5);
            final int z = (int) Math.floor(from[2] + (to[2] - from[2]) * t + 0.5);
            put(out, x, y, z, trunk, reach, top);
            if (thick) {
                put(out, x + 1, y, z, trunk, reach, top);
                put(out, x - 1, y, z, trunk, reach, top);
                put(out, x, y, z + 1, trunk, reach, top);
                put(out, x, y, z - 1, trunk, reach, top);
            }
        }
    }

    /**
     * Put a block, if it is within the tree's bounds.
     *
     * @param out The blocks.
     * @param x The x offset.
     * @param y The y offset.
     * @param z The z offset.
     * @param block The block.
     * @param reach How far from the trunk blocks may go.
     * @param top How high blocks may go.
     */
    private static void put(
            Map<Integer, Block> out, int x, int y, int z, Block block, int reach, int top) {
        if (inside(x, y, z, reach, top)) {
            out.put(pack(x, y, z), block);
        }
    }

    /**
     * Whether an offset is within a tree's bounds.
     *
     * @param x The x offset.
     * @param y The y offset.
     * @param z The z offset.
     * @param reach How far from the trunk.
     * @param top How high.
     * @return True if inside.
     */
    private static boolean inside(int x, int y, int z, int reach, int top) {
        return Math.abs(x) <= reach && Math.abs(z) <= reach && y >= 0 && y <= top;
    }

    /**
     * Pack an offset into one number.
     *
     * @param x The x offset.
     * @param y The y offset.
     * @param z The z offset.
     * @return The packed offset.
     */
    private static int pack(int x, int y, int z) {
        return ((y + Y_OFFSET) << Y_SHIFT) | ((x + OFFSET) << X_SHIFT) | (z + OFFSET);
    }

    /**
     * Draw a value from a range.
     *
     * @param random The tree's random numbers.
     * @param range The range.
     * @return The value.
     */
    private static double draw(SplittableRandom random, double[] range) {
        return range[0] + (range[1] - range[0]) * random.nextDouble();
    }

    /**
     * Draw a whole number from a range, both ends included.
     *
     * @param random The tree's random numbers.
     * @param range The range.
     * @return The number.
     */
    private static int drawInt(SplittableRandom random, int[] range) {
        // A fixed number draws nothing, so species without the option grow as before
        if (range[0] == range[1]) {
            return range[0];
        }
        return range[0] + random.nextInt(range[1] - range[0] + 1);
    }

    /**
     * Check a range of whole numbers.
     *
     * @param name Its name, for the message.
     * @param range The range.
     * @param low The lowest allowed value.
     * @param high The highest allowed value.
     * @return A copy.
     */
    private static int[] checkInts(String name, int[] range, int low, int high) {
        if (range.length != 2 || range[0] > range[1] || range[0] < low || range[1] > high) {
            throw new IllegalArgumentException(
                    name + " must be two numbers from " + low + " to " + high + ", lowest first");
        }
        return range.clone();
    }

    /**
     * The squared distance between two points.
     *
     * @param a One point.
     * @param b The other.
     * @return The squared distance.
     */
    private static double distanceSquared(double[] a, double[] b) {
        final double x = a[0] - b[0];
        final double y = a[1] - b[1];
        final double z = a[2] - b[2];
        return x * x + y * y + z * z;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TreeSpecies that && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "TreeSpecies[" + id + "]";
    }
}
