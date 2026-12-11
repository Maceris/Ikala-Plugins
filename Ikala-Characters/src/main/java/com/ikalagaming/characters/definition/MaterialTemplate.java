package com.ikalagaming.characters.definition;

import com.ikalagaming.characters.data.Default;
import com.ikalagaming.characters.data.Doc;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonPath;
import com.ikalagaming.characters.data.Optional;
import com.ikalagaming.characters.data.Range;

import java.util.Map;

/**
 * A kind of material, like skin, cloth or metal, and the parameters parts and designs can set on
 * it. Its textures (base color, normal, ORM and a tint mask whose channels take palette colors)
 * come with each part's mesh.
 *
 * @param id This template's ID.
 * @param params The parameters it takes.
 * @param subsurface How much light scatters under the surface, 0 to 1, as the renderer's material
 *     has it: soft, like skin or fur.
 * @param sheen How much light the surface catches at grazing angles, 0 to 1, as cloth and fur do.
 * @param sheenTint How far the sheen is tinted toward the base color, 0 to 1.
 * @author Ches Burks
 */
@Doc(
        "A kind of material, like skin, cloth or metal, and the parameters that can be set on it."
                + " Textures, including the tint mask whose channels take palette colors, come with"
                + " each part's mesh.")
public record MaterialTemplate(
        @Doc("This template's ID, like \"ikala:mat/metal\".") Id id,
        @Doc("The parameters it takes, by name, like \"roughness\".") @Optional
                Map<String, Param> params,
        @Doc(
                        "How much light scatters under the surface, 0 to 1, as the renderer's"
                                + " material has it: soft, like skin or fur.")
                @Default("0")
                float subsurface,
        @Doc("How much light the surface catches at grazing angles, 0 to 1, as cloth and fur do.")
                @Default("0")
                float sheen,
        @Doc("How far the sheen is tinted toward the base color, 0 to 1.") @Default("0")
                float sheenTint)
        implements Definition {

    /** What a parameter holds. */
    public enum ParamType {
        /** A number. */
        NUMBER,
        /** A color. */
        COLOR,
        /** On or off. */
        BOOLEAN
    }

    /**
     * One parameter.
     *
     * @param type What it holds.
     * @param range For numbers, the values allowed.
     */
    @Doc("One parameter.")
    public record Param(
            @Doc("What it holds.") ParamType type,
            @Doc("For numbers, the values allowed, as [min, max].") @Optional Range range) {
        /** The field for the range. */
        public static final String FIELD_RANGE = "range";
    }

    /** The field for the parameters. */
    public static final String FIELD_PARAMS = "params";

    /** The field for the subsurface. */
    public static final String FIELD_SUBSURFACE = "subsurface";

    /** The field for the sheen. */
    public static final String FIELD_SHEEN = "sheen";

    /** The field for the sheen's tint. */
    public static final String FIELD_SHEEN_TINT = "sheenTint";

    @Override
    public void check(Checks checks) {
        checkShare(checks, FIELD_SUBSURFACE, subsurface);
        checkShare(checks, FIELD_SHEEN, sheen);
        checkShare(checks, FIELD_SHEEN_TINT, sheenTint);
        params.forEach(
                (name, param) -> {
                    if (param.range() != null && param.type() != ParamType.NUMBER) {
                        checks.error(
                                JsonPath.field(
                                        JsonPath.field(JsonPath.at(FIELD_PARAMS), name),
                                        Param.FIELD_RANGE),
                                "Only numbers have a range");
                    }
                });
    }

    /**
     * Report a value outside 0 to 1.
     *
     * @param checks Where problems go.
     * @param field The value's field.
     * @param value The value.
     */
    private static void checkShare(Checks checks, String field, float value) {
        if (Float.isNaN(value) || value < 0 || value > 1) {
            checks.error(JsonPath.at(field), "Must be from 0 to 1");
        }
    }
}
