#ifndef PCG_GLSL
#define PCG_GLSL

// A well mixed 32 bit hash (PCG, as Jarzynski and Olano 2020 recommend)
uint pcg(uint value)
{
    uint state = value * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

// A hash as a number from 0 to 1, from its high bits, which a float holds exactly
float hashToUnit(uint hash)
{
    return float(hash >> 8) / 16777216.0;
}

// A number from 0 to 1 from a hash, advancing it
float pcgRandom(inout uint seed)
{
    seed = pcg(seed);
    return hashToUnit(seed);
}

#endif
