#ifndef QUATERNION_GLSL
#define QUATERNION_GLSL

// Turn a vector by a unit quaternion
vec3 rotate(vec4 q, vec3 v)
{
    vec3 t = 2.0 * cross(q.xyz, v);
    return v + q.w * t + cross(q.xyz, t);
}

// Turn a vector back by a unit quaternion
vec3 unrotate(vec4 q, vec3 v)
{
    return rotate(vec4(-q.xyz, q.w), v);
}

#endif
