package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

import java.util.List;

/**
 * A kind of road: which settlements it joins, how, and what it is made of. See the Roads design
 * doc.
 *
 * @param id The data ID.
 * @param sites The structure sets whose placements it joins, by ID.
 * @param link How it chooses which sites to join.
 * @param to For {@link Link#NEAREST}, the structure sets each site joins the nearest of, by ID;
 *     empty otherwise.
 * @param maxLength The longest it runs between two sites, straight, in blocks.
 * @param width How wide its bed is, in blocks.
 * @param surface Its surface.
 * @param edge The surface at its edges, or null for the same as the middle.
 * @param fill What fills under it and its embankments.
 * @param maxGrade How steep it climbs at most: rise over run.
 * @param bridge How it crosses water and deep valleys, or null if it goes around them.
 * @param tunnel What lines and lights its tunnels, or null for bare, dark rock.
 * @param stops What stands beside it along the way, or null for nothing.
 * @param priority When it is joined among the other kinds, low first; ties go by ID. A pair an
 *     earlier kind joined isn't joined again.
 * @param salt Its seed, from the world seed and its ID.
 */
public record RoadKind(
        @NonNull String id,
        @NonNull List<String> sites,
        @NonNull Link link,
        @NonNull List<String> to,
        int maxLength,
        int width,
        @NonNull Block surface,
        Block edge,
        @NonNull Block fill,
        double maxGrade,
        Bridge bridge,
        Tunnel tunnel,
        Stops stops,
        int priority,
        long salt) {

    /**
     * What a kind of road's bridges are made of.
     *
     * @param deck What its deck is made of.
     * @param pier What its piers are made of.
     * @param railing What runs along its edges, or null for nothing.
     * @param maxSpan The widest water it crosses, in blocks.
     */
    public record Bridge(@NonNull Block deck, @NonNull Block pier, Block railing, int maxSpan) {

        /**
         * Check the numbers.
         *
         * @param deck Its deck.
         * @param pier Its piers.
         * @param railing Its railings, or null.
         * @param maxSpan The widest water it crosses.
         */
        public Bridge {
            if (maxSpan < 1) {
                throw new IllegalArgumentException("max_span must be at least 1");
            }
        }
    }

    /**
     * What lines and lights a kind of road's tunnels.
     *
     * @param lining Its walls and ceiling, or null for bare rock.
     * @param light What hangs on its walls, written as hung on a north wall, or null for none.
     * @param lightSpacing How far apart along the road lights are, in blocks.
     */
    public record Tunnel(Block lining, Block light, int lightSpacing) {

        /**
         * Check the numbers.
         *
         * @param lining Its lining, or null.
         * @param light Its lights, or null.
         * @param lightSpacing How far apart lights are.
         */
        public Tunnel {
            if (lightSpacing < 1) {
                throw new IllegalArgumentException("light_spacing must be at least 1");
            }
        }
    }

    /**
     * The stops beside a kind of road, such as inns, spread along it.
     *
     * @param structures What a stop can be, each a single structure.
     * @param weights How likely each is.
     * @param places Where each stands.
     * @param minSpacing How far apart along the road stops and the settlements at its ends are at
     *     least, in blocks, where it has any.
     * @param maxSpacing How far apart they are at most where the road is long enough for a stop.
     */
    public record Stops(
            @NonNull List<Structure> structures,
            double @NonNull [] weights,
            @NonNull List<Place> places,
            int minSpacing,
            int maxSpacing) {

        /**
         * Check the numbers.
         *
         * @param structures What a stop can be.
         * @param weights Their weights.
         * @param places Where each stands.
         * @param minSpacing The least spacing.
         * @param maxSpacing The most.
         */
        public Stops {
            structures = List.copyOf(structures);
            weights = weights.clone();
            places = List.copyOf(places);
            if (structures.isEmpty()
                    || structures.size() != weights.length
                    || structures.size() != places.size()) {
                throw new IllegalArgumentException(
                        "stops need structures, one weight and place each");
            }
            for (Structure structure : structures) {
                if (structure.group() != null || structure.village() != null) {
                    throw new IllegalArgumentException(
                            "a stop must be a single structure, not a group or village: "
                                    + structure.id());
                }
            }
            if (minSpacing < 1 || maxSpacing < minSpacing) {
                throw new IllegalArgumentException(
                        "stops' spacing must be at least 1, lowest first");
            }
        }

        /**
         * Whether any stop is spread along the road, rather than standing at its ends.
         *
         * @return True if some structure stands anywhere but an end.
         */
        public boolean spread() {
            return places.stream().anyMatch(place -> place != Place.END);
        }

        /**
         * Whether any stop stands at a kind of place.
         *
         * @param place The place.
         * @return True if some structure does.
         */
        public boolean has(@NonNull Place place) {
            return places.contains(place);
        }

        /**
         * Pick a structure that stands at a kind of place, by weight.
         *
         * @param roll A number from 0 up to 1.
         * @param place The place.
         * @return The structure, or null if none stands there.
         */
        public Structure pick(double roll, @NonNull Place place) {
            double total = 0;
            for (int i = 0; i < weights.length; ++i) {
                if (places.get(i) == place) {
                    total += weights[i];
                }
            }
            if (total == 0) {
                return null;
            }
            double left = roll * total;
            Structure last = null;
            for (int i = 0; i < weights.length; ++i) {
                if (places.get(i) != place) {
                    continue;
                }
                last = structures.get(i);
                left -= weights[i];
                if (left < 0) {
                    return last;
                }
            }
            return last;
        }
    }

    /** Where along a road a stop stands. */
    public enum Place {
        /** Wherever it falls, when nothing below lies near. */
        ANYWHERE,
        /** Where another road crosses or meets it, such as an inn. */
        CROSSING,
        /** At the end of a bridge, such as a toll house. */
        BRIDGE,
        /** At the top of a climb over high ground, such as a fort watching the pass. */
        PASS,
        /**
         * Beside each of its ends, just outside the settlements it joins, whatever the spacing, such
         * as a signpost.
         */
        END
    }

    /** How a kind of road chooses which sites to join. */
    public enum Link {
        /**
         * Every pair of sites with no third site between them: closer to both than they are to each
         * other.
         */
        NEIGHBORS,
        /** Each site to the nearest site of the {@code to} sets. */
        NEAREST
    }

    /**
     * Check the numbers.
     *
     * @param id The data ID.
     * @param sites The sets it joins.
     * @param link How it links them.
     * @param to The sets nearest links go to.
     * @param maxLength The longest it runs.
     * @param width Its width.
     * @param surface Its surface.
     * @param edge Its edges' surface, or null.
     * @param fill Its fill.
     * @param maxGrade Its greatest grade.
     * @param bridge Its bridges, or null.
     * @param tunnel Its tunnels' lining and lights, or null.
     * @param stops Its stops, or null.
     * @param priority When it is joined.
     * @param salt Its seed.
     */
    public RoadKind {
        sites = List.copyOf(sites);
        to = List.copyOf(to);
        if (sites.isEmpty()) {
            throw new IllegalArgumentException("A road needs sites to join");
        }
        if (link == Link.NEAREST && to.isEmpty()) {
            throw new IllegalArgumentException("A nearest road needs sets to join to");
        }
        if (link == Link.NEIGHBORS && !to.isEmpty()) {
            throw new IllegalArgumentException("Only a nearest road joins to other sets");
        }
        if (maxLength < 1 || width < 1) {
            throw new IllegalArgumentException("max_length and width must be at least 1");
        }
        if (!(maxGrade > 0 && maxGrade <= 1)) {
            throw new IllegalArgumentException("max_grade must be above 0 and at most 1");
        }
    }

    /**
     * Every set its roads reach: its sites and the sets it joins them to.
     *
     * @return The sets' IDs.
     */
    public List<String> allSets() {
        if (to.isEmpty()) {
            return sites;
        }
        final java.util.ArrayList<String> all = new java.util.ArrayList<>(sites);
        for (String set : to) {
            if (!all.contains(set)) {
                all.add(set);
            }
        }
        return List.copyOf(all);
    }
}
