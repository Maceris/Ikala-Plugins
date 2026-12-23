package com.ikalagaming.characters.definition;

import com.ikalagaming.characters.data.Default;
import com.ikalagaming.characters.data.Doc;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonPath;
import com.ikalagaming.characters.data.Optional;
import com.ikalagaming.characters.data.Range;
import com.ikalagaming.characters.data.Vec3;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A rig plus everything the editor and animation need: variants, body slots, clothing layers,
 * sockets, extension chains, sliders and IK setup. Plans are the unit of reuse, so any part or clip
 * made for a plan works on every character of that plan.
 *
 * @param id This plan's ID.
 * @param rig The rig it is built on.
 * @param variants Its variants, like male and female.
 * @param slots Its body slots.
 * @param layers Its clothing and armor layers.
 * @param sockets Its attach points.
 * @param equipment Its equipment slots, which items go in.
 * @param extensions Its optional bone chains.
 * @param sliders The sliders it uses, by ID pattern.
 * @param channels Palette channels beyond the standard ones.
 * @param exclusiveTags Tags a character wears at most one part of each.
 * @param forms Shapes clothing is fitted to, thinnest first.
 * @param boneGroups Named sets of bones, for animation masks.
 * @param ik IK setup.
 * @param collision How its collision capsule is placed.
 * @author Ches Burks
 */
@Doc(
        "A rig plus the variants, body slots, clothing layers, sockets, extension chains, sliders"
                + " and IK setup built on it. Any part or clip made for a plan works on every"
                + " character of that plan.")
public record BodyPlan(
        @Doc("This plan's ID, like \"ikala:biped\".") Id id,
        @Doc("The rig it is built on.") Id rig,
        @Doc("Its variants, like male and female, which share the rig's bones.")
                List<Variant> variants,
        @Doc("Body slots, which body parts fill, joined at seam rings.") @Optional List<Slot> slots,
        @Doc("Clothing and armor layers, which overlap body slots and hide what they cover.")
                @Optional
                List<Layer> layers,
        @Doc("Attach points for accessories and held items.") @Optional List<Socket> sockets,
        @Doc(
                        "Equipment slots, which gameplay items go in, each drawn in a layer or held"
                                + " in a socket. Earlier slots' item styles come first.")
                @Optional
                List<EquipmentSlot> equipment,
        @Doc("Optional bone chains, like a tail, wings or a cape.") @Optional
                List<Extension> extensions,
        @Doc(
                        "The sliders it uses, as IDs or patterns ending in *, like"
                                + " \"ikala:slider/biped/*\".")
                @Optional
                List<String> sliders,
        @Doc(
                        "Palette channels beyond the standard ones (skin, eyes, hair, primary,"
                                + " secondary, tertiary, accent), like \"fur\".")
                @Optional
                List<String> channels,
        @Doc(
                        "Tags a character wears at most one part of each, like \"cloth\" for"
                                + " long coats, capes and robes, or \"backDetail\" for wings,"
                                + " jetpacks and backpacks. The last one put on takes the others"
                                + " off.")
                @Optional
                List<String> exclusiveTags,
        @Doc(
                        "Shapes clothing is fitted to, thinnest first: shells over the body, each"
                                + " a share of every slot's radius out, like \"tight\" at 0 and"
                                + " \"bulky\" at 0.45. A body part names the thinnest its surface"
                                + " fits in; on a clothed slot it must fit in the thickest unless"
                                + " clothing can't go over it.")
                @Optional
                List<Form> forms,
        @Doc(
                        "Places a design's decal can go, like \"chest\": a box fixed to a bone at"
                                + " rest that art is projected through onto the parts covering"
                                + " its slots.")
                @Optional
                List<DecalPlace> decals,
        @Doc("Named sets of bones, for masking animation layers, like \"upperBody\".") @Optional
                Map<String, List<String>> boneGroups,
        @Doc("IK setup.") @Optional Ik ik,
        @Doc("How the collision capsule is placed.") @Optional Collision collision)
        implements Definition {

    /** The start of the problem message for a body slot the plan doesn't have. */
    public static final String NO_BODY_SLOT = "The plan has no body slot '";

    /** The field for the rig. */
    public static final String FIELD_RIG = "rig";

    /** The field for the variants. */
    public static final String FIELD_VARIANTS = "variants";

    /** The field for the body slots. */
    public static final String FIELD_SLOTS = "slots";

    /** The field for the layers. */
    public static final String FIELD_LAYERS = "layers";

    /** The field for the sockets. */
    public static final String FIELD_SOCKETS = "sockets";

    /** The field for the extension chains. */
    public static final String FIELD_EXTENSIONS = "extensions";

    /** The field for the equipment slots. */
    public static final String FIELD_EQUIPMENT = "equipment";

    /** The field for the slider patterns. */
    public static final String FIELD_SLIDERS = "sliders";

    /** The field for the extra palette channels. */
    public static final String FIELD_CHANNELS = "channels";

    /** The field for the clothing forms. */
    public static final String FIELD_FORMS = "forms";

    /** The field for the decal places. */
    public static final String FIELD_DECALS = "decals";

    /** The field for the exclusive tags. */
    public static final String FIELD_EXCLUSIVE_TAGS = "exclusiveTags";

    /** The field for the bone groups. */
    public static final String FIELD_BONE_GROUPS = "boneGroups";

    /** The field for the IK setup. */
    public static final String FIELD_IK = "ik";

    /** The field for the collision capsule. */
    public static final String FIELD_COLLISION = "collision";

    /** How the names of right side chains, slots and sockets end. */
    public static final String RIGHT_SIDE = ".R";

    /**
     * A variant, which shares the plan's bones with its own proportions and limits.
     *
     * @param id The variant's name.
     * @param tags Tags of the parts it allows, or empty to allow any.
     * @param sliders Slider defaults and ranges that differ from the slider's own.
     * @param parts The part each body slot or layer starts with, by slot or layer name.
     * @param radii Its body slots' radii, in meters, where they differ from the reference body's.
     */
    @Doc("A variant, sharing the plan's bones with its own proportions and limits.")
    public record Variant(
            @Doc("The variant's name, like \"female\".") String id,
            @Doc("Parts must have one of these tags to be used on it. Empty allows any part.")
                    @Optional
                    List<String> tags,
            @Doc("Slider settings for this variant, by slider ID.") @Optional
                    Map<String, SliderSetting> sliders,
            @Doc(
                            "The part each body slot or layer starts with, by slot or layer name,"
                                    + " which designs that leave a slot out fall back to. Slots"
                                    + " left out here start empty.")
                    @Optional
                    Map<String, Id> parts,
            @Doc(
                            "Its body slots' radii, in meters, where they differ from the plan's"
                                    + " reference body's.")
                    @Optional
                    Map<String, Float> radii) {
        /** The field for the slider settings. */
        public static final String FIELD_SLIDERS = "sliders";

        /** The field for the slot radii. */
        public static final String FIELD_RADII = "radii";

        /**
         * A variant with the reference body's slot radii.
         *
         * @param id The variant's name.
         * @param tags Tags of the parts it allows, or empty to allow any.
         * @param sliders Slider defaults and ranges that differ from the slider's own.
         * @param parts The part each body slot or layer starts with, by slot or layer name.
         */
        public Variant(
                String id,
                List<String> tags,
                Map<String, SliderSetting> sliders,
                Map<String, Id> parts) {
            this(id, tags, sliders, parts, Map.of());
        }

        /** The field for the default parts. */
        public static final String FIELD_PARTS = "parts";

        /**
         * Whether a part may be used on this variant, by its tags.
         *
         * @param part The part.
         * @return True if the variant allows any part, or the part has one of its tags.
         */
        public boolean allows(@NonNull Part part) {
            return tags.isEmpty() || part.tags().stream().anyMatch(tags::contains);
        }

        /**
         * The values a slider may take on this variant: its own range for a context, narrowed by
         * the variant's setting for it.
         *
         * @param slider The slider.
         * @param context The context, like "player".
         * @return The range.
         */
        public Range range(@NonNull Slider slider, @NonNull String context) {
            Range own = slider.range(context);
            SliderSetting setting = sliders.get(slider.id().toString());
            if (setting == null || setting.range() == null) {
                return own;
            }
            return new Range(
                    Math.max(own.min(), setting.range().min()),
                    Math.min(own.max(), setting.range().max()));
        }
    }

    /**
     * A variant's setting for one slider.
     *
     * @param initial The value it starts at.
     * @param range The values allowed, within the slider's own.
     */
    @Doc("A variant's setting for one slider.")
    public record SliderSetting(
            @Doc("The value it starts at.") @Default("0") float initial,
            @Doc("The values allowed, as [min, max], within the slider's own.") @Optional
                    Range range) {}

    /**
     * A body slot, which one body part fills.
     *
     * @param id The slot's name.
     * @param bones The bones a part in this slot may weight.
     * @param seams The seam rings at its edges.
     * @param mirrorOf The slot on the other side.
     * @param optional Whether it may be left empty, like a tail.
     * @param clothed Whether clothing goes over its body parts, so they are held to the clothing
     *     forms.
     * @param radius How thick it is on the rig's reference body: the median distance of its surface
     *     from its long axis, in meters, which forms and clothing are shares of.
     */
    @Doc("A body slot, which one body part fills.")
    public record Slot(
            @Doc("The slot's name, like \"lowerArm.L\".") String id,
            @Doc("The bones a part in this slot may weight.") List<String> bones,
            @Doc("The seam rings at its edges, shared with neighboring slots.") @Optional
                    List<String> seams,
            @Doc("The matching slot on the other side, for mirrored parts.") @Optional
                    String mirrorOf,
            @Doc("Whether the slot may be left empty, like a tail.") @Default("false")
                    boolean optional,
            @Doc(
                            "Whether clothing goes over its body parts, like a torso or a leg but"
                                    + " not a hand, so they must fit in the thickest clothing form"
                                    + " unless clothing can't go over them.")
                    @Default("false")
                    boolean clothed,
            @Doc(
                            "How thick it is on the rig's reference body: the median distance of"
                                    + " its surface from its long axis, in meters. Clothing forms"
                                    + " and how far clothing stands out are shares of it.")
                    @Default("0")
                    float radius) {
        /** The field for the bones. */
        public static final String FIELD_BONES = "bones";

        /** The field for the radius. */
        public static final String FIELD_RADIUS = "radius";

        /** The field for the mirrored slot. */
        public static final String FIELD_MIRROR_OF = "mirrorOf";

        /** The side facing the body's front; for a foot, its sole. */
        public static final String VENTRAL = "ventral";

        /** The side facing the body's back; for a foot, its top. */
        public static final String DORSAL = "dorsal";

        /** For a slot with a mirrored twin, the side away from the body's middle plane. */
        public static final String LATERAL = "lateral";

        /** For a slot with a mirrored twin, the side toward the body's middle plane. */
        public static final String MEDIAL = "medial";

        /** For a slot on the body's middle line, the character's left. */
        public static final String LEFT = "left";

        /** For a slot on the body's middle line, the character's right. */
        public static final String RIGHT = "right";

        /** The sides round a slot with a mirrored twin, like an arm. */
        public static final List<String> PAIRED_SIDES = List.of(VENTRAL, DORSAL, LATERAL, MEDIAL);

        /** The sides round a slot on the body's middle line, like the torso. */
        public static final List<String> MIDDLE_SIDES = List.of(VENTRAL, DORSAL, LEFT, RIGHT);

        /**
         * The four sides round this slot's long axis that body parts' standoffs and layers' form
         * targets are split into, so a lump on one side of a limb pushes clothing out on that side
         * only.
         *
         * @return Ventral and dorsal, then lateral and medial for a slot with a mirrored twin, else
         *     left and right.
         */
        public List<String> sides() {
            return mirrorOf != null ? PAIRED_SIDES : MIDDLE_SIDES;
        }
    }

    /**
     * A clothing or armor layer.
     *
     * @param id The layer's name.
     * @param covers The body slots it covers.
     * @param order Where it stacks; higher goes over lower.
     * @param standoff How far its clothing usually stands out from the body part under it, as a
     *     share of each slot's radius, so accessories resting on a slot it covers sit on it; a part
     *     can give its own.
     * @param reach The furthest out its clothing may stand from the body part under it, as a share
     *     of each slot's radius, so layers over it cover it; null for no limit.
     */
    @Doc("A clothing or armor layer.")
    public record Layer(
            @Doc("The layer's name, like \"gloves\".") String id,
            @Doc("The body slots it covers.") @Optional List<String> covers,
            @Doc("Where it stacks; higher goes over lower, like shirt 10 < jacket 20.")
                    @Default("0")
                    int order,
            @Doc(
                            "How far its clothing usually stands out from the body part under it,"
                                    + " as a share of each slot's radius, so accessories resting on"
                                    + " a slot it covers sit on it. A part can give its own.")
                    @Default("0")
                    float standoff,
            @Doc(
                            "The furthest out its clothing may stand from the body part under it,"
                                    + " as a share of each slot's radius, so the layers over it"
                                    + " cover it. Left out, there is no limit.")
                    @Optional
                    Float reach) {
        /** The field for the covered slots. */
        public static final String FIELD_COVERS = "covers";

        /** The field for the standoff. */
        public static final String FIELD_STANDOFF = "standoff";

        /** The field for the reach. */
        public static final String FIELD_REACH = "reach";
    }

    /**
     * An attach point.
     *
     * @param id The socket's name.
     * @param bone The bone it is on.
     * @param max How many items it holds.
     * @param type Its type tag, which items fit by.
     * @param rests The body slot accessories on it rest on, and which way they move out from it, or
     *     null if they stay where they are fitted.
     */
    @Doc("An attach point.")
    public record Socket(
            @Doc("The socket's name, like \"back\".") String id,
            @Doc("The bone it is on, like \"socket.back\".") String bone,
            @Doc("How many items it holds at once.") @Default("1") int max,
            @Doc("Its type tag, which items fit by, like \"grip.1h\" or \"back.large\".") @Optional
                    String type,
            @Doc(
                            "The body slot accessories on it rest on, and which way they move out"
                                    + " as the part and clothing there stand further out than the"
                                    + " reference body they were fitted on. Left out, they stay put.")
                    @Optional
                    Rest rests,
            @Doc(
                            "A shape bone of the rig whose scale accessories on it follow, like"
                                    + " \"face.cranium\" for a hat, so a hat grows and rises with the"
                                    + " head size slider as the skull under it does. Shape scales"
                                    + " otherwise pass to no other bone. The socket must be on a socket"
                                    + " bone of its own, or everything on its bone would follow.")
                    @Optional
                    String follows) {
        /** The field for the bone. */
        public static final String FIELD_BONE = "bone";

        /** The field for the item count. */
        public static final String FIELD_MAX = "max";

        /** The field for the resting place. */
        public static final String FIELD_RESTS = "rests";

        /** The field for the followed shape bone. */
        public static final String FIELD_FOLLOWS = "follows";
    }

    /**
     * Where accessories on a socket rest on the body.
     *
     * @param slot The body slot they rest on.
     * @param out Which way they move out from it, in the character's space at rest (x across, y up,
     *     z forward); its length doesn't matter.
     * @param grows The character's axes, of x, y and z, along which they grow as far as the body
     *     part there is wider than the reference body; empty for none.
     */
    @Doc("Where accessories on a socket rest on the body.")
    public record Rest(
            @Doc("The body slot they rest on, like \"torso\".") String slot,
            @Doc(
                            "Which way they move out from it, in the character's space at rest:"
                                    + " x across, y up, z forward, like [0, 0, -1] for the back.")
                    Vec3 out,
            @Doc(
                            "The character's axes, of \"x\", \"y\" and \"z\", along which they"
                                    + " grow as far as the body part there is wider than the"
                                    + " reference body, like [\"x\", \"z\"] for hats. Left out,"
                                    + " they don't grow.")
                    @Optional
                    List<String> grows) {
        /** The axes a rest may grow along. */
        public static final List<String> AXES = List.of("x", "y", "z");

        /** The field for the axes it grows along. */
        public static final String FIELD_GROWS = "grows";

        /** The field for the slot. */
        public static final String FIELD_SLOT = "slot";

        /** The field for the direction. */
        public static final String FIELD_OUT = "out";
    }

    /**
     * A gameplay equipment slot: where an item in it is drawn on this plan.
     *
     * @param id The slot's name.
     * @param layer The layer items in it are drawn in, or null for held items.
     * @param sockets The sockets or socket types items in it can be held in.
     * @param slots The body slots items in it can take the place of, like the foot slots for boots
     *     or the head slot for a closed helmet.
     */
    @Doc("An equipment slot, like \"head\" or \"mainHand\", and where its items are drawn.")
    public record EquipmentSlot(
            @Doc("The slot's name, like \"mainHand\".") String id,
            @Doc("The layer items in it are drawn in, like \"helmet\".") @Optional String layer,
            @Doc(
                            "The sockets, or socket types, items in it can be held in, like"
                                    + " \"grip.R\" or \"back.large\".")
                    @Optional
                    List<String> sockets,
            @Doc(
                            "The body slots items in it can take the place of, like \"foot.L\" and"
                                    + " \"foot.R\" for boots, or \"head\" for a closed helmet.")
                    @Optional
                    List<String> slots) {
        /** The field for the layer. */
        public static final String FIELD_LAYER = "layer";

        /** The field for the body slots. */
        public static final String FIELD_SLOTS = "slots";

        /** The field for the sockets. */
        public static final String FIELD_SOCKETS = "sockets";
    }

    /**
     * A shape clothing is fitted to: a shell over the body, a share of each slot's radius out.
     *
     * @param id The form's name, like "bulky".
     * @param share How far out from the body the shell is, as a share of each slot's radius.
     */
    @Doc("A shape clothing is fitted to: a shell over the body, a share of each slot's radius out.")
    public record Form(
            @Doc("The form's name, like \"bulky\".") String id,
            @Doc("How far out from the body its shell is, as a share of each slot's radius.")
                    float share) {
        /** The field for the share. */
        public static final String FIELD_SHARE = "share";
    }

    /**
     * A place a design's decal can go: a box fixed to a bone at rest, facing the character's front,
     * that art is projected through onto the parts filling or covering its slots.
     *
     * @param id The place's name, like "chest".
     * @param bone The bone the box is fixed to.
     * @param offset Where the box's middle is from the bone, in the character's space at rest, in
     *     meters, or null for the bone itself.
     * @param size The art's width and height, in meters.
     * @param depth How deep the box is, front to back, in meters: enough for the thickest clothing
     *     over the place, but not the body's back.
     * @param covers The body slots whose parts, and the layers over which, show the decal.
     */
    @Doc(
            "A place a design's decal can go: a box fixed to a bone at rest, facing the"
                    + " character's front, that art is projected through.")
    public record DecalPlace(
            @Doc("The place's name, like \"chest\".") String id,
            @Doc("The bone the box is fixed to, like \"chest\".") String bone,
            @Doc(
                            "Where the box's middle is from the bone, in the character's space at"
                                    + " rest, in meters.")
                    @Optional
                    Vec3 offset,
            @Doc("The art's width and height, in meters.") float size,
            @Doc(
                            "How deep the box is, front to back, in meters: enough for the"
                                    + " thickest clothing, not the body's back.")
                    float depth,
            @Doc(
                            "The body slots whose parts, and the layers covering which, show the"
                                    + " decal, like [\"torso\"].")
                    List<String> covers) {
        /** The field for the bone. */
        public static final String FIELD_BONE = "bone";

        /** The field for the size. */
        public static final String FIELD_SIZE = "size";

        /** The field for the depth. */
        public static final String FIELD_DEPTH = "depth";

        /** The field for the covered slots. */
        public static final String FIELD_COVERS = "covers";

        /**
         * The offset, zero if none was given.
         *
         * @return The offset.
         */
        public Vec3 offsetOrZero() {
            return offset == null ? Vec3.ZERO : offset;
        }
    }

    /**
     * Find a decal place.
     *
     * @param name The place's name.
     * @return The place, or null if the plan has none by that name.
     */
    public DecalPlace decalPlace(@NonNull String name) {
        return decals.stream().filter(d -> d.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Where a form comes in the plan's forms, thinnest first.
     *
     * @param id The form's name.
     * @return Its position, or -1 if the plan has no such form.
     */
    public int formIndex(String id) {
        for (int i = 0; i < forms.size(); ++i) {
            if (forms.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * An optional chain of bones.
     *
     * @param id The chain's name.
     * @param root The bone it hangs from.
     * @param bones Its bones, from the root outward.
     * @param spring How it moves on its own when clips leave it out, or null to hold its pose.
     * @param wing For a wing, how it folds, flaps and glides, or null if it isn't one.
     */
    @Doc("An optional bone chain, skipped when no part uses it.")
    public record Extension(
            @Doc("The chain's name, like \"cape\".") String id,
            @Doc("The bone it hangs from.") String root,
            @Doc("Its bones, from the root outward, each the next one's parent.")
                    List<String> bones,
            @Doc(
                            "How it swings on its own, following the pose clips give it. Left"
                                    + " out, it holds its pose.")
                    @Optional
                    Spring spring,
            @Doc("For a wing: how it folds, flaps and glides, from its pose at rest, spread.")
                    @Optional
                    WingPoses wing) {
        /** The field for the bones. */
        public static final String FIELD_BONES = "bones";

        /** The field for the spring. */
        public static final String FIELD_SPRING = "spring";

        /** The field for the wing poses. */
        public static final String FIELD_WING = "wing";

        /**
         * A chain that holds its pose.
         *
         * @param id The chain's name.
         * @param root The bone it hangs from.
         * @param bones Its bones, from the root outward.
         */
        public Extension(String id, String root, List<String> bones) {
            this(id, root, bones, null, null);
        }

        /**
         * Whether this chain is the right side of a pair, whose wing angles are the left's
         * mirrored.
         *
         * @return True if its name ends in ".R".
         */
        public boolean rightSide() {
            return id.endsWith(RIGHT_SIDE);
        }
    }

    /**
     * How an extension chain swings: each joint is pulled toward where clips pose it, falls, slows,
     * trails behind as the character moves, and keeps out of the body's capsules.
     *
     * @param stiffness How hard each joint is pulled toward its posed place, per second squared.
     * @param damping How much of its speed each joint loses each second.
     * @param gravity How much gravity pulls it, as a share of Earth's.
     * @param drag How much moving forward pushes it back, per second: the push is the character's
     *     speed times this.
     * @param colliders Capsules around the body it keeps out of.
     * @param bend How hard each joint is pulled straight, toward the bend clips pose there, per
     *     second squared: a stiffer chain spreads a bend over the joints near it, as cloth does
     *     over a tail, rather than folding at one.
     */
    @Doc(
            "How a chain swings on its own: each joint is pulled toward where clips pose it, falls,"
                    + " slows, trails behind as the character moves, and keeps out of the body.")
    public record Spring(
            @Doc("How hard each joint is pulled toward where clips pose it, per second squared.")
                    @Default("40")
                    float stiffness,
            @Doc("How much of its speed each joint loses each second.") @Default("6") float damping,
            @Doc("How much gravity pulls it, as a share of Earth's.") @Default("1") float gravity,
            @Doc(
                            "How much moving forward pushes it back, per second: the push is the"
                                    + " character's speed times this.")
                    @Default("0")
                    float drag,
            @Doc("Capsules around the body it keeps out of, like the legs for a cape.") @Optional
                    List<Collider> colliders,
            @Doc(
                            "How hard each joint is pulled straight, toward the bend clips pose"
                                    + " there, per second squared: a stiffer chain spreads a bend"
                                    + " over the joints near it, as cloth does over a tail, rather"
                                    + " than folding at one.")
                    @Default("0")
                    float bend) {
        /** The field for the colliders. */
        public static final String FIELD_COLLIDERS = "colliders";
    }

    /**
     * How a wing chain moves when it isn't simply spread, as it is at rest. Angles are turns about
     * the model's axes (x across, y up, z forward), in degrees, in that order, of each bone about
     * its head, from the root out, for a left wing; a chain named for the right side mirrors them.
     * Bones left out don't turn.
     *
     * @param fold Each bone's turn folded against the back.
     * @param glide Each bone's turn held out to glide.
     * @param flap How far each bone swings up and down about the forward axis when flapping, in
     *     degrees.
     * @param flapRate Wing beats a second.
     * @param flapLag How far behind the bone before each bone swings, as a share of a beat.
     * @param sway How far a gliding wing sways up and down, in degrees.
     * @param swayRate Sways a second while gliding.
     * @param offset How far the wing's root moves from where the rig puts it, in meters, in every
     *     pose, or null to leave it.
     */
    @Doc(
            "How a wing chain folds, flaps and glides, from its pose at rest, spread. Angles turn"
                    + " each bone about its head, root out, about the model's x (across), y (up)"
                    + " and z (forward) axes, in degrees, for a left wing; a right wing's chain"
                    + " mirrors them.")
    public record WingPoses(
            @Doc("Each bone's turn folded against the back, as [x, y, z] degrees.") @Optional
                    List<Vec3> fold,
            @Doc("Each bone's turn held out to glide, as [x, y, z] degrees.") @Optional
                    List<Vec3> glide,
            @Doc(
                            "How far each bone swings up and down about the forward axis when"
                                    + " flapping, in degrees.")
                    @Optional
                    List<Float> flap,
            @Doc("Wing beats a second.") @Default("2") float flapRate,
            @Doc("How far behind the bone before it each bone swings, as a share of a beat.")
                    @Default("0.1")
                    float flapLag,
            @Doc("How far a gliding wing sways up and down, in degrees.") @Default("4") float sway,
            @Doc("Sways a second while gliding.") @Default("0.4") float swayRate,
            @Doc(
                            "How far the wing's root moves from where the rig puts it, in every"
                                    + " pose, as model axes in meters, like up to the shoulder"
                                    + " blades.")
                    @Optional
                    Vec3 offset) {}

    /**
     * A capsule around a stretch of the body: from one bone's head to another's, so many
     * centimeters thick.
     *
     * @param from The bone at one end.
     * @param to The bone at the other end.
     * @param radius How thick it is, in meters.
     * @param out Which way points go out of it, in model space, or null for straight away from its
     *     line: with a way out, a point anywhere on the near side within its width, beside its
     *     length, also goes round to the far side, so a chain can't cross it.
     */
    @Doc("A capsule around the body, from one bone's head to another's.")
    public record Collider(
            @Doc("The bone at one end, like \"thigh.L\".") String from,
            @Doc("The bone at the other end, like \"shin.L\".") String to,
            @Doc("How thick it is, in meters.") float radius,
            @Doc(
                            "Which way points go out, as model axes (x across, y up, z forward),"
                                    + " like [0, 0, -1] for a cape to go behind a tail: then a"
                                    + " point anywhere on the near side within its width, beside"
                                    + " its length, goes round to the far side, so the chain can't"
                                    + " cross it. Left out, straight away from the capsule's"
                                    + " line.")
                    @Optional
                    Vec3 out) {
        /**
         * A capsule points leave straight away from.
         *
         * @param from The bone at one end.
         * @param to The bone at the other end.
         * @param radius How thick it is, in meters.
         */
        public Collider(String from, String to, float radius) {
            this(from, to, radius, null);
        }

        /** The field for the first bone. */
        public static final String FIELD_FROM = "from";

        /** The field for the second bone. */
        public static final String FIELD_TO = "to";
    }

    /**
     * IK setup.
     *
     * @param feet The leg chains that foot IK plants.
     * @param lookAt The bones that turn to look, with weights.
     */
    @Doc("IK setup.")
    public record Ik(
            @Doc("The leg chains that foot IK plants.") @Optional List<Leg> feet,
            @Doc("The bones that turn to look at a target, and how much each turns.") @Optional
                    List<LookAt> lookAt) {
        /** The field for the legs. */
        public static final String FIELD_FEET = "feet";

        /** The field for the look-at bones. */
        public static final String FIELD_LOOK_AT = "lookAt";
    }

    /**
     * A leg for foot IK.
     *
     * @param chain The bones from hip to foot.
     */
    @Doc("A leg for foot IK.")
    public record Leg(
            @Doc("The bones from the hip to the foot, each the next one's parent.")
                    List<String> chain) {
        /** The field for the chain. */
        public static final String FIELD_CHAIN = "chain";
    }

    /**
     * One bone's share of looking at a target.
     *
     * @param bone The bone.
     * @param weight How much of the turn it takes.
     */
    @Doc("One bone's share of looking at a target.")
    public record LookAt(
            @Doc("The bone.") String bone,
            @Doc("How much of the turn it takes, 0 to 1.") float weight) {
        /** The field for the bone. */
        public static final String FIELD_BONE = "bone";

        /** The field for the weight. */
        public static final String FIELD_WEIGHT = "weight";
    }

    /**
     * How the collision capsule is placed.
     *
     * @param capsuleFromBones The two bones the capsule spans.
     * @param radiusScale The radius as a share of the capsule's height.
     */
    @Doc("How the collision capsule is placed.")
    public record Collision(
            @Doc("The two bones the capsule spans, bottom first.") List<String> capsuleFromBones,
            @Doc("The radius as a share of the capsule's height.") @Default("0.35")
                    float radiusScale) {
        /** The field for the capsule's bones. */
        public static final String FIELD_CAPSULE_FROM_BONES = "capsuleFromBones";

        /** The field for the radius. */
        public static final String FIELD_RADIUS_SCALE = "radiusScale";
    }

    /**
     * Every palette channel the plan has: the standard ones, then its own, in the order tint colors
     * and design bytes number them.
     *
     * @return The channels.
     */
    public List<String> allChannels() {
        List<String> all = new ArrayList<>(Palette.STANDARD_CHANNELS);
        channels.stream().filter(c -> !all.contains(c)).forEach(all::add);
        return all;
    }

    /**
     * Find a variant.
     *
     * @param name The variant's name.
     * @return The variant, or null if there is none by that name.
     */
    public Variant variant(@NonNull String name) {
        return variants.stream().filter(v -> v.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Find a body slot.
     *
     * @param name The slot's name.
     * @return The slot, or null if there is none by that name.
     */
    public Slot slot(@NonNull String name) {
        return slots.stream().filter(s -> s.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Find a layer.
     *
     * @param name The layer's name.
     * @return The layer, or null if there is none by that name.
     */
    public Layer layer(@NonNull String name) {
        return layers.stream().filter(l -> l.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Find a socket.
     *
     * @param name The socket's name.
     * @return The socket, or null if there is none by that name.
     */
    public Socket socket(@NonNull String name) {
        return sockets.stream().filter(s -> s.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Find the socket on a bone.
     *
     * @param bone The bone's name.
     * @return The socket, or null if no socket is on that bone.
     */
    public Socket socketOnBone(@NonNull String bone) {
        return sockets.stream().filter(s -> s.bone().equals(bone)).findFirst().orElse(null);
    }

    /**
     * How far out from the reference body a clothing form's shell is.
     *
     * @param form The form's name, or null for the first.
     * @return Its share of each slot's radius, 0 for the first form or one the plan doesn't have.
     */
    public float formShare(String form) {
        int index = form == null ? -1 : formIndex(form);
        return index < 0 ? 0 : forms.get(index).share();
    }

    /**
     * How far out the thickest clothing form's shell is.
     *
     * @return Its share of each slot's radius, 0 if the plan has no forms.
     */
    public float bulkiestShare() {
        return forms.isEmpty() ? 0 : forms.getLast().share();
    }

    /**
     * How thick a body slot is on a variant.
     *
     * @param slot The slot's name.
     * @param variant The variant's name.
     * @return The variant's radius for it, else the reference body's, in meters; 0 for a slot the
     *     plan doesn't have.
     */
    public float radius(@NonNull String slot, @NonNull String variant) {
        Variant found = variant(variant);
        Float own = found == null ? null : found.radii().get(slot);
        if (own != null) {
            return own;
        }
        Slot named = slot(slot);
        return named == null ? 0 : named.radius();
    }

    /**
     * Find an equipment slot.
     *
     * @param name The slot's name.
     * @return The slot, or null if there is none by that name.
     */
    public EquipmentSlot equipmentSlot(@NonNull String name) {
        return equipment.stream().filter(e -> e.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Find the sockets a name picks: the socket by that name, or every socket of that type.
     *
     * @param nameOrType A socket's name or a socket type.
     * @return The sockets, maybe none.
     */
    public List<Socket> socketsFor(@NonNull String nameOrType) {
        Socket named = socket(nameOrType);
        if (named != null) {
            return List.of(named);
        }
        return sockets.stream().filter(s -> nameOrType.equals(s.type())).toList();
    }

    /**
     * An exclusive tag two parts share, of which a character wears at most one part.
     *
     * @param a One part.
     * @param b The other.
     * @return The first such tag in this plan's order, or null if they share none.
     */
    public String sharedExclusiveTag(@NonNull Part a, @NonNull Part b) {
        for (String tag : exclusiveTags) {
            if (a.tags().contains(tag) && b.tags().contains(tag)) {
                return tag;
            }
        }
        return null;
    }

    /**
     * Find an extension chain.
     *
     * @param name The chain's name.
     * @return The chain, or null if there is none by that name.
     */
    public Extension extension(@NonNull String name) {
        return extensions.stream().filter(e -> e.id().equals(name)).findFirst().orElse(null);
    }

    /**
     * Whether a palette channel can be used on this plan's parts.
     *
     * @param channel The channel's name.
     * @return Whether it is a standard channel or one of this plan's.
     */
    public boolean hasChannel(@NonNull String channel) {
        return Palette.STANDARD_CHANNELS.contains(channel) || channels.contains(channel);
    }

    /**
     * The sliders this plan uses.
     *
     * @param candidates The sliders to pick from, like all of a registry's.
     * @return The sliders whose IDs match this plan's patterns.
     */
    public List<Slider> matchingSliders(@NonNull List<Slider> candidates) {
        List<Slider> matched = new ArrayList<>();
        for (Slider slider : candidates) {
            if (sliders.stream().anyMatch(pattern -> slider.id().matches(pattern))) {
                matched.add(slider);
            }
        }
        return matched;
    }

    @Override
    public void check(Checks checks) {
        Rig rigDefinition = checks.require(Rig.class, rig, JsonPath.at(FIELD_RIG));
        // Every name must still be unique without the rig, but bones can only be checked with it
        BoneCheck bones =
                rigDefinition == null
                        ? (name, path) -> {}
                        : (name, path) -> {
                            if (rigDefinition.bone(name) == null) {
                                checks.error(path, "The rig has no bone named '" + name + "'");
                            }
                        };

        checkVariants(checks);
        Set<String> slotNames = checkSlots(checks, bones);
        checkLayers(checks, slotNames);
        checkSockets(checks, rigDefinition, bones, slotNames);
        checkEquipment(checks);
        checkExtensions(checks, rigDefinition, bones);
        checkForms(checks);
        checkDecals(checks, bones, slotNames);
        checkNames(checks);

        String groupsPath = JsonPath.at(FIELD_BONE_GROUPS);
        boneGroups.forEach(
                (group, members) -> {
                    String groupPath = JsonPath.field(groupsPath, group);
                    for (int i = 0; i < members.size(); ++i) {
                        bones.check(members.get(i), JsonPath.index(groupPath, i));
                    }
                });

        if (ik != null) {
            checkIk(checks, rigDefinition, bones);
        }
        if (collision != null) {
            checkCollision(checks, bones);
        }
        checkSliders(checks, rigDefinition);
    }

    /**
     * Check the decal places: unique names, bones the rig has, sizes above 0 and slots the plan
     * has.
     *
     * @param checks Where problems go.
     * @param bones Checks bone names.
     * @param slotNames The plan's body slots.
     */
    private void checkDecals(Checks checks, BoneCheck bones, Set<String> slotNames) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < decals.size(); ++i) {
            DecalPlace place = decals.get(i);
            String path = JsonPath.at(FIELD_DECALS, i);
            unique(checks, names, place.id(), JsonPath.field(path, FIELD_ID), "decal place");
            bones.check(place.bone(), JsonPath.field(path, DecalPlace.FIELD_BONE));
            if (place.size() <= 0) {
                checks.error(
                        JsonPath.field(path, DecalPlace.FIELD_SIZE), "A decal's size is above 0");
            }
            if (place.depth() <= 0) {
                checks.error(
                        JsonPath.field(path, DecalPlace.FIELD_DEPTH), "A decal's depth is above 0");
            }
            String coversPath = JsonPath.field(path, DecalPlace.FIELD_COVERS);
            for (int c = 0; c < place.covers().size(); ++c) {
                if (!slotNames.contains(place.covers().get(c))) {
                    checks.error(
                            JsonPath.index(coversPath, c),
                            NO_BODY_SLOT + place.covers().get(c) + "'");
                }
            }
        }
    }

    /**
     * Check that forms have unique names and grow thicker in order.
     *
     * @param checks Where problems go.
     */
    private void checkForms(Checks checks) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < forms.size(); ++i) {
            Form form = forms.get(i);
            String path = JsonPath.at(FIELD_FORMS, i);
            unique(checks, names, form.id(), JsonPath.field(path, FIELD_ID), "form");
            boolean thicker = i == 0 ? form.share() >= 0 : form.share() > forms.get(i - 1).share();
            if (!thicker) {
                checks.error(
                        JsonPath.field(path, Form.FIELD_SHARE),
                        "Forms go from thinnest to thickest, starting at 0 or more");
            }
        }
    }

    /**
     * Check the variants and their slider settings.
     *
     * @param checks Where problems go.
     */
    private void checkVariants(Checks checks) {
        if (variants.isEmpty()) {
            checks.error(JsonPath.at(FIELD_VARIANTS), "A plan needs at least one variant");
        }
        Set<String> names = new HashSet<>();
        Set<String> sliderIds = new HashSet<>();
        matchingSliders(checks.all(Slider.class))
                .forEach(slider -> sliderIds.add(slider.id().toString()));
        for (int i = 0; i < variants.size(); ++i) {
            Variant variant = variants.get(i);
            String path = JsonPath.at(FIELD_VARIANTS, i);
            unique(checks, names, variant.id(), JsonPath.field(path, FIELD_ID), "variant");
            String settingsPath = JsonPath.field(path, Variant.FIELD_SLIDERS);
            variant.sliders()
                    .forEach(
                            (slider, setting) -> {
                                String settingPath = JsonPath.field(settingsPath, slider);
                                if (!sliderIds.contains(slider)) {
                                    checks.error(
                                            settingPath,
                                            "'" + slider + "' isn't one of this plan's sliders");
                                }
                                if (setting.range() != null
                                        && !setting.range().contains(setting.initial())) {
                                    checks.error(
                                            settingPath,
                                            "The initial value is outside the variant's range");
                                }
                            });
            checkDefaultParts(checks, variant, JsonPath.field(path, Variant.FIELD_PARTS));
            String radiiPath = JsonPath.field(path, Variant.FIELD_RADII);
            variant.radii()
                    .forEach(
                            (slot, radius) -> {
                                if (slot(slot) == null) {
                                    checks.error(
                                            JsonPath.field(radiiPath, slot),
                                            NO_BODY_SLOT + slot + "'");
                                } else if (radius == null || radius <= 0) {
                                    checks.error(
                                            JsonPath.field(radiiPath, slot),
                                            "A slot's radius is above 0");
                                }
                            });
        }
    }

    /**
     * Check a variant's default parts: each fills the slot or layer it is listed under, is for this
     * plan, and is allowed on the variant. Problems with them are warnings, so a broken part leaves
     * its slot empty rather than taking the whole plan, and every part on it, down too.
     *
     * @param checks Where problems go.
     * @param variant The variant.
     * @param partsPath Where its default parts are.
     */
    private void checkDefaultParts(Checks checks, Variant variant, String partsPath) {
        Map<Id, Part> usable = new HashMap<>();
        checks.all(Part.class).forEach(part -> usable.put(part.id(), part));
        variant.parts()
                .forEach(
                        (place, partId) -> {
                            String path = JsonPath.field(partsPath, place);
                            if (slot(place) == null && layer(place) == null) {
                                checks.error(
                                        path, "The plan has no body slot or layer '" + place + "'");
                                return;
                            }
                            Part part = usable.get(partId);
                            if (part == null) {
                                checks.warning(
                                        path,
                                        partId
                                                + " isn't loaded or has errors, so '"
                                                + place
                                                + "' starts empty");
                            } else if (!part.plan().equals(id)) {
                                checks.warning(path, partId + " is for " + part.plan());
                            } else if (!part.fills().contains(place)) {
                                checks.warning(path, partId + " doesn't fill '" + place + "'");
                            } else if (!variant.allows(part)) {
                                checks.warning(
                                        path,
                                        partId
                                                + " has none of the variant's tags "
                                                + variant.tags());
                            }
                        });
    }

    /**
     * Check the body slots.
     *
     * @param checks Where problems go.
     * @param bones Checks that bones exist.
     * @return The slots' names.
     */
    private Set<String> checkSlots(Checks checks, BoneCheck bones) {
        Set<String> names = new HashSet<>();
        Map<String, String> boneOwners = new HashMap<>();
        for (int i = 0; i < slots.size(); ++i) {
            Slot slot = slots.get(i);
            String path = JsonPath.at(FIELD_SLOTS, i);
            String bonesPath = JsonPath.field(path, Slot.FIELD_BONES);
            unique(checks, names, slot.id(), JsonPath.field(path, FIELD_ID), "slot");
            if (slot.bones().isEmpty()) {
                checks.error(bonesPath, "A slot needs at least one bone");
            }
            for (int b = 0; b < slot.bones().size(); ++b) {
                String bone = slot.bones().get(b);
                String bonePath = JsonPath.index(bonesPath, b);
                bones.check(bone, bonePath);
                String owner = boneOwners.putIfAbsent(bone, slot.id());
                if (owner != null) {
                    checks.warning(
                            bonePath,
                            "The bone '" + bone + "' is also in the slot '" + owner + "'");
                }
            }
            if (slot.radius() < 0 || (slot.clothed() && slot.radius() == 0)) {
                checks.error(
                        JsonPath.field(path, Slot.FIELD_RADIUS),
                        "A slot's radius can't be below 0, nor 0 on a clothed slot");
            }
            if (slot.mirrorOf() != null) {
                String mirrorPath = JsonPath.field(path, Slot.FIELD_MIRROR_OF);
                Slot other = slot(slot.mirrorOf());
                if (other == null) {
                    checks.error(mirrorPath, "There is no slot '" + slot.mirrorOf() + "'");
                } else if (other.mirrorOf() != null && !slot.id().equals(other.mirrorOf())) {
                    checks.error(
                            mirrorPath,
                            "'"
                                    + other.id()
                                    + "' mirrors '"
                                    + other.mirrorOf()
                                    + "', not this slot");
                }
            }
        }
        return names;
    }

    /**
     * Check the layers.
     *
     * @param checks Where problems go.
     * @param slotNames The body slots' names, which layer names mustn't reuse.
     */
    private void checkLayers(Checks checks, Set<String> slotNames) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < layers.size(); ++i) {
            Layer layer = layers.get(i);
            String path = JsonPath.at(FIELD_LAYERS, i);
            String idPath = JsonPath.field(path, FIELD_ID);
            unique(checks, names, layer.id(), idPath, "layer");
            if (slotNames.contains(layer.id())) {
                checks.error(idPath, "'" + layer.id() + "' is already a slot's name");
            }
            String coversPath = JsonPath.field(path, Layer.FIELD_COVERS);
            for (int c = 0; c < layer.covers().size(); ++c) {
                if (!slotNames.contains(layer.covers().get(c))) {
                    checks.error(
                            JsonPath.index(coversPath, c),
                            "There is no slot '" + layer.covers().get(c) + "'");
                }
            }
            if (layer.standoff() < 0) {
                checks.error(
                        JsonPath.field(path, Layer.FIELD_STANDOFF),
                        "A layer's standoff can't be below 0");
            }
            if (layer.reach() != null && layer.reach() < layer.standoff()) {
                checks.error(
                        JsonPath.field(path, Layer.FIELD_REACH),
                        "A layer's reach can't be less than its standoff");
            }
        }
    }

    /**
     * Check a socket's followed bone: a shape bone of the rig, and the socket on a socket bone of
     * its own, so following moves only what is on the socket.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     * @param socket The socket.
     * @param path The socket's path.
     */
    private void checkFollows(Checks checks, Rig rigDefinition, Socket socket, String path) {
        if (rigDefinition == null) {
            return;
        }
        String followsPath = JsonPath.field(path, Socket.FIELD_FOLLOWS);
        Rig.Bone followed = rigDefinition.bone(socket.follows());
        if (followed == null) {
            checks.error(followsPath, "The rig has no bone named '" + socket.follows() + "'");
        } else if (followed.kind() != Rig.BoneKind.SHAPE) {
            checks.error(followsPath, "A socket can only follow a shape bone");
        }
        Rig.Bone own = rigDefinition.bone(socket.bone());
        if (own != null && own.kind() != Rig.BoneKind.SOCKET) {
            checks.error(
                    JsonPath.field(path, Socket.FIELD_BONE),
                    "A socket that follows a shape bone must be on a socket bone of its own");
        }
    }

    /**
     * Check the sockets.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     * @param bones Checks that bones exist.
     * @param slotNames The plan's body slots.
     */
    private void checkSockets(
            Checks checks, Rig rigDefinition, BoneCheck bones, Set<String> slotNames) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < sockets.size(); ++i) {
            Socket socket = sockets.get(i);
            String path = JsonPath.at(FIELD_SOCKETS, i);
            unique(checks, names, socket.id(), JsonPath.field(path, FIELD_ID), "socket");
            bones.check(socket.bone(), JsonPath.field(path, Socket.FIELD_BONE));
            if (socket.max() < 1) {
                checks.error(
                        JsonPath.field(path, Socket.FIELD_MAX),
                        "A socket must hold at least 1 item");
            }
            if (socket.follows() != null) {
                checkFollows(checks, rigDefinition, socket, path);
            }
            Rest rest = socket.rests();
            if (rest != null) {
                String restPath = JsonPath.field(path, Socket.FIELD_RESTS);
                if (!slotNames.contains(rest.slot())) {
                    checks.error(
                            JsonPath.field(restPath, Rest.FIELD_SLOT),
                            NO_BODY_SLOT + rest.slot() + "'");
                }
                Vec3 out = rest.out();
                if (out.x() == 0 && out.y() == 0 && out.z() == 0) {
                    checks.error(
                            JsonPath.field(restPath, Rest.FIELD_OUT),
                            "A resting direction can't be zero");
                }
                for (int g = 0; g < rest.grows().size(); ++g) {
                    if (!Rest.AXES.contains(rest.grows().get(g))) {
                        checks.error(
                                JsonPath.index(JsonPath.field(restPath, Rest.FIELD_GROWS), g),
                                "An axis is one of " + String.join(", ", Rest.AXES));
                    }
                }
            }
        }
    }

    /**
     * Check the equipment slots: unique names, and layers and sockets the plan has.
     *
     * @param checks Where problems go.
     */
    private void checkEquipment(Checks checks) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < equipment.size(); ++i) {
            EquipmentSlot slot = equipment.get(i);
            String path = JsonPath.at(FIELD_EQUIPMENT, i);
            unique(checks, names, slot.id(), JsonPath.field(path, FIELD_ID), "equipment slot");
            if (slot.layer() != null && layer(slot.layer()) == null) {
                checks.error(
                        JsonPath.field(path, EquipmentSlot.FIELD_LAYER),
                        "The plan has no layer '" + slot.layer() + "'");
            }
            for (int s = 0; s < slot.sockets().size(); ++s) {
                String socket = slot.sockets().get(s);
                if (socketsFor(socket).isEmpty()) {
                    checks.error(
                            JsonPath.index(JsonPath.field(path, EquipmentSlot.FIELD_SOCKETS), s),
                            "The plan has no socket or socket type '" + socket + "'");
                }
            }
            for (int s = 0; s < slot.slots().size(); ++s) {
                if (slot(slot.slots().get(s)) == null) {
                    checks.error(
                            JsonPath.index(JsonPath.field(path, EquipmentSlot.FIELD_SLOTS), s),
                            NO_BODY_SLOT + slot.slots().get(s) + "'");
                }
            }
            if (slot.layer() == null && slot.sockets().isEmpty() && slot.slots().isEmpty()) {
                checks.error(path, "An equipment slot needs a layer, body slots or sockets");
            }
        }
    }

    /**
     * Check the extension chains.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     * @param bones Checks that bones exist.
     */
    private void checkExtensions(Checks checks, Rig rigDefinition, BoneCheck bones) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < extensions.size(); ++i) {
            Extension extension = extensions.get(i);
            String path = JsonPath.at(FIELD_EXTENSIONS, i);
            unique(checks, names, extension.id(), JsonPath.field(path, FIELD_ID), "extension");
            if (extension.bones().isEmpty()) {
                checks.error(
                        JsonPath.field(path, Extension.FIELD_BONES),
                        "An extension needs at least one bone");
            }
            List<String> chain = new ArrayList<>();
            chain.add(extension.root());
            chain.addAll(extension.bones());
            checkChain(checks, rigDefinition, chain, path, bones);
            if (extension.spring() != null) {
                String springPath = JsonPath.field(path, Extension.FIELD_SPRING);
                Spring spring = extension.spring();
                if (spring.stiffness() < 0 || spring.damping() < 0 || spring.drag() < 0) {
                    checks.error(
                            springPath, "A spring's stiffness, damping and drag can't be below 0");
                }
                for (int c = 0; c < spring.colliders().size(); ++c) {
                    Collider collider = spring.colliders().get(c);
                    String colliderPath =
                            JsonPath.index(JsonPath.field(springPath, Spring.FIELD_COLLIDERS), c);
                    bones.check(collider.from(), JsonPath.field(colliderPath, Collider.FIELD_FROM));
                    bones.check(collider.to(), JsonPath.field(colliderPath, Collider.FIELD_TO));
                    if (collider.radius() <= 0) {
                        checks.error(colliderPath, "A collider's radius is above 0");
                    }
                }
            }
        }
    }

    /**
     * Check the channel names.
     *
     * @param checks Where problems go.
     */
    private void checkNames(Checks checks) {
        Set<String> channelNames = new HashSet<>();
        for (int i = 0; i < channels.size(); ++i) {
            String channel = channels.get(i);
            String path = JsonPath.at(FIELD_CHANNELS, i);
            if (Palette.STANDARD_CHANNELS.contains(channel)) {
                checks.warning(
                        path, "'" + channel + "' is a standard channel, so it needn't be listed");
            }
            unique(checks, channelNames, channel, path, "channel");
        }
    }

    /**
     * Check the IK setup.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     * @param bones Checks that bones exist.
     */
    private void checkIk(Checks checks, Rig rigDefinition, BoneCheck bones) {
        String ikPath = JsonPath.at(FIELD_IK);
        String feetPath = JsonPath.field(ikPath, Ik.FIELD_FEET);
        for (int i = 0; i < ik.feet().size(); ++i) {
            List<String> chain = ik.feet().get(i).chain();
            String path = JsonPath.index(feetPath, i);
            if (chain.size() < 2) {
                checks.error(
                        JsonPath.field(path, Leg.FIELD_CHAIN), "A leg needs at least two bones");
            }
            checkChain(checks, rigDefinition, chain, path, bones);
        }
        String lookPath = JsonPath.field(ikPath, Ik.FIELD_LOOK_AT);
        for (int i = 0; i < ik.lookAt().size(); ++i) {
            LookAt look = ik.lookAt().get(i);
            String path = JsonPath.index(lookPath, i);
            bones.check(look.bone(), JsonPath.field(path, LookAt.FIELD_BONE));
            if (look.weight() < 0 || look.weight() > 1) {
                checks.error(JsonPath.field(path, LookAt.FIELD_WEIGHT), "Weights go from 0 to 1");
            }
        }
    }

    /**
     * Check the collision capsule.
     *
     * @param checks Where problems go.
     * @param bones Checks that bones exist.
     */
    private void checkCollision(Checks checks, BoneCheck bones) {
        String path = JsonPath.at(FIELD_COLLISION);
        String endsPath = JsonPath.field(path, Collision.FIELD_CAPSULE_FROM_BONES);
        List<String> ends = collision.capsuleFromBones();
        if (ends.size() != 2) {
            checks.error(endsPath, "The capsule spans exactly two bones, not " + ends.size());
        }
        for (int i = 0; i < ends.size(); ++i) {
            bones.check(ends.get(i), JsonPath.index(endsPath, i));
        }
        if (collision.radiusScale() <= 0) {
            checks.error(
                    JsonPath.field(path, Collision.FIELD_RADIUS_SCALE),
                    "The radius must be above 0");
        }
    }

    /**
     * Check the sliders this plan uses against its rig.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     */
    private void checkSliders(Checks checks, Rig rigDefinition) {
        List<Slider> matched = matchingSliders(checks.all(Slider.class));
        for (int i = 0; i < sliders.size(); ++i) {
            String pattern = sliders.get(i);
            if (matched.stream().noneMatch(slider -> slider.id().matches(pattern))) {
                checks.warning(
                        JsonPath.at(FIELD_SLIDERS, i), "No slider matches '" + pattern + "'");
            }
        }
        if (rigDefinition == null) {
            return;
        }
        for (Slider slider : matched) {
            int pattern = 0;
            while (!slider.id().matches(sliders.get(pattern))) {
                ++pattern;
            }
            String where = JsonPath.at(FIELD_SLIDERS, pattern);
            String which = "The slider " + slider.id();
            for (Slider.Op op : slider.ops()) {
                for (String name : op.bones()) {
                    Rig.Bone bone = rigDefinition.bone(name);
                    if (bone == null) {
                        checks.error(where, which + " uses '" + name + "', which the rig lacks");
                    } else if (bone.kind() == Rig.BoneKind.SOCKET) {
                        checks.error(where, which + " scales the socket bone '" + name + "'");
                    } else if (op.type() == Slider.OpType.LENGTH && bone.parent() == null) {
                        checks.error(
                                where, which + " changes the length of the root '" + name + "'");
                    }
                }
            }
        }
    }

    /**
     * Check that bones form a chain, each the next one's parent.
     *
     * @param checks Where problems go.
     * @param rigDefinition The rig, or null if it is missing.
     * @param chain The bones, from the top down.
     * @param path Where the chain is.
     * @param bones Checks that bones exist.
     */
    private static void checkChain(
            Checks checks, Rig rigDefinition, List<String> chain, String path, BoneCheck bones) {
        for (String bone : chain) {
            bones.check(bone, path);
        }
        if (rigDefinition == null) {
            return;
        }
        for (int i = 1; i < chain.size(); ++i) {
            String parent = chain.get(i - 1);
            String child = chain.get(i);
            if (rigDefinition.bone(parent) != null
                    && rigDefinition.bone(child) != null
                    && !rigDefinition.isParent(parent, child)) {
                checks.error(path, "'" + parent + "' is not the parent of '" + child + "'");
            }
        }
    }

    /**
     * Report a name that was already used.
     *
     * @param checks Where problems go.
     * @param seen The names so far, which this one is added to.
     * @param name The name.
     * @param path Where it is.
     * @param what What it names, for the message.
     */
    private static void unique(
            Checks checks, Set<String> seen, String name, String path, String what) {
        if (!seen.add(name)) {
            checks.error(path, "There are two of the " + what + " '" + name + "'");
        }
    }

    /** Checks that a bone exists in the plan's rig. */
    @FunctionalInterface
    private interface BoneCheck {
        /**
         * Report the bone if the rig doesn't have it.
         *
         * @param name The bone's name.
         * @param path Where it is used.
         */
        void check(String name, String path);
    }
}
