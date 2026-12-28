package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Color;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Vec3;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.DecalUse;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.FxUse;
import com.ikalagaming.characters.definition.Item;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.registry.CharacterRegistry;

import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a character shows: its design with its equipment on top. Worn items replace the design's
 * parts in their layers, held items go to sockets their slots allow, items and parts hide the
 * layers they say, and items' styles come before the design's, in the order of the plan's equipment
 * slots. The real item picks the style; a look shown in its place only changes what is drawn.
 * Hidden items show nothing, so what is under them shows. Parts that can't be worn together are
 * settled by {@link WearRules}, and sockets worn parts cover show nothing.
 *
 * @author Ches Burks
 */
public final class LookStack {
    /**
     * A held item, placed in a socket.
     *
     * @param slot The equipment slot it is in.
     * @param item The look drawn.
     * @param look Its look on the plan.
     * @param socket The socket it is in.
     * @param dye Its dye colors, by palette channel.
     */
    public record Held(
            @NonNull String slot,
            @NonNull Id item,
            Item.@NonNull Look look,
            BodyPlan.@NonNull Socket socket,
            @NonNull Map<String, Color> dye) {
        /**
         * How it sits in its socket.
         *
         * @return The attach, or null for its mesh as it is.
         */
        public Item.Attach attach() {
            return look.attachFor(socket);
        }
    }

    /**
     * What a character shows.
     *
     * @param worn The parts worn, by the slot or layer they are listed under.
     * @param held The held items.
     * @param styles The styles to move in, the first winning.
     * @param fx The design's own effects, less those on covered sockets.
     * @param itemFx The effects the items carry, less those on covered sockets.
     * @param dyes Dye colors for worn items' parts, by part.
     * @param forms The clothing form each worn layer is shown in, by the place it is listed under;
     *     layers shown on the reference body's form are left out.
     * @param slotForms The clothing form of the body part in each body slot, for layers whose
     *     meshes push out slot by slot; slots on the reference body's form are left out.
     * @param decal The design's decal, or null for none.
     */
    public record Shown(
            @NonNull Map<String, Id> worn,
            @NonNull List<Held> held,
            @NonNull List<Id> styles,
            @NonNull List<FxUse> fx,
            @NonNull List<FxUse> itemFx,
            @NonNull Map<Id, Map<String, Color>> dyes,
            @NonNull Map<String, String> forms,
            @NonNull Map<String, String> slotForms,
            DecalUse decal) {}

    /**
     * Work out what a character shows.
     *
     * @param design The design.
     * @param equipment What it has equipped.
     * @param registry The loaded definitions.
     * @return What it shows.
     * @throws IllegalArgumentException If the design's plan isn't loaded.
     */
    public static Shown resolve(
            @NonNull Design design,
            @NonNull Equipment equipment,
            @NonNull CharacterRegistry registry) {
        BodyPlan plan = registry.get(BodyPlan.class, design.plan());
        if (plan == null) {
            throw new IllegalArgumentException("No loaded plan " + design.plan());
        }
        Map<String, Id> worn = design.worn(plan, id -> registry.get(Part.class, id));
        Set<String> hiddenLayers = new HashSet<>();
        List<Held> held = new ArrayList<>();
        List<Id> styles = new ArrayList<>();
        List<FxUse> fx = new ArrayList<>(design.fx());
        List<FxUse> itemFx = new ArrayList<>();
        Map<Id, Map<String, Color>> dyes = new HashMap<>();
        Map<String, Integer> socketUse = new HashMap<>();

        for (BodyPlan.EquipmentSlot slot : plan.equipment()) {
            Equipment.Equipped equipped = equipment.slots().get(slot.id());
            if (equipped == null) {
                continue;
            }
            Item real = registry.get(Item.class, equipped.item());
            Item.Look realLook = real == null ? null : real.lookOn(plan.id());
            if (realLook == null) {
                continue;
            }
            if (realLook.style() != null) {
                styles.add(realLook.style());
            }
            if (equipped.hidden()) {
                continue;
            }
            Item shown = registry.get(Item.class, equipped.shown());
            Item.Look look = shown == null ? null : shown.lookOn(plan.id());
            if (look == null) {
                continue;
            }
            hiddenLayers.addAll(look.hidesLayers());
            if (look.part() != null) {
                itemFx.addAll(look.fx());
                Part part = registry.get(Part.class, look.part());
                if (part != null) {
                    // Both sides of a pair, like boots, each only over a part it can replace
                    List<Part> sides = new ArrayList<>(List.of(part));
                    Part pair = part.pair() == null ? null : registry.get(Part.class, part.pair());
                    if (pair != null && part.kind() == Part.PartKind.BODY) {
                        sides.add(pair);
                    }
                    for (Part side : sides) {
                        if (canReplace(worn, side, plan, registry)) {
                            putWorn(worn, side, registry);
                            if (!equipped.dye().isEmpty()) {
                                dyes.put(side.id(), equipped.dye());
                            }
                        }
                    }
                }
            } else {
                BodyPlan.Socket socket = place(plan, slot, look, equipped, socketUse);
                if (socket != null) {
                    Held item = new Held(slot.id(), shown.id(), look, socket, equipped.dye());
                    held.add(item);
                    for (FxUse use : look.fx()) {
                        itemFx.add(onItem(use, item));
                    }
                }
            }
        }
        if (design.style() != null) {
            styles.add(design.style());
        }
        // What can't be worn together goes, the later winning, so worn items beat the design
        Map<String, Id> settled =
                new LinkedHashMap<>(
                        WearRules.settle(plan, worn, partId -> registry.get(Part.class, partId)));
        List<Part> wornParts = new ArrayList<>();
        for (Id partId : settled.values()) {
            Part part = registry.get(Part.class, partId);
            if (part != null) {
                wornParts.add(part);
            }
        }
        hiddenLayers.addAll(WearRules.hiddenLayers(wornParts));
        Set<String> hiddenSockets = WearRules.hiddenSockets(wornParts);
        settled.entrySet()
                .removeIf(
                        entry -> {
                            Part part = registry.get(Part.class, entry.getValue());
                            if (part == null) {
                                return false;
                            }
                            if (part.kind() == Part.PartKind.LAYER) {
                                return part.fills().stream().anyMatch(hiddenLayers::contains);
                            }
                            if (part.kind() == Part.PartKind.BODY) {
                                return false;
                            }
                            BodyPlan.Socket socket = plan.socket(entry.getKey());
                            return part.kind() == Part.PartKind.ACCESSORY
                                    && socket != null
                                    && WearRules.hides(socket, hiddenSockets);
                        });
        // Covered sockets show nothing: no held items, no effects
        held.removeIf(item -> WearRules.hides(item.socket(), hiddenSockets));
        fx = uncovered(fx, plan, hiddenSockets);
        itemFx = uncovered(itemFx, plan, hiddenSockets);
        // Layers over bulky body parts show their mesh for the thickest form under them
        Map<String, String> forms = new LinkedHashMap<>();
        settled.forEach(
                (place, partId) -> {
                    Part part = registry.get(Part.class, partId);
                    if (part != null && part.covering()) {
                        String form = WearRules.formFor(plan, part, wornParts);
                        if (form != null) {
                            forms.put(place, form);
                        }
                    }
                });
        return new Shown(
                settled,
                held,
                styles,
                fx,
                itemFx,
                dyes,
                forms,
                WearRules.slotForms(plan, wornParts),
                design.decal());
    }

    /**
     * The effects that show: those on no socket that worn parts cover.
     *
     * @param uses The effects.
     * @param plan The plan.
     * @param worn The worn parts.
     * @return Those of them that show.
     */
    public static List<FxUse> uncovered(
            @NonNull List<FxUse> uses, @NonNull BodyPlan plan, @NonNull Collection<Part> worn) {
        return uncovered(uses, plan, WearRules.hiddenSockets(worn));
    }

    /**
     * The effects that show: those on no covered socket.
     *
     * @param uses The effects.
     * @param plan The plan.
     * @param hiddenSockets The sockets covered, by name or type.
     * @return Those of them that show.
     */
    private static List<FxUse> uncovered(
            List<FxUse> uses, BodyPlan plan, Set<String> hiddenSockets) {
        return uses.stream().filter(use -> !covered(use, plan, hiddenSockets)).toList();
    }

    /**
     * Whether an effect is on a socket that worn parts cover.
     *
     * @param use The effect.
     * @param plan The plan.
     * @param hiddenSockets The sockets covered, by name or type.
     * @return True if so, false for one on a bone or on no socket the plan has.
     */
    private static boolean covered(FxUse use, BodyPlan plan, Set<String> hiddenSockets) {
        BodyPlan.Socket socket = use.socket() == null ? null : plan.socket(use.socket());
        return socket != null && WearRules.hides(socket, hiddenSockets);
    }

    /**
     * An effect of a held item, moved onto the item's socket if it sits on the item.
     *
     * @param use The effect.
     * @param item The held item.
     * @return The effect as placed.
     */
    private static FxUse onItem(FxUse use, Held item) {
        if (use.bone() != null || use.socket() != null) {
            return use;
        }
        Matrix4f attach = new Matrix4f();
        Item.Attach how = item.attach();
        if (how != null && how.offset() != null) {
            attach.translate(how.offset().x(), how.offset().y(), how.offset().z());
        }
        if (how != null && how.rotate() != null) {
            attach.rotateXYZ(
                    (float) Math.toRadians(how.rotate().x()),
                    (float) Math.toRadians(how.rotate().y()),
                    (float) Math.toRadians(how.rotate().z()));
        }
        return use.onSocket(
                item.socket().id(),
                moved(attach, use.offsetOrZero()),
                use.to() == null ? null : moved(attach, use.to()));
    }

    /**
     * A point moved by a matrix.
     *
     * @param matrix The matrix.
     * @param point The point.
     * @return The moved point.
     */
    private static Vec3 moved(Matrix4f matrix, Vec3 point) {
        Vector3f at = matrix.transformPosition(new Vector3f(point.x(), point.y(), point.z()));
        return new Vec3(at.x, at.y, at.z);
    }

    /**
     * Whether a part can be worn over what fills its slots now: each body part there is one a body
     * part can take the place of, or a layer can go over in the slots it covers. Accessories always
     * can.
     *
     * @param worn The parts worn.
     * @param part The part.
     * @param plan The body plan, whose layers say what a layer covers.
     * @param registry The loaded definitions.
     * @return True if so.
     */
    private static boolean canReplace(
            Map<String, Id> worn, Part part, BodyPlan plan, CharacterRegistry registry) {
        if (part.kind() == Part.PartKind.ACCESSORY) {
            return true;
        }
        Set<String> slots =
                part.kind() == Part.PartKind.BODY
                        ? Set.copyOf(part.fills())
                        : part.coveredSlots(plan);
        for (Id wornId : worn.values()) {
            Part beneath = registry.get(Part.class, wornId);
            if (beneath != null
                    && beneath.kind() == Part.PartKind.BODY
                    && beneath.fills().stream().anyMatch(slots::contains)
                    && !part.canReplace(beneath)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Wear a part, taking off whatever filled the places it fills.
     *
     * @param worn The parts worn, changed.
     * @param part The part.
     * @param registry The loaded definitions.
     */
    private static void putWorn(Map<String, Id> worn, Part part, CharacterRegistry registry) {
        worn.entrySet()
                .removeIf(
                        entry -> {
                            Part other = registry.get(Part.class, entry.getValue());
                            return other != null
                                    && other.fills().stream().anyMatch(part.fills()::contains);
                        });
        Map<String, Id> reordered = new LinkedHashMap<>(worn);
        reordered.put(part.fills().getFirst(), part.id());
        worn.clear();
        worn.putAll(reordered);
    }

    /**
     * The socket a held item goes in: the first its state names that its slot allows and that has
     * room.
     *
     * @param plan The plan.
     * @param slot The equipment slot.
     * @param look The item's look.
     * @param equipped The equipped item.
     * @param socketUse How many items each socket holds so far, changed.
     * @return The socket, or null if none has room.
     */
    private static BodyPlan.Socket place(
            BodyPlan plan,
            BodyPlan.EquipmentSlot slot,
            Item.Look look,
            Equipment.Equipped equipped,
            Map<String, Integer> socketUse) {
        String state = equipped.state();
        if (state == null || !look.states().containsKey(state)) {
            state = look.firstState();
        }
        if (state == null) {
            return null;
        }
        Set<BodyPlan.Socket> allowed = new LinkedHashSet<>();
        slot.sockets().forEach(listed -> allowed.addAll(plan.socketsFor(listed)));
        for (BodyPlan.Socket socket : plan.socketsFor(look.states().get(state))) {
            int used = socketUse.getOrDefault(socket.id(), 0);
            if (allowed.contains(socket) && used < socket.max()) {
                socketUse.put(socket.id(), used + 1);
                return socket;
            }
        }
        return null;
    }

    /** Nothing to make. */
    private LookStack() {}
}
