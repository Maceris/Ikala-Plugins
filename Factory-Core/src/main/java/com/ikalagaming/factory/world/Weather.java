package com.ikalagaming.factory.world;

import com.ikalagaming.factory.world.gen.Biome;
import com.ikalagaming.factory.world.gen.ParameterRange;
import com.ikalagaming.factory.world.gen.WorldgenHash;

import lombok.NonNull;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The world's weather, the same everywhere: how cloudy it is, whether rain or snow falls, and the
 * wind. It is a pure function of a seed and the world's clock, so the server and every client work
 * out the same weather from the {@link WorldTime} they already share, and nothing is sent while it
 * changes. A command can force a kind of weather for a while; see {@link Forced}.
 *
 * <p>One number drives it: the <b>storminess</b>, from 0 to 1, which wanders slowly with time as
 * smooth noise over about {@value #SLOW_PERIOD} ticks. As it rises, clouds build, then rain falls,
 * then a storm blows; so weather always passes from clear through cloudy to rain and back, as a
 * front does. Rain falls about a fifth of the time, in spells of ten real minutes or so, and storms
 * about one time in twenty. The wind turns slowly on noise of its own.
 *
 * <p>Whether what falls is rain or snow, or nothing, depends on where: see {@link Climates}.
 */
public final class Weather {

    /** The slow noise's period, in ticks: three quarters of a day. */
    static final long SLOW_PERIOD = 18_000;

    /** The quick noise's period, in ticks. */
    static final long QUICK_PERIOD = 6000;

    /** How much the slow noise counts, the quick one the rest. */
    static final double SLOW_SHARE = 0.7;

    /**
     * How much the noise is stretched about its middle: the sum of two noises bunches near the
     * middle, and this spreads it back out so clear and stormy days both come.
     */
    static final double CONTRAST = 1.6;

    /** The period of the wind's turning, in ticks: three days. */
    static final long WIND_PERIOD = 72_000;

    /** How many full turns the wind's noise spans, from its lowest value to its highest. */
    static final double WIND_TURNS = 2;

    /** Storminess where clouds start to build. */
    static final double CLOUDS_FROM = 0.2;

    /** Storminess where the sky is covered. */
    static final double CLOUDS_TO = 0.8;

    /** Cloud cover on the clearest day. */
    static final float LEAST_COVER = 0.05f;

    /** Storminess where rain or snow starts to fall. */
    static final double RAIN_FROM = 0.74;

    /** Storminess where it falls at its heaviest. */
    static final double RAIN_TO = 0.86;

    /** Storminess where a storm starts to blow. */
    static final double STORM_FROM = 0.9;

    /** Storminess of a full storm. */
    static final double STORM_TO = 0.98;

    /** The wind on a still day, in meters a second 10 m up. */
    static final float CALM_WIND = 2;

    /** How much the wind rises with storminess, from none to full. */
    static final float WIND_RISE = 6;

    /** How much more a full storm blows. */
    static final float STORM_WIND = 12;

    /** How long forced weather takes to come in and to go, in ticks: half a minute. */
    public static final long FORCE_BLEND_TICKS = 600;

    /** Salt for the weather's seed, so it is not the world's. */
    private static final String SALT = "weather";

    /**
     * Weather forced by a command: a storminess held from one time to another, blended in and out
     * over {@link #FORCE_BLEND_TICKS}.
     *
     * @param storminess The storminess held, 0 to 1.
     * @param from When it starts, in ticks.
     * @param until When it ends, in ticks.
     */
    public record Forced(double storminess, long from, long until) {

        /**
         * Check the values.
         *
         * @throws IllegalArgumentException If the storminess isn't 0 to 1 or it ends before it
         *     starts.
         */
        public Forced {
            if (!(storminess >= 0 && storminess <= 1)) {
                throw new IllegalArgumentException("Storminess runs from 0 to 1: " + storminess);
            }
            if (until < from) {
                throw new IllegalArgumentException("Forced weather ends before it starts");
            }
        }

        /**
         * How much it holds at a time.
         *
         * @param ticks The time.
         * @return 0 before it starts or long after it ends, 1 while it holds.
         */
        double weight(double ticks) {
            final double in = smoothstep(from, from + FORCE_BLEND_TICKS, ticks);
            final double out = 1 - smoothstep(until, until + FORCE_BLEND_TICKS, ticks);
            return Math.min(in, out);
        }
    }

    /** The kinds of weather a command can ask for, each a storminess. */
    public enum Kind {
        /** A clear sky. */
        CLEAR(0.1),
        /** Clouds, but nothing falling. */
        CLOUDY(0.6),
        /** Steady rain, or snow where it is cold. */
        RAIN(0.82),
        /** Heavy rain or snow in a strong wind, with high seas. */
        STORM(1);

        /** The storminess it holds. */
        private final double storminess;

        Kind(double storminess) {
            this.storminess = storminess;
        }

        /**
         * The storminess it holds.
         *
         * @return 0 to 1.
         */
        public double storminess() {
            return storminess;
        }
    }

    /**
     * The weather at one time.
     *
     * @param storminess What drives the rest, 0 to 1.
     * @param cover How much of the sky clouds cover, 0 to 1.
     * @param precipitation How hard rain or snow falls, 0 for none to 1 for the heaviest.
     * @param storm How much of a storm it is, 0 to 1: high winds and seas.
     * @param windSpeed The wind's speed 10 m up, in meters a second.
     * @param windDirection The way the wind blows, in radians from +x toward +z.
     */
    public record Conditions(
            double storminess,
            float cover,
            float precipitation,
            float storm,
            float windSpeed,
            float windDirection) {

        /**
         * The wind's x part, the way it blows.
         *
         * @return Meters a second along x.
         */
        public float windX() {
            return windSpeed * (float) Math.cos(windDirection);
        }

        /**
         * The wind's z part.
         *
         * @return Meters a second along z.
         */
        public float windZ() {
            return windSpeed * (float) Math.sin(windDirection);
        }
    }

    /** The weather's own seed. */
    private final long seed;

    /** Forced weather, or null. */
    private final Forced forced;

    /**
     * The weather of a world.
     *
     * @param seed The weather's seed, see {@link #seedFor}.
     * @param forced Weather forced by a command, or null.
     */
    public Weather(long seed, Forced forced) {
        this.seed = seed;
        this.forced = forced;
    }

    /**
     * The weather's seed for a world, not the world's own, so clients can be sent it without
     * learning the world's seed.
     *
     * @param worldSeed The world's seed.
     * @return The weather's seed.
     */
    public static long seedFor(long worldSeed) {
        return WorldgenHash.seed(worldSeed, SALT);
    }

    /**
     * The weather's seed.
     *
     * @return The seed.
     */
    public long seed() {
        return seed;
    }

    /**
     * Weather forced by a command.
     *
     * @return The forced weather, or null.
     */
    public Forced forced() {
        return forced;
    }

    /**
     * The same weather with other forced weather.
     *
     * @param with The forced weather, or null for none.
     * @return The weather.
     */
    public Weather withForced(Forced with) {
        return new Weather(seed, with);
    }

    /**
     * The storminess at a time, unforced.
     *
     * @param ticks The time.
     * @return 0 to 1.
     */
    double naturalStorminess(double ticks) {
        final double noise =
                SLOW_SHARE * valueNoise(seed, ticks / SLOW_PERIOD)
                        + (1 - SLOW_SHARE) * valueNoise(seed + 1, ticks / QUICK_PERIOD);
        return Math.clamp(0.5 + (noise - 0.5) * CONTRAST, 0, 1);
    }

    /**
     * The storminess at a time, forced weather included.
     *
     * @param ticks The time.
     * @return 0 to 1.
     */
    public double storminess(double ticks) {
        final double natural = naturalStorminess(ticks);
        if (forced == null) {
            return natural;
        }
        final double weight = forced.weight(ticks);
        return natural + (forced.storminess() - natural) * weight;
    }

    /**
     * The weather at a time.
     *
     * @param ticks The time, in ticks with a fraction.
     * @return The conditions.
     */
    public Conditions at(double ticks) {
        final double s = storminess(ticks);
        final float cover =
                LEAST_COVER + (1 - LEAST_COVER) * (float) smoothstep(CLOUDS_FROM, CLOUDS_TO, s);
        final float falling = (float) smoothstep(RAIN_FROM, RAIN_TO, s);
        final float storm = (float) smoothstep(STORM_FROM, STORM_TO, s);
        final float speed = CALM_WIND + WIND_RISE * (float) s + STORM_WIND * storm;
        final double turn = valueNoise(seed + 2, ticks / WIND_PERIOD) * WIND_TURNS * 2 * Math.PI;
        final float direction = (float) Math.IEEEremainder(turn, 2 * Math.PI);
        return new Conditions(s, cover, falling, storm, speed, direction);
    }

    /**
     * Smooth 1D value noise: a value from 0 to 1 at each whole number, from the seed, eased
     * between.
     *
     * @param seed The seed.
     * @param at Where, in whole-number steps.
     * @return 0 to 1.
     */
    static double valueNoise(long seed, double at) {
        final double floor = Math.floor(at);
        final long index = (long) floor;
        double t = at - floor;
        t = t * t * (3 - 2 * t);
        final double low = unit(seed, index);
        final double high = unit(seed, index + 1);
        return low + (high - low) * t;
    }

    /**
     * A number from 0 up to 1 from a seed and an index.
     *
     * @param seed The seed.
     * @param index The index.
     * @return The number.
     */
    private static double unit(long seed, long index) {
        return (WorldgenHash.combine(seed, index) >>> 11) * 0x1.0p-53;
    }

    /**
     * Hermite easing between two edges.
     *
     * @param from Where it starts rising.
     * @param to Where it reaches 1.
     * @param x The value.
     * @return 0 to 1.
     */
    static double smoothstep(double from, double to, double x) {
        final double t = Math.clamp((x - from) / (to - from), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** What falls from the clouds in a place. */
    public enum Falling {
        /** Rain. */
        RAIN,
        /** Snow, which settles on the ground. */
        SNOW,
        /** Nothing: a dry place, where clouds pass without rain. */
        NONE
    }

    /**
     * Which biomes get snow and which get nothing, by their climates, so the server and clients
     * agree on what falls where.
     *
     * @param snowy The biomes where snow falls instead of rain.
     * @param dry The biomes where nothing falls.
     */
    public record Climates(@NonNull Set<String> snowy, @NonNull Set<String> dry) {

        /** No snow anywhere and no dry places: rain everywhere. */
        public static final Climates RAIN_EVERYWHERE = new Climates(Set.of(), Set.of());

        /** The climate parameter biomes give temperature by. */
        public static final String TEMPERATURE = "temperature";

        /** The climate parameter biomes give rainfall by. */
        public static final String PRECIPITATION = "precipitation";

        /**
         * Snow falls in a biome whose temperature range ends at or below this: a biome found only
         * in the cold, as the cold biomes are.
         */
        public static final float SNOW_BELOW = -0.3f;

        /** Nothing falls in a biome whose rainfall range ends at or below this: deserts. */
        public static final float DRY_BELOW = -0.35f;

        /** Copy the sets. */
        public Climates {
            snowy = Set.copyOf(snowy);
            dry = Set.copyOf(dry);
        }

        /**
         * The climates of some biomes, from the ranges they are chosen by.
         *
         * @param biomes The biomes.
         * @return Which get snow and which nothing.
         */
        public static Climates of(@NonNull Collection<Biome> biomes) {
            final Set<String> snowy = new HashSet<>();
            final Set<String> dry = new HashSet<>();
            for (Biome biome : biomes) {
                final ParameterRange temperature = biome.climate().get(TEMPERATURE);
                if (temperature != null && temperature.max() <= SNOW_BELOW) {
                    snowy.add(biome.id());
                }
                final ParameterRange rain = biome.climate().get(PRECIPITATION);
                if (rain != null && rain.max() <= DRY_BELOW) {
                    dry.add(biome.id());
                }
            }
            return new Climates(snowy, dry);
        }

        /**
         * The climates from sent lists.
         *
         * @param snowy The snowy biomes.
         * @param dry The dry biomes.
         * @return The climates.
         */
        public static Climates of(@NonNull List<String> snowy, @NonNull List<String> dry) {
            return new Climates(new HashSet<>(snowy), new HashSet<>(dry));
        }

        /**
         * What falls in a biome when it rains.
         *
         * @param biome The biome's ID.
         * @return Rain, snow or nothing.
         */
        public Falling in(@NonNull String biome) {
            if (dry.contains(biome)) {
                return Falling.NONE;
            }
            return snowy.contains(biome) ? Falling.SNOW : Falling.RAIN;
        }
    }
}
