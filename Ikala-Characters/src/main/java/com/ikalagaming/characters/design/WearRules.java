package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Slider;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The rules for what can be worn together, shared by the editor, the shown look and design checks
 * so they never disagree:
 *
 * <ul>
 *   <li>Two parts clash if either lists the other in its conflicts, or they share one of the plan's
 *       exclusive tags, like two "cloth" pieces.
 *   <li>A part needs the parts it requires.
 *   <li>Worn parts hide layers, sockets (the accessories and effects there) and sliders they name.
 * </ul>
 *
 * <p>In the editor a body part also locks out what can't go with it (see {@link #locksOut}): what
 * is too thin to go over it, what would hang from a stump, and clothing only for slots it leaves
 * unclothed. Locks are the editor's only; a game wears clothing and armor items over any body,
 * fitting them by forms and standoffs and leaving off what lies over unclothed slots (see {@link
 * #unclothedSlots}).
 *
 * @author Ches Burks
 */
public final class WearRules {
    private WearRules() {}

    /**
     * Whether two parts can't be worn together.
     *
     * @param plan The plan.
     * @param a One part.
     * @param b The other.
     * @return True if either conflicts with the other, or they share an exclusive tag.
     */
    public static boolean clash(@NonNull BodyPlan plan, @NonNull Part a, @NonNull Part b) {
        if (a.id().equals(b.id())) {
            return false;
        }
        return a.conflicts().contains(b.id())
                || b.conflicts().contains(a.id())
                || (!paired(a, b) && sharedExclusiveTag(plan, a, b) != null);
    }

    /**
     * Whether two parts are each other's other side, like a pair of wings, which are worn together
     * even when they share an exclusive tag.
     *
     * @param a One part.
     * @param b The other.
     * @return True if either names the other as its pair.
     */
    public static boolean paired(@NonNull Part a, @NonNull Part b) {
        return b.id().equals(a.pair()) || a.id().equals(b.pair());
    }

    /**
     * Whether a body part locks another part out in the editor, one rule for slots and layers:
     *
     * <ul>
     *   <li>By its size: a part covering one of its slots that fits over only thinner clothing
     *       forms than the body part's, like tights over a bulky arm. A covering made for its form,
     *       or giving no limit, goes over it.
     *   <li>As a stump: a body part filling a slot beyond a seam it ends at, like a hand past a
     *       forearm stump's wrist, or a layer covering only such slots.
     *   <li>By slots it leaves unclothed: a layer covering only those, like greaves over a
     *       digitigrade lower leg. A layer covering more, like pants, is worn and leaves them off.
     *   <li>By what the layer goes over: a layer covering one of its slots that names the body
     *       parts it goes over, none of whose tags it has, like a closed helmet made for human
     *       heads over a wolf's.
     * </ul>
     *
     * @param plan The plan.
     * @param body The body part.
     * @param other The other part.
     * @return True if the editor doesn't wear them together.
     */
    public static boolean locksOut(
            @NonNull BodyPlan plan, @NonNull Part body, @NonNull Part other) {
        if (body.kind() != Part.PartKind.BODY || body.id().equals(other.id())) {
            return false;
        }
        if (body.form() != null
                && other.fitsOver() != null
                && other.covering()
                && plan.formIndex(body.form()) > plan.formIndex(other.fitsOver())) {
            Set<String> covered = other.coveredSlots(plan);
            if (clothedFills(body).stream().anyMatch(covered::contains)) {
                return true;
            }
        }
        if (other.kind() == Part.PartKind.LAYER
                && !other.canReplace(body)
                && other.coveredSlots(plan).stream().anyMatch(body.fills()::contains)) {
            return true;
        }
        Set<String> cut = body.slotsCutOff(plan);
        if (other.kind() == Part.PartKind.BODY) {
            return other.fills().stream().anyMatch(cut::contains);
        }
        // What clothing can't go over: slots past a stump and slots left unclothed
        Set<String> bare = new LinkedHashSet<>(cut);
        bare.addAll(body.unclothed());
        Set<String> covered = other.coveredSlots(plan);
        return other.kind() == Part.PartKind.LAYER
                && !covered.isEmpty()
                && bare.containsAll(covered);
    }

    /**
     * The slots a body part fills that take clothing: all it fills but those it leaves unclothed.
     *
     * @param body The body part.
     * @return The slots.
     */
    private static Set<String> clothedFills(Part body) {
        Set<String> slots = new LinkedHashSet<>(body.fills());
        body.unclothed().forEach(slots::remove);
        return slots;
    }

    /**
     * The body slots worn body parts leave unclothed, which clothing over them leaves off, as pants
     * end at the knee over a digitigrade leg.
     *
     * @param worn The parts worn.
     * @return The slots.
     */
    public static Set<String> unclothedSlots(@NonNull Collection<Part> worn) {
        Set<String> slots = new LinkedHashSet<>();
        for (Part part : worn) {
            if (part.kind() == Part.PartKind.BODY) {
                slots.addAll(part.unclothed());
            }
        }
        return slots;
    }

    /**
     * Whether either of two parts locks the other out in the editor (see {@link #locksOut}).
     *
     * @param plan The plan.
     * @param a One part.
     * @param b The other.
     * @return True if the editor doesn't wear them together.
     */
    public static boolean lockedOut(@NonNull BodyPlan plan, @NonNull Part a, @NonNull Part b) {
        return locksOut(plan, a, b) || locksOut(plan, b, a);
    }

    /**
     * An exclusive tag two parts share.
     *
     * @param plan The plan, whose exclusive tags count.
     * @param a One part.
     * @param b The other.
     * @return The first such tag in the plan's order, or null if they share none.
     */
    public static String sharedExclusiveTag(
            @NonNull BodyPlan plan, @NonNull Part a, @NonNull Part b) {
        return plan.sharedExclusiveTag(a, b);
    }

    /**
     * Keep only parts that can be worn together: walking from the last entry to the first, a part
     * is dropped if it clashes with one kept already, so later entries win, as the last part put on
     * does in the editor and worn items do over the design. Then parts whose required parts were
     * dropped or never worn go too, until none are left to drop. Editor locks (see {@link
     * #locksOut}) don't count, so a game wears items over any body.
     *
     * @param plan The plan.
     * @param worn The parts by the place they are listed under, in order; not changed.
     * @param find Finds a part, or gives null; parts not found are kept as they are.
     * @return The parts kept, in the same order.
     */
    public static Map<String, Id> settle(
            @NonNull BodyPlan plan,
            @NonNull Map<String, Id> worn,
            @NonNull Function<Id, Part> find) {
        List<Map.Entry<String, Id>> entries = new ArrayList<>(worn.entrySet());
        List<Part> kept = new ArrayList<>();
        Set<String> dropped = new HashSet<>();
        for (int i = entries.size() - 1; i >= 0; --i) {
            Part part = find.apply(entries.get(i).getValue());
            if (part == null) {
                continue;
            }
            if (kept.stream().anyMatch(other -> clash(plan, part, other))) {
                dropped.add(entries.get(i).getKey());
            } else {
                kept.add(part);
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            Set<Id> present = new HashSet<>();
            for (Map.Entry<String, Id> entry : entries) {
                if (!dropped.contains(entry.getKey())) {
                    present.add(entry.getValue());
                }
            }
            for (Map.Entry<String, Id> entry : entries) {
                if (dropped.contains(entry.getKey())) {
                    continue;
                }
                Part part = find.apply(entry.getValue());
                if (part != null && !present.containsAll(part.requires())) {
                    dropped.add(entry.getKey());
                    changed = true;
                }
            }
        }
        Map<String, Id> settled = new LinkedHashMap<>();
        for (Map.Entry<String, Id> entry : entries) {
            if (!dropped.contains(entry.getKey())) {
                settled.put(entry.getKey(), entry.getValue());
            }
        }
        return settled;
    }

    /**
     * The clothing form a layer is shown in: the thickest form among worn body parts that fill a
     * slot the layer covers and don't leave it unclothed.
     *
     * @param plan The plan.
     * @param layer The layer part.
     * @param worn The parts worn.
     * @return The form's name, or null for the reference body's, when no body part under it has a
     *     thicker one.
     */
    public static String formFor(
            @NonNull BodyPlan plan, @NonNull Part layer, @NonNull Collection<Part> worn) {
        Set<String> covered = new HashSet<>();
        if (layer.kind() == Part.PartKind.BODY) {
            covered.addAll(layer.covers());
        }
        for (String fill : layer.fills()) {
            BodyPlan.Layer place = plan.layer(fill);
            if (place != null) {
                covered.addAll(place.covers());
            }
        }
        int thickest = 0;
        for (Part part : worn) {
            if (part.kind() == Part.PartKind.BODY
                    && part.form() != null
                    && clothedFills(part).stream().anyMatch(covered::contains)) {
                thickest = Math.max(thickest, plan.formIndex(part.form()));
            }
        }
        return thickest > 0 ? plan.forms().get(thickest).id() : null;
    }

    /**
     * The clothing form of the body part worn in each body slot, for layers to push out over it
     * slot by slot (see {@link com.ikalagaming.characters.view.PartForms}).
     *
     * @param plan The body plan, with its forms.
     * @param worn The parts worn.
     * @return The form by slot, the thickest where parts share one; slots with no body part, a body
     *     part of the first form, or one leaving the slot unclothed are left out.
     */
    public static Map<String, String> slotForms(
            @NonNull BodyPlan plan, @NonNull Collection<Part> worn) {
        Map<String, String> forms = new LinkedHashMap<>();
        for (Part part : worn) {
            int index =
                    part.kind() == Part.PartKind.BODY && part.form() != null
                            ? plan.formIndex(part.form())
                            : -1;
            if (index <= 0) {
                continue;
            }
            for (String slot : clothedFills(part)) {
                String held = forms.get(slot);
                if (held == null || plan.formIndex(held) < index) {
                    forms.put(slot, part.form());
                }
            }
        }
        return forms;
    }

    /**
     * How far the body parts worn stand out from the reference body over each body slot, which
     * clothing over them is pushed out by (see {@link com.ikalagaming.characters.view.PartForms}):
     * a part's own measure for the slot, else its form's share, the furthest where parts share a
     * slot. A part also counts over a slot it doesn't fill but gives a standoff for, like an arm
     * whose shoulder plate overhangs the torso, by that standoff alone.
     *
     * <p>Where a worn part gives standoffs by side for a slot (see {@link Part#standoffSides()}),
     * each of the slot's sides is given too, keyed by {@link Part#sideKey}: the furthest of the
     * parts' standoffs on that side, a part giving none for the side counting with its standoff
     * over the slot.
     *
     * @param plan The body plan, with its forms.
     * @param worn The parts worn.
     * @return The distance as a share of each slot's radius, and of each side's where some part
     *     gives sides, even 0; slots the reference body's are left out.
     */
    public static Map<String, Float> slotStandoffs(
            @NonNull BodyPlan plan, @NonNull Collection<Part> worn) {
        Map<String, Float> standoffs = new LinkedHashMap<>();
        Set<String> bySide = new LinkedHashSet<>();
        for (Part part : worn) {
            if (part.kind() != Part.PartKind.BODY) {
                continue;
            }
            for (String slot : standsOver(part)) {
                float standoff = standoffOn(plan, part, slot, null);
                if (standoff > standoffs.getOrDefault(slot, 0f)) {
                    standoffs.put(slot, standoff);
                }
                if (part.standoffSides().containsKey(slot) && plan.slot(slot) != null) {
                    bySide.add(slot);
                }
            }
        }
        for (String slot : bySide) {
            for (String side : plan.slot(slot).sides()) {
                float furthest = 0;
                for (Part part : worn) {
                    if (part.kind() == Part.PartKind.BODY && standsOver(part).contains(slot)) {
                        furthest = Math.max(furthest, standoffOn(plan, part, slot, side));
                    }
                }
                // Kept at 0 too, so the side isn't taken for the slot's standoff
                standoffs.put(Part.sideKey(slot, side), furthest);
            }
        }
        return standoffs;
    }

    /**
     * The body slots a body part stands out over: those it fills and those it gives a standoff for.
     *
     * @param part The body part.
     * @return The slots.
     */
    private static Set<String> standsOver(Part part) {
        Set<String> slots = new LinkedHashSet<>(part.fills());
        for (String slot : part.standoff().keySet()) {
            if (!Part.ANY_SLOT.equals(slot)) {
                slots.add(slot);
            }
        }
        slots.addAll(part.standoffSides().keySet());
        // On the slots it covers it is clothing over the body part there, not body; clothing
        // leaves the slots it leaves unclothed off, so nothing is pushed out over them
        part.covers().forEach(slots::remove);
        part.unclothed().forEach(slots::remove);
        return slots;
    }

    /**
     * How far a body part stands out over a slot or one of its sides: its own measure for the side,
     * else for the slot, else, over a slot it fills, its form's share.
     *
     * @param plan The body plan.
     * @param part The body part.
     * @param slot The slot.
     * @param side The side, or null for the whole slot.
     * @return The distance as a share of the slot's radius.
     */
    private static float standoffOn(BodyPlan plan, Part part, String slot, String side) {
        Float own = side == null ? null : part.standoffOver(slot, side);
        boolean fills = part.fills().contains(slot);
        if (own == null) {
            own = fills ? part.standoffOver(slot) : part.standoff().get(slot);
        }
        if (own == null) {
            own = fills ? plan.formShare(part.form()) : 0f;
        }
        return own;
    }

    /**
     * The layers some worn parts hide.
     *
     * @param worn The parts.
     * @return The layer names.
     */
    public static Set<String> hiddenLayers(@NonNull Collection<Part> worn) {
        Set<String> hidden = new LinkedHashSet<>();
        worn.forEach(part -> hidden.addAll(part.hidesLayers()));
        return hidden;
    }

    /**
     * The sockets, by name or type, some worn parts cover.
     *
     * @param worn The parts.
     * @return The socket names and types.
     */
    public static Set<String> hiddenSockets(@NonNull Collection<Part> worn) {
        Set<String> hidden = new LinkedHashSet<>();
        worn.forEach(part -> hidden.addAll(part.hidesSockets()));
        return hidden;
    }

    /**
     * Whether a socket is covered.
     *
     * @param socket The socket.
     * @param hidden The socket names and types covered.
     * @return True if its name or type is among them.
     */
    public static boolean hides(@NonNull BodyPlan.Socket socket, @NonNull Set<String> hidden) {
        return hidden.contains(socket.id())
                || (socket.type() != null && hidden.contains(socket.type()));
    }

    /**
     * Whether a part locks a slider while worn.
     *
     * @param part The part.
     * @param slider The slider.
     * @return True if it names the slider's ID or its editor group.
     */
    public static boolean locks(@NonNull Part part, @NonNull Slider slider) {
        return part.locksSliders().contains(slider.id().toString())
                || (slider.group() != null && part.locksSliders().contains(slider.group()));
    }
}
