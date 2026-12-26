package com.ikalagaming.factory.world.gen.data;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * The kinds of world generation data file, each in its own folder under {@code
 * mods/<mod>/worldgen/}.
 */
@Getter
@AllArgsConstructor
public enum Kind {
    /** Noise sources. */
    NOISE("noise"),
    /** Density functions, scalar fields over the world. */
    DENSITY("density"),
    /** Named density functions biomes are selected by. */
    PARAMETER("parameter"),
    /** A region's terrain shape and where it applies. */
    TERRAIN_STYLE("terrain_style"),
    /** Biomes. */
    BIOME("biome"),
    /** Which block goes where. */
    BLOCK_RULES("block_rules"),
    /** How open space fills with fluid. */
    FLUIDS("fluids"),
    /** Kinds of tree. */
    TREE_SPECIES("tree_species"),
    /** What placed features build. */
    FEATURE("feature"),
    /** Features, and where and how often they go. */
    PLACED_FEATURE("placed_feature"),
    /** Saved block arrangements. */
    TEMPLATE("template"),
    /** What a building is made of, block by role. */
    MATERIAL_SET("material_set"),
    /** Kinds of room: their size and what is in them. */
    ROOM("room"),
    /** Buildings put together from materials and rooms. */
    BUILDING("building"),
    /** Things built on the terrain: what they are made of and the ground they need. */
    STRUCTURE("structure"),
    /** Structures placed over a grid of cells. */
    STRUCTURE_SET("structure_set"),

    /** How what people build looks in some biomes. */
    SETTLEMENT_STYLE("settlement_style"),
    /** Kinds of road between settlements. */
    ROAD("road"),
    /** What ties a world together. */
    WORLD_TYPE("world_type");

    /** The folder the kind's files are in. */
    private final String folder;
}
