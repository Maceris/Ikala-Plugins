package com.ikalagaming.characters.definition;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.Default;
import com.ikalagaming.characters.data.Doc;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonPath;
import com.ikalagaming.characters.data.Optional;
import com.ikalagaming.characters.data.Scale;
import com.ikalagaming.characters.data.Vec3;

import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Vector3fc;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One swappable mesh: a body part that fills slots, a clothing layer, or an accessory on a socket.
 *
 * @param id This part's ID.
 * @param plan The body plan it is for.
 * @param kind What sort of part it is.
 * @param fills The slots or layers it fills.
 * @param fits The sockets an accessory fits.
 * @param rigid Whether an accessory moves rigidly with its socket.
 * @param extension The extension chain it is weighted to: the place of an accessory without
 *     sockets, or a chain a layer or socket accessory also moves with.
 * @param mirror Whether the converter makes the other side by mirroring.
 * @param meshes Mesh assets by variant.
 * @param materialSlots The mesh's materials.
 * @param tags Tags variants and editors filter by.
 * @param conflicts Parts that can't be used with this one.
 * @param requires Parts that must be used with this one.
 * @param hidesLayers Layers it hides.
 * @param sockets Sockets it moves.
 * @param fx Effects it carries, gone when it is swapped.
 * @param placement Where an accessory sits on its socket, by variant.
 * @param seams How a body part meets its neighbors at its outer seams.
 * @param pair The part for the other side, put on with this one.
 * @param locksSliders Sliders it locks while worn, by ID or editor group.
 * @param hidesSockets Sockets it covers, by name or type.
 * @param form For body parts, its size: the plan's clothing form its surface fits in.
 * @param standoff How far it stands out over each body slot, as a share of the slot's radius, with
 *     "*" for any other slot: a body part from the reference body, a layer from the body part under
 *     it. Slots left out take a body part's form's share or a layer's layer's standoff.
 * @param standoffSides For body parts, how far it stands out on each side round a body slot (see
 *     {@link BodyPlan.Slot#sides()}), as a share of the slot's radius. Sides and slots left out
 *     take its standoff over the slot.
 * @param rests For body parts, how accessories on the plan's sockets resting on its slots move and
 *     grow to rest on it rather than on the reference body, by socket.
 * @param covers For layers, the body slots it really covers, or empty for all its layers cover; for
 *     body parts, slots it covers beyond those it fills, like a knee boot over the lower leg.
 * @param fitsOver For parts that cover slots, the thickest clothing form a body part under it may
 *     have, or null for any: in the editor, a body part of a thicker form locks it out.
 * @param ends For body parts, outer seams where it ends, like a stump's: the slots beyond them are
 *     left empty, and in the editor it locks out what would fill them.
 * @param unclothed For body parts, slots it fills that take no clothing, like a digitigrade lower
 *     leg: clothing over the rest of the body leaves them off, as pants end at the knee.
 * @param chainLength For parts on an extension chain, how much longer its bones are than the rig's:
 *     one scale for every bone, or one per bone from the root out; empty for the rig's lengths.
 * @param wing For a wing, its own poses in place of the plan's for its chain, or null.
 * @param order For body parts that cover slots, where they stack among the layers over those slots,
 *     as a layer's order does.
 * @param replaces For body parts worn over the body design's, from an outfit or equipment, the body
 *     parts it can take the place of; for layers, the body parts it can go over in the slots it
 *     covers; null for any.
 * @author Ches Burks
 */
@Doc(
        "One swappable mesh: a body part that fills slots, a clothing or armor layer, or an"
                + " accessory on a socket.")
public record Part(
        @Doc("This part's ID, like \"ikala:part/biped/forearm_robot\".") Id id,
        @Doc("The body plan it is for.") Id plan,
        @Doc("What sort of part it is.") PartKind kind,
        @Doc(
                        "The body slots a body part fills, or the layers a layer part fills."
                                + " Accessories leave it out.")
                @Optional
                List<String> fills,
        @Doc("For accessories: the socket names or socket types it fits.") @Optional
                List<String> fits,
        @Doc("For accessories: whether it moves rigidly with its socket, like a hat.")
                @Default("true")
                boolean rigid,
        @Doc(
                        "The extension chain it is weighted to, like \"tail\": an accessory"
                                + " without sockets goes on the chain, and a layer, like a cape,"
                                + " or an accessory on a socket also moves with it.")
                @Optional
                String extension,
        @Doc(
                        "Whether it is authored for one side, and the converter makes the other"
                                + " by mirroring and swapping .L and .R.")
                @Default("false")
                boolean mirror,
        @Doc("Mesh assets by variant name, with \"*\" for any other variant.") @Optional
                Map<String, String> meshes,
        @Doc("The mesh's materials, and which palette channels tint them.") @Optional
                List<MaterialSlot> materialSlots,
        @Doc("Tags that variants and editors filter by, like \"robot\".") @Optional
                List<String> tags,
        @Doc("Parts that can't be used along with this one.") @Optional List<Id> conflicts,
        @Doc("Parts that must be used along with this one.") @Optional List<Id> requires,
        @Doc("Layers this hides, like a helmet hiding hair.") @Optional List<String> hidesLayers,
        @Doc(
                        "Sockets this moves, for stumps and missing limbs, so held items still"
                                + " have somewhere to go.")
                @Optional
                Map<String, SocketMove> sockets,
        @Doc("Effects it carries, like sparks on a robot arm, gone when it is swapped.") @Optional
                List<FxUse> fx,
        @Doc(
                        "For accessories: where it sits on its socket, by variant name with \"*\""
                                + " for any other variant, moved from where its mesh puts it.")
                @Optional
                Map<String, Placement> placement,
        @Doc(
                        "For body parts: how it meets its neighbors at its outer seams, by seam"
                                + " name. A seam left out welds.")
                @Optional
                Map<String, SeamMode> seams,
        @Doc(
                        "The part for the other side, like the right arm of a left arm, which"
                                + " editors put on along with this one unless sides are chosen"
                                + " alone.")
                @Optional
                Id pair,
        @Doc(
                        "Sliders this locks while worn, by slider ID or editor group, like"
                                + " \"face\" for a full helmet.")
                @Optional
                List<String> locksSliders,
        @Doc(
                        "Sockets this covers, by name or type, like \"face\" for a full helmet:"
                                + " accessories and effects there aren't shown.")
                @Optional
                List<String> hidesSockets,
        @Doc(
                        "For body parts: its size, the plan's clothing form its surface fits in,"
                                + " like \"bulky\" for a robot leg, so layers over it show their"
                                + " mesh for that form, and in the editor layers fitting over only"
                                + " thinner forms are locked out. Left out, it is the plan's first,"
                                + " the reference body's.")
                @Optional
                String form,
        @Doc(
                        "How far it stands out over each body slot, as a share of the slot's"
                                + " radius, with \"*\" for any other slot: a body part from the"
                                + " reference body, which clothing over it is pushed out by, a layer"
                                + " from the body part under it. Accessories resting on the slot sit on"
                                + " both. Slots left out take a body part's form's share or a layer's"
                                + " layer's standoff.")
                @Optional
                Map<String, Float> standoff,
        @Doc(
                        "For body parts: how far it stands out on each side round a body slot, as"
                                + " a share of the slot's radius, by slot and then side: ventral"
                                + " (front; a foot's sole), dorsal (back; a foot's top), and"
                                + " lateral and medial (away from and toward the body's middle)"
                                + " for a paired slot like an arm, or left and right for one on"
                                + " the middle line like the torso. Clothing over it is pushed out"
                                + " that far on that side, so a lump on one side of an arm"
                                + " doesn't widen a sleeve all the way round. Sides and slots left"
                                + " out take its standoff. A slot it doesn't fill may be given"
                                + " too, where it overhangs it, like an arm's shoulder plate over"
                                + " the torso.")
                @Optional
                Map<String, Map<String, Float>> standoffSides,
        @Doc(
                        "For body parts: how accessories on sockets resting on its slots (see the"
                                + " plan's socket rests) move and grow to rest on it rather than on"
                                + " the reference body, by socket, like a hat on a wolf's wider and"
                                + " higher crown. Sockets left out take its standoff over the slot.")
                @Optional
                Map<String, SocketRest> rests,
        @Doc(
                        "For layers: the body slots it really covers, like a t-shirt leaving the"
                                + " arms bare; left out, all its layers cover. For body parts:"
                                + " slots it covers beyond those it fills, like a knee boot filling"
                                + " the foot and covering the lower leg.")
                @Optional
                List<String> covers,
        @Doc(
                        "For parts that cover slots: the thickest clothing form a body part under"
                                + " it may have, like \"tight\" for tights. In the editor, a body"
                                + " part of a thicker form locks it out; in a game it is worn"
                                + " anyway. Left out, it fits over any.")
                @Optional
                String fitsOver,
        @Doc(
                        "For body parts: outer seams where it ends, like \"elbow.R\" for an upper"
                                + " arm stump. The slots beyond them are left empty: in the editor"
                                + " it locks out what would fill them, and its mesh closes the"
                                + " seam itself.")
                @Optional
                List<String> ends,
        @Doc(
                        "For body parts: slots it fills that take no clothing, like \"lowerLeg.L\""
                                + " for a digitigrade leg whose raised heel no garment's lower leg"
                                + " fits over. Clothing worn over the rest of the body leaves those"
                                + " slots off, as pants end at the knee; in the editor, clothing"
                                + " covering only those slots is locked out.")
                @Optional
                List<String> unclothed,
        @Doc(
                        "For parts on an extension chain: how much longer its bones are than the"
                                + " rig's, one number for every bone or one per bone from the root"
                                + " out, so a long tail's mesh fits its own chain. Its mesh is made"
                                + " on the longer chain.")
                @Optional
                List<Float> chainLength,
        @Doc(
                        "For a wing on an extension chain: its own folded, gliding and flapping"
                                + " poses and root offset, in place of the plan's for its chain,"
                                + " for a wing that folds or sits differently.")
                @Optional
                BodyPlan.WingPoses wing,
        @Doc(
                        "For body parts that cover slots: where they stack among the layers over"
                                + " those slots, as a layer's order does. A knee boot above the"
                                + " pants' order tucks them in; below it, they hang over it.")
                @Default("0")
                int order,
        @Doc(
                        "For body parts worn over the body design's, from an outfit or equipment:"
                                + " the body parts it can take the place of. A glove made for human"
                                + " hands doesn't go over claws. For layers: the body parts it can"
                                + " go over in the slots it covers, like a closed helmet fitted"
                                + " round human heads, which a snout would poke through. Left out,"
                                + " any.")
                @Optional
                Replaces replaces)
        implements Definition {

    /** The start of the problem message for a clothing form the plan doesn't have. */
    public static final String NO_FORM = "The plan has no form '";

    /** The field for the plan. */
    public static final String FIELD_PLAN = "plan";

    /** The field for the slots or layers it fills. */
    public static final String FIELD_FILLS = "fills";

    /** The field for the sockets an accessory fits. */
    public static final String FIELD_FITS = "fits";

    /** The field for the extension chain. */
    public static final String FIELD_EXTENSION = "extension";

    /** The field for mirroring. */
    public static final String FIELD_MIRROR = "mirror";

    /** The field for the meshes. */
    public static final String FIELD_MESHES = "meshes";

    /** The field for the material slots. */
    public static final String FIELD_MATERIAL_SLOTS = "materialSlots";

    /** The field for conflicting parts. */
    public static final String FIELD_CONFLICTS = "conflicts";

    /** The field for the placements. */
    public static final String FIELD_PLACEMENT = "placement";

    /** The field for required parts. */
    public static final String FIELD_REQUIRES = "requires";

    /** The field for hidden layers. */
    public static final String FIELD_HIDES_LAYERS = "hidesLayers";

    /** The field for moved sockets. */
    public static final String FIELD_SOCKETS = "sockets";

    /** The field for the effects. */
    public static final String FIELD_FX = "fx";

    /** The field for the seam modes. */
    public static final String FIELD_SEAMS = "seams";

    /** The field for the other side's part. */
    public static final String FIELD_PAIR = "pair";

    /** The field for a wing's own poses. */
    public static final String FIELD_WING = "wing";

    /** The field for locked sliders. */
    public static final String FIELD_LOCKS_SLIDERS = "locksSliders";

    /** The field for hidden sockets. */
    public static final String FIELD_HIDES_SOCKETS = "hidesSockets";

    /** The field for the clothing form. */
    public static final String FIELD_FORM = "form";

    /** The field for the standoff. */
    public static final String FIELD_STANDOFF = "standoff";

    /** The field for the standoff on each side of a slot. */
    public static final String FIELD_STANDOFF_SIDES = "standoffSides";

    /** The field for how accessories rest on it. */
    public static final String FIELD_RESTS = "rests";

    /** Joins a body slot and one of its sides in a key, like "lowerArm.L:lateral". */
    public static final String SIDE_SEPARATOR = ":";

    /** The field for the covered slots. */
    public static final String FIELD_COVERS = "covers";

    /** The field for the thickest form a covering part fits over. */
    public static final String FIELD_FITS_OVER = "fitsOver";

    /** The field for the seams a body part ends at. */
    public static final String FIELD_ENDS = "ends";

    /** The field for the slots a body part fills that take no clothing. */
    public static final String FIELD_UNCLOTHED = "unclothed";

    /** The field for the stacking order of a body part that covers slots. */
    public static final String FIELD_ORDER = "order";

    /** The field for what a body part replaces. */
    public static final String FIELD_REPLACES = "replaces";

    /** The field for the chain length. */
    public static final String FIELD_CHAIN_LENGTH = "chainLength";

    /** The standoff key for any slot not given its own. */
    public static final String ANY_SLOT = "*";

    /** Joins a variant and a clothing form in a mesh key, like "female@bulky". */
    public static final String FORM_SEPARATOR = "@";

    /** The tint mask channels a material slot maps to palette channels. */
    public static final Set<String> MASK_CHANNELS = Set.of("r", "g", "b", "a");

    /** The mesh key used for any variant without its own mesh. */
    public static final String ANY_VARIANT = "*";

    /**
     * The body parts a body part worn over the body design's can take the place of.
     *
     * @param tags Tags, any of which the part beneath has.
     */
    @Doc("The body parts it can take the place of.")
    public record Replaces(
            @Doc("Tags, any of which the body part beneath has, like \"human\".") @Optional
                    List<String> tags) {
        /** The field for the tags. */
        public static final String FIELD_TAGS = "tags";
    }

    /**
     * How accessories on a socket move and grow to rest on a body part, as partgen measures it.
     *
     * @param out How much further the part's surface lies than the reference body's along the
     *     socket's resting direction, as a share of its slot's radius; below 0 for a part lower
     *     there.
     * @param scale How much accessories there grow along the character's axes about the socket, or
     *     null for not at all.
     */
    @Doc("How accessories on a socket move and grow to rest on a body part.")
    public record SocketRest(
            @Doc(
                            "How much further its surface lies than the reference body's along"
                                    + " the socket's resting direction, as a share of the slot's"
                                    + " radius.")
                    @Default("0")
                    float out,
            @Doc(
                            "How much accessories there grow about the socket along x, y and z"
                                    + " (across, up, forward), as far as it is wider than the"
                                    + " reference body.")
                    @Optional
                    Vec3 scale) {
        /** The field for the move out. */
        public static final String FIELD_OUT = "out";

        /** The field for the scale. */
        public static final String FIELD_SCALE = "scale";
    }

    /** What sort of part this is. */
    public enum PartKind {
        /** Fills body slots and matches their seam rings. */
        BODY,
        /** Overlaps body slots and hides what it covers. */
        LAYER,
        /** Attaches to a socket. */
        ACCESSORY
    }

    /** How a body part meets its neighbor at a seam. */
    public enum SeamMode {
        /** Its edge is the seam ring, vertex for vertex, so it joins its neighbor without a gap. */
        WELD,
        /**
         * It ends in a shape of its own, like a skeleton arm's bone, and a welded neighbor closes
         * its ring with a cap.
         */
        OPEN
    }

    /**
     * The seams at the edges of the slots a body part fills that no other slot it fills shares:
     * where it meets its neighbors. A whole arm's are the shoulder only.
     *
     * @param body The plan.
     * @return The seams, in the order the slots list them.
     */
    public Set<String> outerSeams(@NonNull BodyPlan body) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (kind == PartKind.BODY) {
            for (String name : fills) {
                BodyPlan.Slot slot = body.slot(name);
                if (slot != null) {
                    slot.seams().forEach(seam -> counts.merge(seam, 1, Integer::sum));
                }
            }
        }
        Set<String> outer = new LinkedHashSet<>();
        counts.forEach(
                (seam, count) -> {
                    if (count == 1) {
                        outer.add(seam);
                    }
                });
        return outer;
    }

    /**
     * How this part meets its neighbor at a seam.
     *
     * @param seam The seam.
     * @return Its mode there: open where it ends, else welding if it names none.
     */
    public SeamMode seamMode(@NonNull String seam) {
        if (ends.contains(seam)) {
            return SeamMode.OPEN;
        }
        return seams.getOrDefault(seam, SeamMode.WELD);
    }

    /**
     * One of the mesh's materials.
     *
     * @param name The material's name in the mesh.
     * @param template The material template it uses.
     * @param channels Which palette channel each tint mask channel takes.
     * @param defaults The color each tint mask channel shows when the design leaves its palette
     *     channel uncolored, as a generated part's own colors.
     */
    @Doc("One of the mesh's materials.")
    public record MaterialSlot(
            @Doc("The material's name in the mesh.") String name,
            @Doc("The material template it uses.") Id template,
            @Doc(
                            "Which palette channel each tint mask channel (r, g, b, a) takes,"
                                    + " like {\"r\": \"primary\"}.")
                    @Optional
                    Map<String, String> channels,
            @Doc(
                            "The color each tint mask channel shows when the design leaves its"
                                    + " palette channel uncolored, like {\"r\": \"#6b4a2f\"}.")
                    @Optional
                    Map<String, Color> defaults) {
        /** The field for the template. */
        public static final String FIELD_TEMPLATE = "template";

        /** The field for the channel mapping. */
        public static final String FIELD_CHANNELS = "channels";

        /** The field for the default colors. */
        public static final String FIELD_DEFAULTS = "defaults";
    }

    /**
     * Where a socket moves to.
     *
     * @param bone The bone it moves to.
     * @param offset Its offset from the bone, in meters.
     * @param rotate Its rotation from the bone, in degrees.
     */
    @Doc("Where a socket moves to.")
    public record SocketMove(
            @Doc("The bone it moves to.") String bone,
            @Doc("Its offset from the bone, in meters.") @Optional Vec3 offset,
            @Doc("Its rotation from the bone, in degrees.") @Optional Vec3 rotate) {
        /** The field for the bone. */
        public static final String FIELD_BONE = "bone";
    }

    /**
     * How an accessory is moved from where its mesh puts it, at rest in model space: scaled and
     * turned about where its socket bone is on the rig's reference body, then moved. The axes are
     * the model's (x across, y up, z forward), not the bone's, so the placement means the same on
     * every skeleton, including ones moved onto the rig from another whose bones point other ways.
     *
     * @param offset How far it moves, in meters.
     * @param rotate How it turns about the x, y and z axes, in degrees, in that order.
     * @param scale How much it grows along its turned x, y and z axes, so a hat can be made
     *     narrower without getting shorter.
     */
    @Doc("Where an accessory sits on its socket, moved from where its mesh puts it.")
    public record Placement(
            @Doc("How far it moves, in meters: x across, y up, z forward.") @Optional Vec3 offset,
            @Doc(
                            "How it turns about the x, y and z axes through its socket, in degrees,"
                                    + " in that order.")
                    @Optional
                    Vec3 rotate,
            @Doc(
                            "How much it grows about its socket: one number to grow evenly, or"
                                    + " [x, y, z] along its own turned axes.")
                    @Default("1")
                    Scale scale) {
        /** Leaves the accessory where its mesh puts it. */
        public static final Placement NONE = new Placement(null, null, Scale.ONE);

        /**
         * A placement that grows evenly.
         *
         * @param offset How far it moves, in meters.
         * @param rotate How it turns about the x, y and z axes, in degrees, in that order.
         * @param scale How much it grows.
         */
        public Placement(Vec3 offset, Vec3 rotate, float scale) {
            this(offset, rotate, Scale.of(scale));
        }

        /** The field for the scale. */
        public static final String FIELD_SCALE = "scale";

        /**
         * This placement moved further.
         *
         * @param by How much further, in meters, in model space.
         * @return The moved placement.
         */
        public Placement movedBy(@NonNull Vector3fc by) {
            Vec3 moved =
                    offset == null
                            ? new Vec3(by.x(), by.y(), by.z())
                            : new Vec3(
                                    offset.x() + by.x(), offset.y() + by.y(), offset.z() + by.z());
            return new Placement(moved, rotate, scale);
        }

        /**
         * The placement as a transform in model space.
         *
         * @param socket Where the socket bone is at rest on the rig's reference body.
         * @param out Where to put it.
         * @return out.
         */
        public Matrix4f matrix(@NonNull Vector3fc socket, @NonNull Matrix4f out) {
            out.translation(socket);
            if (offset != null) {
                out.translate(offset.x(), offset.y(), offset.z());
            }
            if (rotate != null) {
                out.rotateXYZ(
                        (float) Math.toRadians(rotate.x()),
                        (float) Math.toRadians(rotate.y()),
                        (float) Math.toRadians(rotate.z()));
            }
            return out.scale(scale.x(), scale.y(), scale.z())
                    .translate(-socket.x(), -socket.y(), -socket.z());
        }
    }

    /**
     * Whether this is an accessory that goes on an extension chain rather than a socket: one with a
     * chain and no sockets. One with both goes on its socket and moves with the chain too.
     *
     * @return True for a tail, wing and the like.
     */
    public boolean onChain() {
        return kind == PartKind.ACCESSORY && extension != null && fits.isEmpty();
    }

    /**
     * Where this part is listed: the slots or layers it fills, its chain for an accessory on one,
     * or the sockets an accessory fits by name.
     *
     * @return The places, the one it is listed under first.
     */
    public List<String> places() {
        if (onChain()) {
            return List.of(extension);
        }
        return kind == PartKind.ACCESSORY ? fits : fills;
    }

    /**
     * How much longer each of its chain's bones is than the rig's.
     *
     * @param body The plan.
     * @return One scale per bone of its chain from the root out, or null if it has no chain, the
     *     plan lacks it, or its bones are the rig's length.
     */
    public float[] chainLengths(@NonNull BodyPlan body) {
        BodyPlan.Extension chain = extension == null ? null : body.extension(extension);
        if (chain == null || chainLength.isEmpty()) {
            return null;
        }
        float[] lengths = new float[chain.bones().size()];
        boolean longer = false;
        for (int i = 0; i < lengths.length; ++i) {
            Float scale = chainLength.get(chainLength.size() == 1 ? 0 : i % chainLength.size());
            lengths[i] = scale == null ? 1 : scale;
            longer |= lengths[i] != 1;
        }
        return longer ? lengths : null;
    }

    /**
     * How far this part stands out over a body slot, as it gives it.
     *
     * @param slot The body slot.
     * @return The distance in meters, or null if it gives none for the slot.
     */
    public Float standoffOver(@NonNull String slot) {
        Float found = standoff.get(slot);
        return found != null ? found : standoff.get(ANY_SLOT);
    }

    /**
     * How far this part stands out on one side of a body slot, as it gives it.
     *
     * @param slot The body slot.
     * @param side The side, one of {@link BodyPlan.Slot#sides()}.
     * @return The distance as a share of the slot's radius, or null if it gives none for the side.
     */
    public Float standoffOver(@NonNull String slot, @NonNull String side) {
        Map<String, Float> sides = standoffSides.get(slot);
        return sides == null ? null : sides.get(side);
    }

    /**
     * The key for one side of a body slot, as form targets and side standoffs are named.
     *
     * @param slot The body slot.
     * @param side The side.
     * @return The slot and side joined by {@link #SIDE_SEPARATOR}.
     */
    public static String sideKey(@NonNull String slot, @NonNull String side) {
        return slot + SIDE_SEPARATOR + side;
    }

    /**
     * The body slot of a key that may name one of its sides.
     *
     * @param key A slot, or a slot and side (see {@link #sideKey}).
     * @return The slot.
     */
    public static String slotOfKey(@NonNull String key) {
        int at = key.indexOf(SIDE_SEPARATOR);
        return at < 0 ? key : key.substring(0, at);
    }

    /**
     * Whether this part covers body slots as clothing does: a layer, or a body part that covers
     * slots beyond those it fills, which counts as a layer on those slots.
     *
     * @return True if so.
     */
    public boolean covering() {
        return kind == PartKind.LAYER || kind == PartKind.BODY && !covers.isEmpty();
    }

    /**
     * Whether this body part can take the place of another, as an outfit or equipment wears it over
     * the body design's, or this layer can go over a body part in a slot it covers.
     *
     * @param beneath The body part beneath it.
     * @return True if it names none, or the part beneath has one of its tags.
     */
    public boolean canReplace(@NonNull Part beneath) {
        return replaces == null
                || replaces.tags().isEmpty()
                || replaces.tags().stream().anyMatch(beneath.tags()::contains);
    }

    /**
     * Where this covering part stacks among the layers over the slots it covers: a body part's own
     * order, or the highest of the layers a layer fills.
     *
     * @param plan The body plan.
     * @return The order, or {@link Integer#MIN_VALUE} for a part that covers nothing.
     */
    public int coveringOrder(@NonNull BodyPlan plan) {
        if (kind == PartKind.BODY) {
            return covers.isEmpty() ? Integer.MIN_VALUE : order;
        }
        int highest = Integer.MIN_VALUE;
        if (kind == PartKind.LAYER) {
            for (String fill : fills) {
                BodyPlan.Layer layer = plan.layer(fill);
                if (layer != null) {
                    highest = Math.max(highest, layer.order());
                }
            }
        }
        return highest;
    }

    /**
     * The body slots beyond the seams a body part ends at, like the hand past a forearm stump's
     * wrist: what hangs from it, which the editor leaves empty.
     *
     * @param plan The plan, whose slots meet at seams.
     * @return The slots; empty if it ends at no seam.
     */
    public Set<String> slotsCutOff(@NonNull BodyPlan plan) {
        Set<String> cut = new LinkedHashSet<>();
        if (kind != PartKind.BODY || ends.isEmpty()) {
            return cut;
        }
        // Out from each seam it ends at, slot by slot through their seams, never back into its own
        Deque<String> seamsLeft = new ArrayDeque<>(ends);
        Set<String> crossed = new HashSet<>(ends);
        while (!seamsLeft.isEmpty()) {
            String seam = seamsLeft.poll();
            for (BodyPlan.Slot slot : plan.slots()) {
                if (slot.seams().contains(seam)
                        && !fills.contains(slot.id())
                        && cut.add(slot.id())) {
                    for (String next : slot.seams()) {
                        if (crossed.add(next)) {
                            seamsLeft.add(next);
                        }
                    }
                }
            }
        }
        return cut;
    }

    /**
     * The body slots this part covers as clothing does.
     *
     * @param plan The body plan.
     * @return For a layer, its own covered slots if it gives them, else those of the layers it
     *     fills; for a body part, the slots it covers beyond those it fills; empty for accessories.
     */
    public Set<String> coveredSlots(@NonNull BodyPlan plan) {
        if (kind == PartKind.BODY) {
            return new LinkedHashSet<>(covers);
        }
        if (kind != PartKind.LAYER) {
            return Set.of();
        }
        if (!covers.isEmpty()) {
            return new LinkedHashSet<>(covers);
        }
        Set<String> slots = new LinkedHashSet<>();
        for (String fill : fills) {
            BodyPlan.Layer layer = plan.layer(fill);
            if (layer != null) {
                slots.addAll(layer.covers());
            }
        }
        return slots;
    }

    /**
     * Where this accessory sits on a variant.
     *
     * @param variant The variant.
     * @return Its placement for the variant, else for any variant, else {@link Placement#NONE}.
     */
    public Placement placementFor(@NonNull String variant) {
        Placement found = placement.get(variant);
        if (found == null) {
            found = placement.get(ANY_VARIANT);
        }
        return found == null ? Placement.NONE : found;
    }

    @Override
    public void check(Checks checks) {
        String planPath = JsonPath.at(FIELD_PLAN);
        BodyPlan body = checks.require(BodyPlan.class, plan, planPath);
        Rig rig = body == null ? null : checks.require(Rig.class, body.rig(), planPath);

        checkKind(checks);
        if (conflicts.contains(id)) {
            checks.error(JsonPath.at(FIELD_CONFLICTS), "A part can't conflict with itself");
        }
        checkMaterials(checks, body);
        if (body == null) {
            return;
        }

        for (int i = 0; i < fills.size(); ++i) {
            String name = fills.get(i);
            String path = JsonPath.at(FIELD_FILLS, i);
            if (kind == PartKind.BODY) {
                BodyPlan.Slot slot = body.slot(name);
                if (slot == null) {
                    checks.error(path, BodyPlan.NO_BODY_SLOT + name + "'");
                } else if (mirror && slot.mirrorOf() == null) {
                    checks.error(path, "The slot '" + name + "' has no mirror to make");
                }
            } else if (kind == PartKind.LAYER && body.layer(name) == null) {
                checks.error(path, "The plan has no layer '" + name + "'");
            }
        }
        if (mirror && kind != PartKind.BODY) {
            checks.error(JsonPath.at(FIELD_MIRROR), "Only body parts are mirrored");
        }
        if (!seams.isEmpty() && kind != PartKind.BODY) {
            checks.error(JsonPath.at(FIELD_SEAMS), "Only body parts meet others at seams");
        } else {
            Set<String> outer = outerSeams(body);
            for (String seam : seams.keySet()) {
                if (!outer.contains(seam)) {
                    checks.error(
                            JsonPath.field(JsonPath.at(FIELD_SEAMS), seam),
                            "'"
                                    + seam
                                    + "' isn't a seam where this part meets a neighbor; its"
                                    + " outer seams are "
                                    + outer);
                }
            }
        }
        for (int i = 0; i < fits.size(); ++i) {
            String fit = fits.get(i);
            boolean found =
                    body.sockets().stream()
                            .anyMatch(s -> s.id().equals(fit) || fit.equals(s.type()));
            if (!found) {
                checks.error(
                        JsonPath.at(FIELD_FITS, i),
                        "The plan has no socket or socket type '" + fit + "'");
            }
        }
        BodyPlan.Extension chain = extension == null ? null : body.extension(extension);
        if (extension != null && chain == null) {
            checks.error(
                    JsonPath.at(FIELD_EXTENSION), "The plan has no extension '" + extension + "'");
        }
        checkChainLength(checks, chain);
        for (String key : meshes.keySet()) {
            int at = key.indexOf(FORM_SEPARATOR);
            String variant = at < 0 ? key : key.substring(0, at);
            String path = JsonPath.field(JsonPath.at(FIELD_MESHES), key);
            if (!ANY_VARIANT.equals(variant) && body.variant(variant) == null) {
                checks.error(path, "The plan has no variant '" + variant + "'");
            }
            if (at >= 0 && body.formIndex(key.substring(at + 1)) < 0) {
                checks.error(path, NO_FORM + key.substring(at + 1) + "'");
            }
        }
        if (form != null) {
            if (kind != PartKind.BODY) {
                checks.error(JsonPath.at(FIELD_FORM), "Only body parts have a clothing form");
            } else if (body.formIndex(form) < 0) {
                checks.error(JsonPath.at(FIELD_FORM), NO_FORM + form + "'");
            }
        }
        if (!standoff.isEmpty() && kind == PartKind.ACCESSORY) {
            checks.error(JsonPath.at(FIELD_STANDOFF), "Only body parts and layers have a standoff");
        }
        checkStandoffSides(checks, body);
        checkRests(checks, body);
        if (!covers.isEmpty() && kind == PartKind.ACCESSORY) {
            checks.error(
                    JsonPath.at(FIELD_COVERS),
                    "Only layers and body parts cover slots of their own");
        }
        for (int i = 0; i < covers.size(); ++i) {
            if (body.slot(covers.get(i)) == null) {
                checks.error(
                        JsonPath.at(FIELD_COVERS, i), BodyPlan.NO_BODY_SLOT + covers.get(i) + "'");
            } else if (kind == PartKind.BODY && fills.contains(covers.get(i))) {
                checks.error(
                        JsonPath.at(FIELD_COVERS, i),
                        "It fills '" + covers.get(i) + "', so it can't cover it too");
            }
        }
        if (order != 0 && (kind != PartKind.BODY || covers.isEmpty())) {
            checks.error(
                    JsonPath.at(FIELD_ORDER),
                    "Only body parts that cover slots stack among layers; a layer's order is its"
                            + " layer's");
        }
        if (replaces != null && kind == PartKind.ACCESSORY) {
            checks.error(
                    JsonPath.at(FIELD_REPLACES),
                    "Only body parts take another's place, and layers go over others");
        }
        if (fitsOver != null) {
            if (!covering()) {
                checks.error(
                        JsonPath.at(FIELD_FITS_OVER),
                        "Only layers and body parts that cover slots fit over others");
            } else if (body.formIndex(fitsOver) < 0) {
                checks.error(JsonPath.at(FIELD_FITS_OVER), NO_FORM + fitsOver + "'");
            }
        }
        checkUnclothed(checks, body);
        if (!ends.isEmpty() && kind != PartKind.BODY) {
            checks.error(JsonPath.at(FIELD_ENDS), "Only body parts end at a seam");
        } else if (!ends.isEmpty()) {
            Set<String> outer = outerSeams(body);
            for (int i = 0; i < ends.size(); ++i) {
                if (!outer.contains(ends.get(i))) {
                    checks.error(
                            JsonPath.at(FIELD_ENDS, i),
                            "'" + ends.get(i) + "' isn't one of its outer seams");
                }
            }
        }
        standoff.forEach(
                (slot, meters) -> {
                    String path = JsonPath.at(FIELD_STANDOFF);
                    if (!ANY_SLOT.equals(slot) && body.slot(slot) == null) {
                        checks.error(path, BodyPlan.NO_BODY_SLOT + slot + "'");
                    } else if (meters == null || meters < 0) {
                        checks.error(path, "A standoff can't be below 0");
                    }
                });
        for (int i = 0; i < hidesLayers.size(); ++i) {
            if (body.layer(hidesLayers.get(i)) == null) {
                checks.error(
                        JsonPath.at(FIELD_HIDES_LAYERS, i),
                        "The plan has no layer '" + hidesLayers.get(i) + "'");
            }
        }
        sockets.forEach(
                (socket, move) -> {
                    String path = JsonPath.field(JsonPath.at(FIELD_SOCKETS), socket);
                    if (body.socket(socket) == null) {
                        checks.error(path, "The plan has no socket '" + socket + "'");
                    }
                    if (rig != null && rig.bone(move.bone()) == null) {
                        checks.error(
                                JsonPath.field(path, SocketMove.FIELD_BONE),
                                "The rig has no bone named '" + move.bone() + "'");
                    }
                });
        checkRelated(checks, conflicts, FIELD_CONFLICTS);
        checkRelated(checks, requires, FIELD_REQUIRES);
        checkPair(checks, body);
        List<Slider> allSliders = checks.all(Slider.class);
        for (int i = 0; i < locksSliders.size(); ++i) {
            String name = locksSliders.get(i);
            boolean known =
                    allSliders.stream()
                            .anyMatch(
                                    s -> name.equals(s.group()) || s.id().toString().equals(name));
            if (!known) {
                checks.error(
                        JsonPath.at(FIELD_LOCKS_SLIDERS, i),
                        "There is no slider or slider group '" + name + "'");
            }
        }
        for (int i = 0; i < hidesSockets.size(); ++i) {
            String hidden = hidesSockets.get(i);
            if (body.sockets().stream()
                    .noneMatch(s -> s.id().equals(hidden) || hidden.equals(s.type()))) {
                checks.error(
                        JsonPath.at(FIELD_HIDES_SOCKETS, i),
                        "The plan has no socket or socket type '" + hidden + "'");
            }
        }
        for (int i = 0; i < fx.size(); ++i) {
            fx.get(i)
                    .check(
                            body,
                            rig,
                            (effect, path) -> checks.require(Fx.class, effect, path),
                            checks,
                            JsonPath.at(FIELD_FX, i));
        }
    }

    /**
     * Check that the fields used fit the kind of part.
     *
     * @param checks Where problems go.
     */
    private void checkKind(Checks checks) {
        switch (kind) {
            case BODY, LAYER -> {
                if (fills.isEmpty()) {
                    checks.error(
                            JsonPath.at(FIELD_FILLS),
                            "A " + DataFormat.enumName(kind) + " part must fill something");
                }
                if (!fits.isEmpty() || !placement.isEmpty()) {
                    checks.error(
                            JsonPath.ROOT,
                            "Only accessories use " + FIELD_FITS + " and " + FIELD_PLACEMENT);
                }
                if (kind == PartKind.BODY && extension != null) {
                    checks.error(
                            JsonPath.at(FIELD_EXTENSION),
                            "Only accessories and layers move with an extension chain");
                }
            }
            case ACCESSORY -> {
                if (!fills.isEmpty()) {
                    checks.error(
                            JsonPath.at(FIELD_FILLS),
                            "Accessories go on sockets or chains, so they don't fill anything");
                }
                if (fits.isEmpty() && extension == null) {
                    checks.error(
                            JsonPath.at(FIELD_FITS),
                            "An accessory needs a socket it fits or an extension chain");
                }
                if (onChain() && !placement.isEmpty()) {
                    checks.error(
                            JsonPath.at(FIELD_PLACEMENT),
                            "An accessory on a chain is placed by its chain, not a placement");
                }
                placement.forEach(
                        (variant, place) -> {
                            if (!place.scale().isPositive()) {
                                checks.error(
                                        JsonPath.field(
                                                JsonPath.field(
                                                        JsonPath.at(FIELD_PLACEMENT), variant),
                                                Placement.FIELD_SCALE),
                                        "A placement's scale is above 0 along every axis");
                            }
                        });
            }
        }
    }

    /**
     * Check the chain length: only for parts on a chain, one scale or one per bone, each above 0.
     *
     * @param checks Where problems go.
     * @param chain The part's chain, or null if it has none or the plan lacks it.
     */
    private void checkChainLength(Checks checks, BodyPlan.Extension chain) {
        if (chainLength.isEmpty()) {
            return;
        }
        String path = JsonPath.at(FIELD_CHAIN_LENGTH);
        if (extension == null) {
            checks.error(path, "Only parts on an extension chain set its length");
            return;
        }
        if (chain != null
                && chainLength.size() != 1
                && chainLength.size() != chain.bones().size()) {
            checks.error(
                    path,
                    "Give one scale, or one for each of the chain's "
                            + chain.bones().size()
                            + " bones");
        }
        for (int i = 0; i < chainLength.size(); ++i) {
            Float scale = chainLength.get(i);
            if (scale == null || scale <= 0) {
                checks.error(JsonPath.at(FIELD_CHAIN_LENGTH, i), "A chain length is above 0");
            }
        }
    }

    /**
     * Check the standoffs by side: only for body parts, on the plan's slots and their sides, none
     * below 0.
     *
     * @param checks Where problems go.
     * @param body The plan, or null if it is missing.
     */
    private void checkStandoffSides(Checks checks, BodyPlan body) {
        if (standoffSides.isEmpty()) {
            return;
        }
        if (kind != PartKind.BODY) {
            checks.error(
                    JsonPath.at(FIELD_STANDOFF_SIDES), "Only body parts have standoffs by side");
            return;
        }
        standoffSides.forEach(
                (slotName, sides) -> {
                    String path = JsonPath.field(JsonPath.at(FIELD_STANDOFF_SIDES), slotName);
                    BodyPlan.Slot slot = body == null ? null : body.slot(slotName);
                    if (body != null && slot == null) {
                        checks.error(path, BodyPlan.NO_BODY_SLOT + slotName + "'");
                        return;
                    }
                    sides.forEach(
                            (side, share) -> {
                                String at = JsonPath.field(path, side);
                                if (slot != null && !slot.sides().contains(side)) {
                                    checks.error(
                                            at,
                                            "The slot's sides are "
                                                    + String.join(", ", slot.sides()));
                                } else if (share == null || share < 0) {
                                    checks.error(at, "A standoff can't be below 0");
                                }
                            });
                });
    }

    /**
     * Check how accessories rest on it: only for body parts, on the plan's resting sockets, with
     * scales above 0.
     *
     * @param checks Where problems go.
     * @param body The plan, or null if it is missing.
     */
    private void checkRests(Checks checks, BodyPlan body) {
        if (rests.isEmpty()) {
            return;
        }
        if (kind != PartKind.BODY) {
            checks.error(
                    JsonPath.at(FIELD_RESTS), "Only body parts say how accessories rest on them");
            return;
        }
        rests.forEach(
                (socketName, rest) -> {
                    String path = JsonPath.field(JsonPath.at(FIELD_RESTS), socketName);
                    BodyPlan.Socket socket = body == null ? null : body.socket(socketName);
                    if (body != null && (socket == null || socket.rests() == null)) {
                        checks.error(
                                path, "The plan has no socket '" + socketName + "' that rests");
                        return;
                    }
                    Vec3 scale = rest == null ? null : rest.scale();
                    if (scale != null && !(scale.x() > 0 && scale.y() > 0 && scale.z() > 0)) {
                        checks.error(
                                JsonPath.field(path, SocketRest.FIELD_SCALE),
                                "A scale must be above 0");
                    }
                });
    }

    /**
     * Check the material slots' templates and channels.
     *
     * @param checks Where problems go.
     * @param body The plan, or null if it is missing.
     */
    private void checkMaterials(Checks checks, BodyPlan body) {
        for (int i = 0; i < materialSlots.size(); ++i) {
            MaterialSlot slot = materialSlots.get(i);
            String path = JsonPath.at(FIELD_MATERIAL_SLOTS, i);
            checks.require(
                    MaterialTemplate.class,
                    slot.template(),
                    JsonPath.field(path, MaterialSlot.FIELD_TEMPLATE));
            String channelsPath = JsonPath.field(path, MaterialSlot.FIELD_CHANNELS);
            slot.channels()
                    .forEach(
                            (mask, channel) -> {
                                String channelPath = JsonPath.field(channelsPath, mask);
                                if (!MASK_CHANNELS.contains(mask)) {
                                    checks.error(
                                            channelPath,
                                            "Tint mask channels are r, g, b and a, not '"
                                                    + mask
                                                    + "'");
                                }
                                if (body != null && !body.hasChannel(channel)) {
                                    checks.error(
                                            channelPath,
                                            "The plan has no palette channel '" + channel + "'");
                                }
                            });
            String defaultsPath = JsonPath.field(path, MaterialSlot.FIELD_DEFAULTS);
            for (String mask : slot.defaults().keySet()) {
                if (!slot.channels().containsKey(mask)) {
                    checks.error(
                            JsonPath.field(defaultsPath, mask),
                            "The tint mask channel '" + mask + "' takes no palette channel");
                }
            }
        }
    }

    /**
     * Checks the slots a body part leaves unclothed are slots it fills.
     *
     * @param checks Where problems go.
     * @param body The plan.
     */
    private void checkUnclothed(Checks checks, BodyPlan body) {
        if (!unclothed.isEmpty() && kind != PartKind.BODY) {
            checks.error(JsonPath.at(FIELD_UNCLOTHED), "Only body parts leave slots unclothed");
            return;
        }
        for (int i = 0; i < unclothed.size(); ++i) {
            String slot = unclothed.get(i);
            if (body.slot(slot) == null) {
                checks.error(JsonPath.at(FIELD_UNCLOTHED, i), BodyPlan.NO_BODY_SLOT + slot + "'");
            } else if (!fills.contains(slot)) {
                checks.error(
                        JsonPath.at(FIELD_UNCLOTHED, i),
                        "It doesn't fill '" + slot + "', so it can't leave it unclothed");
            }
        }
    }

    /**
     * Check that the other side's part exists, is the same kind for the same plan, names this one
     * back if it names any, and goes in the mirrored places, leaving the mirrored slots unclothed.
     *
     * @param checks Where problems go.
     * @param body The plan.
     */
    private void checkPair(Checks checks, BodyPlan body) {
        if (pair == null) {
            return;
        }
        String path = JsonPath.at(FIELD_PAIR);
        if (pair.equals(id)) {
            checks.error(path, "A part can't be its own pair");
            return;
        }
        Part other = checks.require(Part.class, pair, path);
        if (other == null) {
            return;
        }
        if (other.kind() != kind || !other.plan().equals(plan)) {
            checks.error(path, "'" + pair + "' isn't the same kind of part for the same plan");
            return;
        }
        if (other.pair() != null && !other.pair().equals(id)) {
            checks.error(path, "'" + pair + "' pairs with " + other.pair() + " instead");
        }
        List<String> places = places();
        List<String> otherPlaces = other.places();
        Set<String> expected = new LinkedHashSet<>();
        places.forEach(place -> expected.add(mirrored(body, place)));
        if (!new LinkedHashSet<>(otherPlaces).equals(expected)) {
            checks.error(
                    path,
                    "'"
                            + pair
                            + "' should go in the other side's places "
                            + expected
                            + ", not "
                            + otherPlaces);
        }
        Set<String> expectedUnclothed = new LinkedHashSet<>();
        unclothed.forEach(slot -> expectedUnclothed.add(mirrored(body, slot)));
        if (!new LinkedHashSet<>(other.unclothed()).equals(expectedUnclothed)) {
            checks.error(
                    path,
                    "'"
                            + pair
                            + "' should leave the other side's slots "
                            + expectedUnclothed
                            + " unclothed, not "
                            + other.unclothed());
        }
    }

    /**
     * The place on the other side: a slot's mirror, else the name with .L and .R swapped, else the
     * place itself, for places in the middle.
     *
     * @param body The plan.
     * @param place A slot, layer or socket name or type.
     * @return The mirrored place.
     */
    public static String mirrored(@NonNull BodyPlan body, @NonNull String place) {
        BodyPlan.Slot slot = body.slot(place);
        if (slot != null && slot.mirrorOf() != null) {
            return slot.mirrorOf();
        }
        if (place.endsWith(".L")) {
            return place.substring(0, place.length() - 2) + ".R";
        }
        if (place.endsWith(".R")) {
            return place.substring(0, place.length() - 2) + ".L";
        }
        return place;
    }

    /**
     * Check that related parts exist and are for the same plan.
     *
     * @param checks Where problems go.
     * @param parts The related parts.
     * @param field The field they are listed in.
     */
    private void checkRelated(Checks checks, List<Id> parts, String field) {
        for (int i = 0; i < parts.size(); ++i) {
            String path = JsonPath.at(field, i);
            Part other = checks.require(Part.class, parts.get(i), path);
            if (other != null && !other.plan().equals(plan)) {
                checks.error(
                        path,
                        "'" + other.id() + "' is for the plan " + other.plan() + ", not " + plan);
            }
        }
    }
}
