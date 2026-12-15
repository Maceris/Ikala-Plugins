package com.ikalagaming.graphics.benchmark;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/** The ready-made {@link GateBenchmark} runs menus offer. */
public final class GatePresets {

    /**
     * A ready-made run to pick from a menu: a world, its view distance, and the options its scene
     * takes, as the startup properties name them without the {@code ikala.benchmark.} prefix, with
     * places to look from. Weather, particle effects, fog, the water and the sky can all be changed
     * from the debug window while its world is kept, so one preset covers each kind of landscape.
     *
     * @param id What it is called in code and scripts.
     * @param name What menus show for it.
     * @param description What it shows, a line for menus.
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lod Whether to draw with level of detail.
     * @param options The scene's options, like {@code weather} or {@code fog}.
     * @param views Places to look from, the first taken when the world is ready; runs add more they
     *     find, like a lake on the hills.
     */
    public record Preset(
            @NonNull String id,
            @NonNull String name,
            @NonNull String description,
            SyntheticTerrain.@NonNull Recipe recipe,
            int radius,
            boolean lod,
            @NonNull Map<String, String> options,
            @NonNull List<GateViews.View> views) {}

    /** The physical sky, with height fog and haze, as the landscapes start. */
    private static final Map<String, String> HAZY =
            Map.of(GateOptions.PHYSICAL_SKY, "true", "fog", "0.01,0.05,20", "haze", "true");

    /** {@link #HAZY}, with the world streamed around the camera. */
    private static final Map<String, String> HAZY_STREAMED =
            Map.of(
                    GateOptions.PHYSICAL_SKY,
                    "true",
                    "fog",
                    "0.01,0.05,20",
                    "haze",
                    "true",
                    "stream",
                    "true");

    /** The quality option's value for path tracing. */
    private static final String ULTRA = "ultra";

    /** The option placing the camera, held still with {@link #HEADING} and {@link #PITCH}. */
    private static final String TURN_AT = "turnAt";

    /** The option for which way the camera faces, in degrees: 0 faces -z, 90 faces +x. */
    private static final String HEADING = "heading";

    /** The option for how far the camera looks down, in degrees. */
    private static final String PITCH = "pitch";

    /** The option fixing the exposure, as EV100, so dim scenes aren't black. */
    private static final String EXPOSURE = "exposure";

    /** The option turning the sun off, leaving the world to its lights. */
    private static final String NIGHT = "night";

    /** Where the camera stands in {@link GateRoom}: a corner, looking toward the middle. */
    private static final String IN_ROOM = "-5,3,5";

    /** The ready-made runs, in the order menus show them. */
    public static final List<Preset> PRESETS =
            List.of(
                    new Preset(
                            "island",
                            "Island",
                            "A hilly island in the sea: wind waves, a figure eight path offshore, a"
                                    + " stepped fountain, a glass wall and smoke, and a glass dome"
                                    + " on the sea floor",
                            SyntheticTerrain.Recipe.ISLAND,
                            8,
                            false,
                            Map.of(
                                    "fountain",
                                    "true",
                                    "glassTest",
                                    "true",
                                    "wind",
                                    "6,30",
                                    "loop",
                                    "infinity",
                                    "loopSpeed",
                                    "0",
                                    "seaReach",
                                    "512"),
                            List.of(
                                    new GateViews.View("Shore", 0, 6, 70, 0.15f, 0),
                                    new GateViews.View("Fountain", 0, 16, 16, 0.45f, 0),
                                    new GateViews.View("Glass and water", 0, 15, 20, 0.3f, 0),
                                    new GateViews.View("Figure eight", 0, 55, 130, 1.0f, 0),
                                    new GateViews.View("Under the sea", 0, -4, 72, -0.1f, 0))),
                    new Preset(
                            "rough-sea",
                            "Rough sea",
                            "The island in a gale, 15 m/s with a long swell, green water along its"
                                    + " coast, and the sea out a kilometer each way",
                            SyntheticTerrain.Recipe.ISLAND,
                            8,
                            false,
                            Map.of(
                                    "wind",
                                    "15,30",
                                    "swell",
                                    "2,13,60",
                                    "coastWater",
                                    "green",
                                    "seaReach",
                                    "1024",
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    "sunUp",
                                    "35"),
                            List.of(
                                    new GateViews.View("Offshore", 0, 30, 200, 0.12f, 0),
                                    new GateViews.View("From above", 0, 150, 500, 0.3f, 0),
                                    new GateViews.View("Coast", 40, 8, 90, 0.1f, 0))),
                    new Preset(
                            "hills",
                            "Hills",
                            "Rolling hills with trees, huts with glass, lakes and caves, under a"
                                    + " hazy physical sky",
                            SyntheticTerrain.Recipe.TERRAIN,
                            12,
                            false,
                            HAZY,
                            List.of()),
                    new Preset(
                            "hills-stream",
                            "Hills, streaming",
                            "The hills out to 512 m with level of detail, generated around the"
                                    + " camera as it moves: fly anywhere",
                            SyntheticTerrain.Recipe.TERRAIN,
                            32,
                            true,
                            HAZY_STREAMED,
                            List.of()),
                    new Preset(
                            "caves",
                            "Caves",
                            "Rock full of caves under a solid roof",
                            SyntheticTerrain.Recipe.CAVES,
                            8,
                            false,
                            Map.of(),
                            List.of()),
                    new Preset(
                            "glass",
                            "Glass",
                            "Walls of clear and tinted glass, many layers deep: the worst case for"
                                    + " transparency",
                            SyntheticTerrain.Recipe.GLASS,
                            8,
                            false,
                            Map.of(),
                            List.of()),
                    new Preset(
                            "jumble",
                            "Jumble",
                            "Hills of mixed block shapes, drawn with level of detail: the worst"
                                    + " case for culling and level of detail on real shapes",
                            SyntheticTerrain.Recipe.JUMBLE,
                            16,
                            true,
                            Map.of(),
                            List.of()),
                    new Preset(
                            "rt-bounce",
                            "Traced: bounce light",
                            "Ultra. A closed stone room lit only by the sun through a hole in its"
                                    + " roof: all but one patch of floor is lit by light bouncing"
                                    + " off it, the far corners by two bounces or more",
                            SyntheticTerrain.Recipe.HUTS,
                            4,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateRoom.OPTION,
                                    "bounce",
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    TURN_AT,
                                    IN_ROOM,
                                    HEADING,
                                    "40",
                                    PITCH,
                                    "12",
                                    EXPOSURE,
                                    "11"),
                            List.of()),
                    new Preset(
                            "rt-lamps",
                            "Traced: glowing blocks",
                            "Ultra. The same room closed, at night, lit only by two glowing"
                                    + " blocks and no lights: light from emissive surfaces alone",
                            SyntheticTerrain.Recipe.HUTS,
                            4,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateRoom.OPTION,
                                    "lamps",
                                    NIGHT,
                                    "true",
                                    TURN_AT,
                                    IN_ROOM,
                                    HEADING,
                                    "40",
                                    PITCH,
                                    "12",
                                    EXPOSURE,
                                    "7"),
                            List.of()),
                    new Preset(
                            "rt-lights",
                            "Traced: many lights",
                            "Ultra. Huts at night under a torch every 6 blocks, thousands of"
                                    + " lights, each shadowed by rays where it is sampled",
                            SyntheticTerrain.Recipe.HUTS,
                            8,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    NIGHT,
                                    "true",
                                    "torchGrid",
                                    "6",
                                    TURN_AT,
                                    "0,14,24",
                                    HEADING,
                                    "0",
                                    PITCH,
                                    "35",
                                    EXPOSURE,
                                    "9"),
                            List.of()),
                    new Preset(
                            "rt-media",
                            "Traced: fog and smoke",
                            "Ultra. Huts in fog under a low sun, shafts of light between them,"
                                    + " with a column of smoke, a glowing sphere and a fog bank",
                            SyntheticTerrain.Recipe.HUTS,
                            8,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    "sunUp",
                                    "20",
                                    "fog",
                                    "0.02,0.05,0",
                                    "smoke",
                                    "0,1,-12",
                                    TURN_AT,
                                    "0,5,20",
                                    HEADING,
                                    "-15",
                                    PITCH,
                                    "8"),
                            List.of()),
                    new Preset(
                            "rt-smoke",
                            "Traced: dense smoke",
                            "Ultra. A square of thick smoke emitters among the huts under a low"
                                    + " sun, thousands of overlapping balls of smoke for rays to"
                                    + " cross",
                            SyntheticTerrain.Recipe.HUTS,
                            6,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    "sunUp",
                                    "20",
                                    "denseSmoke",
                                    "0,1,-12",
                                    TURN_AT,
                                    "0,9,4",
                                    HEADING,
                                    "0",
                                    PITCH,
                                    "35"),
                            List.of()),
                    new Preset(
                            "rt-mirrors",
                            "Traced: reflections",
                            "Ultra. Rows of tori from mirror smooth to rough metal and plastic,"
                                    + " with pools of water behind them reflecting the huts",
                            SyntheticTerrain.Recipe.HUTS,
                            8,
                            false,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    "shadingTest",
                                    "2,1,-6",
                                    "water",
                                    "9,1,9",
                                    TURN_AT,
                                    "12,3,-22",
                                    HEADING,
                                    "180",
                                    PITCH,
                                    "10"),
                            List.of()),
                    new Preset(
                            "rt-far",
                            "Traced: far level of detail",
                            "Ultra. The hills out to 512 m drawn with level of detail under a low"
                                    + " sun, far hills shading each other by rays through level"
                                    + " of detail",
                            SyntheticTerrain.Recipe.HILLS,
                            32,
                            true,
                            Map.of(
                                    GateOptions.QUALITY,
                                    ULTRA,
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    "sunUp",
                                    "12",
                                    TURN_AT,
                                    "0,70,0",
                                    HEADING,
                                    "45",
                                    PITCH,
                                    "8"),
                            List.of()),
                    new Preset(
                            "clouds",
                            "Clouds",
                            "Half covered sky over the hills out to 512 m, the clouds' shadows"
                                    + " on the slopes, from any quality",
                            SyntheticTerrain.Recipe.HILLS,
                            32,
                            true,
                            Map.of(
                                    GateOptions.PHYSICAL_SKY,
                                    "true",
                                    GateOptions.CLOUDS,
                                    "0.5",
                                    "sunUp",
                                    "30",
                                    TURN_AT,
                                    "0,70,0",
                                    HEADING,
                                    "45",
                                    PITCH,
                                    "10"),
                            List.of()));

    /** Constants only. */
    private GatePresets() {}
}
