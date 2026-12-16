package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.world.Weather;

import org.junit.jupiter.api.Test;

/** Tests for putting the weather in words. */
class TestWeatherWords {

    @Test
    void testCompass() {
        // Blowing toward +x, it comes from the west
        assertEquals("west", ServerCommands.compassFrom(0));
        // Toward +z, south, it comes from the north
        assertEquals("north", ServerCommands.compassFrom((float) (Math.PI / 2)));
        assertEquals("east", ServerCommands.compassFrom((float) Math.PI));
        assertEquals("south", ServerCommands.compassFrom((float) (-Math.PI / 2)));
        assertEquals("northwest", ServerCommands.compassFrom((float) (Math.PI / 4)));
    }

    @Test
    void testDescribe() {
        assertEquals(
                "Storm, 100% cloud, wind 20 m/s from the west",
                ServerCommands.describeWeather(new Weather.Conditions(1, 1, 1, 1, 20, 0)));
        assertEquals(
                "Clear, 5% cloud, wind 2 m/s from the north",
                ServerCommands.describeWeather(
                        new Weather.Conditions(0, 0.05f, 0, 0, 2, (float) (Math.PI / 2))));
        assertEquals(
                "Cloudy, 70% cloud, wind 5 m/s from the west",
                ServerCommands.describeWeather(new Weather.Conditions(0.5, 0.7f, 0, 0, 5, 0)));
    }
}
