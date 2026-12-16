package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.ParticleEffect;
import com.ikalagaming.graphics.scene.ParticleSamples;
import com.ikalagaming.graphics.scene.WaterBody;

import org.junit.jupiter.api.Test;

/** Tests for how the weather looks. */
class TestWeatherLook {

    private static final Weather.Conditions FAIR = new Weather.Conditions(0.3, 0.2f, 0, 0, 4, 0);

    private static final Weather.Conditions STORM =
            new Weather.Conditions(1, 1, 1, 1, 20, (float) (Math.PI / 2));

    @Test
    void testCloudsGrowInAStorm() {
        final Clouds fair = WeatherLook.clouds(FAIR);
        final Clouds storm = WeatherLook.clouds(STORM);
        assertEquals(Clouds.DEFAULT_BOTTOM, fair.bottom(), WeatherLook.HEIGHT_STEP);
        assertEquals(Clouds.DEFAULT_DENSITY, fair.density(), 1e-6);
        assertTrue(storm.bottom() < fair.bottom());
        assertTrue(storm.top() > fair.top());
        assertTrue(storm.density() > fair.density());
        assertEquals(1, storm.coverage());
        // The clouds drift with the wind, faster aloft
        assertEquals(4 * WeatherLook.CLOUD_WIND, fair.windX(), 1e-4);
        assertEquals(20 * WeatherLook.CLOUD_WIND, storm.windZ(), 1e-3);
        // Nearly the same weather gives the same clouds, so the sky isn't captured again
        assertEquals(fair, WeatherLook.clouds(new Weather.Conditions(0.3, 0.2001f, 0, 0, 4, 0)));
    }

    @Test
    void testStormSwellOnlyAtSea() {
        final WaterRenderer.Sea calm = WeatherLook.sea(FAIR);
        final WaterRenderer.Sea storm = WeatherLook.sea(STORM);
        assertEquals(0, calm.swellHeight());
        assertEquals(WeatherLook.STORM_SWELL, storm.swellHeight(), 1e-6);
        final WaterBody sea = storm.apply(WaterBody.OCEAN);
        assertEquals(20, sea.windSpeed(), 1e-6);
        assertEquals(STORM.windDirection(), sea.windDirection(), 1e-6);
        assertEquals(WeatherLook.STORM_SWELL, sea.swell().height(), 1e-6);
        assertEquals(Float.POSITIVE_INFINITY, sea.fetch());
        // A lake keeps its fetch and has no swell
        final WaterBody lake = storm.apply(WaterBody.GREEN);
        assertEquals(WaterBody.GREEN.fetch(), lake.fetch());
        assertEquals(WaterBody.Swell.NONE, lake.swell());
        assertEquals(WaterBody.Swell.NONE, calm.apply(WaterBody.OCEAN).swell());
    }

    @Test
    void testFallingEffects() {
        assertNull(WeatherLook.fallingEffect(Weather.Falling.NONE, 1, STORM));
        final ParticleEffect rain = WeatherLook.fallingEffect(Weather.Falling.RAIN, 0.5f, STORM);
        assertEquals(ParticleSamples.RAIN.getRate() * 0.5f, rain.getRate(), 1e-3);
        // Blown toward +z and falling
        assertTrue(rain.getDirection().z() > 0.5f);
        assertTrue(rain.getDirection().y() < 0);
        assertEquals(1, rain.getDirection().length(), 1e-5);
        final ParticleEffect snow = WeatherLook.fallingEffect(Weather.Falling.SNOW, 1, STORM);
        assertEquals(ParticleSamples.SNOW.getRate(), snow.getRate(), 1e-3);
        assertEquals(20 * ParticleSamples.SNOW.getDrag(), snow.getAcceleration().z(), 1e-4);
        assertEquals(ParticleSamples.SNOW.getAcceleration().y(), snow.getAcceleration().y(), 1e-6);
    }
}
