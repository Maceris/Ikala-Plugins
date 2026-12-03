package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.sim.Appearance;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How a player looks: sent reliably when a player comes near another, or changes how they look,
 * never every frame. Players' movement comes in {@link PlayerState}.
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PlayerLook implements Request {

    /** The player's entity on the server. */
    private long entity;

    /** Their design's id. */
    private String design;

    /** The equipment slots that hold something, sorted. */
    private List<String> slots;

    /** The item in each of {@link #slots}. */
    private List<String> items;

    /** The player's own design as text, or empty for none. */
    private String look;

    /**
     * The message for an appearance.
     *
     * @param entity The player's entity on the server.
     * @param appearance How they look.
     * @return The message.
     */
    public static PlayerLook of(long entity, @NonNull Appearance appearance) {
        final List<String> slots = new ArrayList<>(appearance.equipment().keySet());
        final List<String> items = new ArrayList<>(appearance.equipment().values());
        return new PlayerLook(entity, appearance.design(), slots, items, appearance.look());
    }

    /**
     * The appearance this carries.
     *
     * @return The appearance.
     * @throws IllegalArgumentException If it is malformed.
     */
    public Appearance appearance() {
        if (design == null
                || slots == null
                || items == null
                || slots.size() != items.size()
                || slots.contains(null)
                || items.contains(null)) {
            throw new IllegalArgumentException("A malformed look");
        }
        final Map<String, String> equipment = new TreeMap<>();
        for (int i = 0; i < slots.size(); ++i) {
            equipment.put(slots.get(i), items.get(i));
        }
        return new Appearance(design, equipment, look == null ? "" : look);
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
