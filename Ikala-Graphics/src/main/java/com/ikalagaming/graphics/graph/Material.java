package com.ikalagaming.graphics.graph;

import com.ikalagaming.graphics.TextureHandle;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * A material for rendering that defines color and textures for a mesh. Based on the Disney
 * Principled BRDF.
 */
@Getter
@Setter
public class Material {
    /** The default color to use when unspecified. */
    public static final Vector4f DEFAULT_COLOR = new Vector4f(1.0f, 1.0f, 1.0f, 1.0f);

    /** How deep, in meters, a press reaches the full pressed look unless set. */
    public static final float DEFAULT_PRESSED_DEPTH = 0.05f;

    /** How many glinting facets a square meter holds unless set. */
    public static final float DEFAULT_GLINT_DENSITY = 100_000f;

    /** How many fur strands grow across the texture's width unless set. */
    public static final float DEFAULT_FUR_DENSITY = 256f;

    /** How wide a fur strand is at its root, against the room it has, unless set. */
    public static final float DEFAULT_FUR_THICKNESS = 0.6f;

    /** How far fur strands' tips lean along the comb, against their length, unless set. */
    public static final float DEFAULT_FUR_LEAN = 0.4f;

    /** What the fur's color is multiplied by at its roots, linear, unless set. */
    public static final float DEFAULT_FUR_ROOT_TINT = 0.4f;

    /** The surface color of the material, usually this would be a texture. */
    private final Vector4f baseColor;

    /**
     * The degree of anisotropy, controls the aspect ratio of the specular highlight. 0 is
     * isotropic, 1 is maximally anisotropic.
     */
    private float anisotropic;

    /**
     * A special-purpose secondary specular lobe for representing a clearcoat layer. This represents
     * a polyurethane coating, and the value controls the strength. When set to 0, the layer is
     * disabled.
     */
    private float clearcoat;

    /**
     * Controls glossiness of the clearcoat, where 0 is a satin appearance and 1 is a glossy one.
     */
    private float clearcoatGloss;

    /**
     * How metallic the substance is. 0 is dielectric, 1 is metallic, values in between linearly
     * blend between the two. Metallic substances have no diffuse component and have tinted specular
     * (the base color).
     */
    private float metallic;

    /** Surface roughness, for both diffuse and specular. */
    private float roughness;

    /** Grazing component, generally for cloth. */
    private float sheen;

    /** Amount to tint sheen towards the base color. */
    private float sheenTint;

    /**
     * Incident specular amount. Corresponds to index of refraction values in the range [1.0, 1.8].
     */
    private float specular;

    /** Tints incident specular towards the base color. Grazing specular is still un-tinted. */
    private float specularTint;

    /** Simulates local subsurface scattering with an approximation. */
    private float subsurface;

    /** The handle for the normal map texture, which might be null. */
    private TextureHandle normalMap;

    /** The handle for the texture, which might be null. */
    private TextureHandle texture;

    /**
     * Packed occlusion (red), roughness (green) and metalness (blue), linear, as glTF and Bistro
     * pack them, or null for none. Where set, its roughness and metalness stand in for the
     * material's, and if {@link #packedOcclusion} is set, its red dims the ambient light.
     */
    private TextureHandle occlusionRoughnessMetal;

    /**
     * Whether {@link #occlusionRoughnessMetal}'s red channel is occlusion. Some packed maps leave
     * it unused, like Bistro's, which hold 0 there and would black out the ambient light.
     */
    private boolean packedOcclusion;

    /** The light the surface gives off, as an sRGB texture times {@link #emissive}, or null. */
    private TextureHandle emissiveMap;

    /**
     * The light the surface gives off, in linear light, in cd/m^2 (see {@link
     * com.ikalagaming.graphics.scene.LightUnits}): the color times its luminance, such as 500 for a
     * screen. Multiplies the emissive map if there is one. Black for none.
     */
    private final Vector3f emissive;

    /**
     * Whether the normal map's green channel points down the texture, as DirectX and many FBX
     * exports have it, instead of up, as OpenGL and glTF have it.
     */
    private boolean normalGreenDown;

    /**
     * Whether the normal map holds baked data: the tangent space normal's x and y in red and green,
     * roughness in blue and metalness in alpha, which stand in for the material's own, as a level
     * of detail bake writes them.
     */
    private boolean bakedData;

    /**
     * Whether, as a model's level of detail bake page, its color texture names a material and a
     * shade per texel rather than holding colors: red the shade over 2, green and blue the
     * material's index, read without filtering, so an instance's material remaps reach far baked
     * tiles. Set with {@link #bakedData}, whose data texture then holds how much the baked normals
     * agree in place of roughness.
     */
    private boolean indexedBake;

    /**
     * How the material lets light through, which decides which faces it hides when baked and how it
     * is drawn.
     */
    public enum Transparency {
        /** Solid: hides whatever is behind it. */
        OPAQUE,
        /** Holes cut out by the texture's alpha, like leaves: hides nothing. */
        CUTOUT,
        /** See-through, like glass: hides nothing except the same material behind it. */
        TRANSLUCENT
    }

    /** How the material lets light through, opaque unless set. */
    private Transparency transparency;

    /**
     * Whether level of detail projects its texture along each triangle's main axis, one repeat per
     * unit, and shades triangles flat, instead of keeping the mesh's normals and texture
     * coordinates. Suits textures laid out on a unit grid, as block faces are, whose seams at every
     * face would otherwise keep every vertex from being simplified. Off, the default, keeps them,
     * as authored meshes need.
     */
    private boolean triplanar;

    /**
     * Whether the surface is fibers, such as fur or hair, lit by the fiber model rather than the
     * Disney one: each pixel is fibers lying along the mesh's tangent, whose color is the base
     * color, whose highlight's width along them is the roughness, and how much of whose light
     * scatters between fibers is the subsurface. Off for ordinary surfaces.
     */
    private boolean fiber;

    /**
     * What the surface looks like averaged over it, linear red, green and blue, as far stand-ins
     * draw it, or null to average its texture. Set where the part of a shared texture a surface
     * shows differs from the whole, as a grass block's top and bottom variants show different parts
     * of its one texture: each says the color of its own part.
     */
    private Vector3f averageColor;

    /**
     * The material baked faces pointing up in the world are drawn with instead, such as a grass
     * block's top, or null to use this one. It must be in the material cache too.
     */
    private Material top;

    /**
     * The material baked faces pointing down in the world are drawn with instead, such as a grass
     * block's dirt bottom, or null to use this one. It must be in the material cache too.
     */
    private Material bottom;

    /**
     * What the base color is multiplied by, linear red, green and blue, where a deformable surface
     * of this material is pressed in fully, as packed snow is darker. White leaves it as it is.
     */
    private final Vector3f pressedTint;

    /**
     * How much smoother a deformable surface of this material is where pressed in fully, 0 for no
     * change to 1 for a mirror: its roughness is multiplied by one less this.
     */
    private float pressedSmoothing;

    /**
     * How deep a press reaches the full pressed look, in meters; shallower ones blend toward it.
     */
    private float pressedDepth;

    /**
     * How much of the sun's highlight comes as glints off separate facets, like snow crystals or
     * mica, 0 for a smooth highlight to 1 for only glints. Glints average out to the same light.
     */
    private float glint;

    /** How many facets that glint a square meter holds. */
    private float glintDensity;

    /**
     * How long fur growing out of the surface is, in meters, or 0 for none. Fur is drawn as a layer
     * this deep over the mesh, of strands lit by the fiber model, see {@link #fiber}; the mesh
     * under it shows where no strand is.
     */
    private float furLength;

    /**
     * How many fur strands grow across the texture's width, and as many down its height: the
     * strands sit on a grid in texture coordinates, so they are as dense as the texture's texels.
     */
    private float furDensity;

    /**
     * How wide a fur strand is at its root, against its grid cell, 0 to 1; strands taper to tips.
     */
    private float furThickness;

    /** How far fur strands' tips lean along the comb direction, against their length, 0 to 1. */
    private float furLean;

    /** What the fur's color is multiplied by at its roots, linear, fading to none at the tips. */
    private final Vector3f furRootTint;

    /**
     * The fur map, linear, or null for none: red scales the fur's length, green is how many of the
     * strands grow, and blue and alpha are the comb direction along the texture's u and v, from 0
     * to 1 for -1 to 1. Without one, fur is full length everywhere and combed along the tangent.
     */
    private TextureHandle furMap;

    /** Create a default material with no texture. */
    public Material() {
        baseColor = new Vector4f(Material.DEFAULT_COLOR);
        anisotropic = 0;
        clearcoat = 0;
        clearcoatGloss = 0;
        metallic = 0;
        roughness = 0;
        sheen = 0;
        sheenTint = 0;
        specular = 0;
        specularTint = 0;
        subsurface = 0;
        normalMap = null;
        texture = null;
        occlusionRoughnessMetal = null;
        emissiveMap = null;
        emissive = new Vector3f();
        normalGreenDown = false;
        transparency = Transparency.OPAQUE;
        top = null;
        bottom = null;
        pressedTint = new Vector3f(1, 1, 1);
        pressedSmoothing = 0;
        pressedDepth = DEFAULT_PRESSED_DEPTH;
        glint = 0;
        glintDensity = DEFAULT_GLINT_DENSITY;
        furLength = 0;
        furDensity = DEFAULT_FUR_DENSITY;
        furThickness = DEFAULT_FUR_THICKNESS;
        furLean = DEFAULT_FUR_LEAN;
        furRootTint =
                new Vector3f(DEFAULT_FUR_ROOT_TINT, DEFAULT_FUR_ROOT_TINT, DEFAULT_FUR_ROOT_TINT);
        furMap = null;
    }

    /**
     * Take another material's values: its colors, BRDF factors, transparency and flags, as a
     * material file stores them. Textures, the top and bottom variants and the level of detail bake
     * flags stay as they are.
     *
     * @param source The material to copy from.
     * @return This material.
     */
    public Material setValues(@NonNull Material source) {
        baseColor.set(source.baseColor);
        emissive.set(source.emissive);
        anisotropic = source.anisotropic;
        clearcoat = source.clearcoat;
        clearcoatGloss = source.clearcoatGloss;
        metallic = source.metallic;
        roughness = source.roughness;
        sheen = source.sheen;
        sheenTint = source.sheenTint;
        specular = source.specular;
        specularTint = source.specularTint;
        subsurface = source.subsurface;
        transparency = source.transparency;
        normalGreenDown = source.normalGreenDown;
        packedOcclusion = source.packedOcclusion;
        triplanar = source.triplanar;
        fiber = source.fiber;
        pressedTint.set(source.pressedTint);
        pressedSmoothing = source.pressedSmoothing;
        pressedDepth = source.pressedDepth;
        glint = source.glint;
        glintDensity = source.glintDensity;
        furLength = source.furLength;
        furDensity = source.furDensity;
        furThickness = source.furThickness;
        furLean = source.furLean;
        furRootTint.set(source.furRootTint);
        return this;
    }

    /**
     * Whether the surface has fur over it.
     *
     * @return True if its fur is longer than nothing.
     */
    public boolean hasFur() {
        return furLength > 0;
    }

    /**
     * The material for faces pointing up, this one unless there is a top variant.
     *
     * @return The material.
     */
    public Material forTop() {
        return top == null ? this : top;
    }

    /**
     * The material for faces pointing down, this one unless there is a bottom variant.
     *
     * @return The material.
     */
    public Material forBottom() {
        return bottom == null ? this : bottom;
    }
}
