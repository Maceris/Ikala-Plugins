#ifndef WATER_CONSTANTS_GLSL
#define WATER_CONSTANTS_GLSL

// The water stage's push constants, which its vertex and fragment shaders share, see WaterRender
// and ShaderBindings.Water. Include after water.glsl, and with WATER_TRACED after rt_scene.glsl.

layout(push_constant) uniform Constants {
    WaterTileList tileList;
    WaveClimateList climateList;
    WaveProfileList profileList;
    // The wave amplitude grid, as this frame's step left it
    WaveGridList gridList;
    // The drawn area, in pixels
    vec2 screenSize;
    // The scene's color and depth behind the water, bindless
    int behindColorIndex;
    int behindDepthIndex;
    // A calm surface's roughness, for the sun's highlight and the sky's reflection
    float roughness;
    // How wide a pixel is seen from the camera, in radians
    float pixelAngle;
    // The grid's corner relative to the camera, in meters, and in world cells
    vec2 gridCorner;
    ivec2 gridCornerCell;
    // The ripples' climate, and nonzero if the grid has been stepped this frame
    int rippleClimate;
    int gridOn;
    // The waves' time, in seconds, kept to a few flow cycles, and the frame's number, which picks
    // between depths and flow phases where a pixel is drawn from one
    float waveTime;
    uint frame;
    // Seconds kept to WATER_SHEET_TIME_PERIOD, for falling sheets, and the camera's place along x
    // and z kept to WATER_PATTERN_WRAP, which patterns fixed in the world are drawn from
    float sheetTime;
    vec2 cameraWrap;
    // Nonzero if the camera is under water, which then sees surfaces and sides from inside
    int underWater;
#ifdef WATER_TRACED
    // The scene, for Ultra quality's reflections, see rt_scene.glsl, and the light tree's top
    // for lights at their hits, TRACED_NO_TREE for none
    RtGeometry geometry;
    uint tracedLightRoot;
#endif
};

#endif
