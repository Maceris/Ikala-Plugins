package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.DecalUse;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.FxUse;

import lombok.Setter;
import lombok.experimental.Accessors;

import java.util.List;
import java.util.Map;

/** Builds designs for tests, which only set what they are about: the rest is left empty. */
@Setter
@Accessors(fluent = true)
public final class DesignBuilder {
    private Id id = Id.parse("ikala:design/test");
    private Id plan = Id.parse("ikala:biped");
    private String variant = "male";
    private Id style;
    private Map<String, List<Float>> sliders = Map.of();
    private Map<String, Id> parts = Map.of();
    private Map<String, Id> layers = Map.of();
    private Id palette;
    private Map<String, Color> colors = Map.of();
    private List<FxUse> fx = List.of();
    private DecalUse decal;
    private Map<String, Id> extensions = Map.of();

    /**
     * Start from everything another design has.
     *
     * @param design The design.
     * @return The builder.
     */
    public static DesignBuilder from(Design design) {
        return new DesignBuilder()
                .id(design.id())
                .plan(design.plan())
                .variant(design.variant())
                .style(design.style())
                .sliders(design.sliders())
                .parts(design.parts())
                .layers(design.layers())
                .palette(design.palette())
                .colors(design.colors())
                .fx(design.fx())
                .decal(design.decal())
                .extensions(design.extensions());
    }

    /**
     * Make the design.
     *
     * @return The design.
     */
    public Design build() {
        return new Design(
                id,
                plan,
                variant,
                style,
                sliders,
                parts,
                layers,
                palette,
                colors,
                fx,
                decal,
                extensions);
    }
}
