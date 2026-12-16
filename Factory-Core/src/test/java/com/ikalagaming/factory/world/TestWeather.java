package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.gen.Biome;
import com.ikalagaming.factory.world.gen.ParameterRange;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for the world's weather. */
class TestWeather {

    /** A long stretch of time to measure over, in ticks: two hundred days. */
    private static final long LONG = 200 * WorldTime.DAY_TICKS;

    /** How far apart samples are, in ticks. */
    private static final long SAMPLE = 100;

    @Test
    void testSameSeedSameWeather() {
        final Weather one = new Weather(42, null);
        final Weather two = new Weather(42, null);
        final Weather other = new Weather(43, null);
        boolean differs = false;
        for (long t = 0; t < 10 * WorldTime.DAY_TICKS; t += 1000) {
            assertEquals(one.at(t), two.at(t));
            differs |= !one.at(t).equals(other.at(t));
        }
        assertTrue(differs, "Another seed should give other weather");
    }

    @Test
    void testValuesInRange() {
        final Weather weather = new Weather(7, null);
        for (long t = 0; t < LONG; t += 777) {
            final Weather.Conditions c = weather.at(t);
            assertTrue(c.storminess() >= 0 && c.storminess() <= 1);
            assertTrue(c.cover() >= Weather.LEAST_COVER && c.cover() <= 1);
            assertTrue(c.precipitation() >= 0 && c.precipitation() <= 1);
            assertTrue(c.storm() >= 0 && c.storm() <= 1);
            assertTrue(c.windSpeed() >= Weather.CALM_WIND);
            assertTrue(Math.abs(c.windDirection()) <= Math.PI + 1e-6);
            // Rain only from a covered sky, storms only with rain
            if (c.precipitation() > 0) {
                assertTrue(c.cover() > 0.8f, "Rain under " + c.cover() + " cover");
            }
            if (c.storm() > 0) {
                assertEquals(1, c.precipitation(), 1e-6);
            }
        }
    }

    @Test
    void testRainAboutAFifthOfTheTime() {
        int raining = 0;
        int storming = 0;
        int samples = 0;
        for (long seed = 1; seed <= 4; ++seed) {
            final Weather weather = new Weather(seed, null);
            for (long t = 0; t < LONG; t += SAMPLE) {
                final Weather.Conditions c = weather.at(t);
                raining += c.precipitation() > 0 ? 1 : 0;
                storming += c.storm() > 0.5f ? 1 : 0;
                ++samples;
            }
        }
        final double rain = (double) raining / samples;
        final double storm = (double) storming / samples;
        assertTrue(rain > 0.15 && rain < 0.32, "Rain " + rain);
        assertTrue(storm > 0.01 && storm < 0.1, "Storms " + storm);
    }

    @Test
    void testChangesSlowly() {
        final Weather weather = new Weather(3, null);
        for (long t = 0; t < 20 * WorldTime.DAY_TICKS; t += 20) {
            // A second of the world's time changes the storminess very little
            assertEquals(weather.storminess(t), weather.storminess(t + 20), 0.01, "At " + t);
        }
    }

    @Test
    void testForcedBlendsInAndOut() {
        final long from = 50_000;
        final long until = 80_000;
        final Weather natural = new Weather(9, null);
        final Weather forced = natural.withForced(new Weather.Forced(1, from, until));
        assertEquals(natural.storminess(from - 1), forced.storminess(from - 1), 1e-9);
        assertEquals(1, forced.storminess(from + Weather.FORCE_BLEND_TICKS), 1e-9);
        assertEquals(1, forced.storminess(until), 1e-9);
        assertEquals(
                natural.storminess(until + Weather.FORCE_BLEND_TICKS),
                forced.storminess(until + Weather.FORCE_BLEND_TICKS),
                1e-9);
        final double halfway = forced.storminess(from + Weather.FORCE_BLEND_TICKS / 2);
        assertTrue(halfway > natural.storminess(from + Weather.FORCE_BLEND_TICKS / 2));
        assertTrue(halfway < 1);
        assertEquals(1, forced.at(until).storm(), 1e-6);
        assertEquals(
                Weather.LEAST_COVER,
                natural.withForced(new Weather.Forced(0, from, until)).at(until).cover(),
                1e-6);
    }

    @Test
    void testForcedChecked() {
        assertThrows(IllegalArgumentException.class, () -> new Weather.Forced(1.5, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Weather.Forced(0.5, 10, 1));
    }

    @Test
    void testKindsInOrder() {
        final Weather.Conditions clear = forcedAt(Weather.Kind.CLEAR);
        final Weather.Conditions cloudy = forcedAt(Weather.Kind.CLOUDY);
        final Weather.Conditions rain = forcedAt(Weather.Kind.RAIN);
        final Weather.Conditions storm = forcedAt(Weather.Kind.STORM);
        assertTrue(clear.cover() < 0.2f);
        assertEquals(0, clear.precipitation());
        assertTrue(cloudy.cover() > 0.5f);
        assertEquals(0, cloudy.precipitation());
        assertTrue(rain.precipitation() > 0.5f);
        assertEquals(0, rain.storm());
        assertEquals(1, storm.storm(), 1e-6);
        assertTrue(storm.windSpeed() > rain.windSpeed());
    }

    private static Weather.Conditions forcedAt(Weather.Kind kind) {
        final long from = 1000;
        return new Weather(5, new Weather.Forced(kind.storminess(), from, from + 100_000))
                .at(from + 10_000);
    }

    @Test
    void testWindParts() {
        final Weather.Conditions c =
                new Weather.Conditions(0.5, 0.5f, 0, 0, 10, (float) (Math.PI / 2));
        assertEquals(0, c.windX(), 1e-5);
        assertEquals(10, c.windZ(), 1e-5);
    }

    @Test
    void testSeedIsNotTheWorlds() {
        assertNotEquals(12345L, Weather.seedFor(12345L));
        assertEquals(Weather.seedFor(12345L), Weather.seedFor(12345L));
    }

    @Test
    void testClimatesFromBiomes() {
        final Biome taiga =
                new Biome(
                        "t:taiga",
                        Map.of(Weather.Climates.TEMPERATURE, new ParameterRange(-5, -0.3f)),
                        1,
                        null);
        final Biome plains =
                new Biome(
                        "t:plains",
                        Map.of(Weather.Climates.TEMPERATURE, new ParameterRange(-0.08f, 0.15f)),
                        1,
                        null);
        final Biome desert =
                new Biome(
                        "t:desert",
                        Map.of(Weather.Climates.PRECIPITATION, new ParameterRange(-5, -0.35f)),
                        1,
                        null);
        final Biome ocean = new Biome("t:ocean", Map.of(), 1, null);
        final Weather.Climates climates =
                Weather.Climates.of(List.of(taiga, plains, desert, ocean));
        assertEquals(Set.of("t:taiga"), climates.snowy());
        assertEquals(Set.of("t:desert"), climates.dry());
        assertEquals(Weather.Falling.SNOW, climates.in("t:taiga"));
        assertEquals(Weather.Falling.RAIN, climates.in("t:plains"));
        assertEquals(Weather.Falling.NONE, climates.in("t:desert"));
        assertEquals(Weather.Falling.RAIN, climates.in("t:ocean"));
        assertEquals(Weather.Falling.RAIN, climates.in("t:unknown"));
    }
}
