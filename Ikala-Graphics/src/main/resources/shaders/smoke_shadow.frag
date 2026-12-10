#version 460
#extension GL_GOOGLE_include_directive : require

// Adds a volumetric particle's ball of smoke into a sun cascade's translucent maps, blended by
// adding, as translucent_shadow.frag adds glass: the absorbance along each line toward the sun
// through the ball, gray, and the moments of the depths it is met at, integrated through the ball
// rather than at one depth, as Smolder does for volumes, so a point inside a ball is shadowed by
// the part of it in front. The ball's density falls off as (1 - (d / r)^2)^2, see sphereProfile;
// TranslucentShadowMath.smokeMoments has the same math in Java, with tests.

// Where in the square, -1 to 1 across its radius
layout(location = 0) in vec2 inCorner;
// The cascade depth of its middle, how far the depth goes over its radius, and the absorbance of a
// line through its middle
layout(location = 1) flat in vec3 inMiddleReachAbsorbance;

// The moments of its depth, depth to the first through fourth power, times its absorbance
layout(location = 0) out vec4 outMoments;
// Its absorbance per color, then as one number, the average
layout(location = 1) out vec4 outAbsorbance;

void main() {
    // What is left of the radius squared at this distance from the middle, across the line
    float left = 1.0 - dot(inCorner, inCorner);
    if (left <= 0.0) {
        discard;
    }
    float z = inMiddleReachAbsorbance.x;
    float reach = inMiddleReachAbsorbance.y;
    // Through the middle the integral of the profile is 16/15 of the radius; off it, that times
    // left^(5/2)
    float absorbance = inMiddleReachAbsorbance.z * left * left * sqrt(left);
    if (absorbance <= 0.0) {
        discard;
    }
    // The spread of depth along the line, as moments of the profile about its middle: the second
    // over the zeroth is left / 7 of the reach squared, the fourth left^2 / 21 of its fourth power
    float second = reach * reach * left / 7.0;
    float fourth = reach * reach * reach * reach * left * left / 21.0;
    float z2 = z * z;
    outMoments = absorbance * vec4(z, z2 + second, z2 * z + 3.0 * z * second,
        z2 * z2 + 6.0 * z2 * second + fourth);
    outAbsorbance = vec4(vec3(absorbance), absorbance);
}
