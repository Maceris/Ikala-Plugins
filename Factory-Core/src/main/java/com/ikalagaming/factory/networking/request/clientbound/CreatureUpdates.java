package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * What changed among the creatures near a player after a frame: those new to them with their kind,
 * those that moved, and those gone. Sent reliably, only when something changed. Creatures aren't
 * predicted; the client draws them between the places it is sent. See the Creatures design doc,
 * "Network".
 */
@Data
@NoArgsConstructor
public class CreatureUpdates implements Request {

    /** The frame the updates are for. */
    private long frame;

    /** The creatures that appeared or moved, by entity. */
    private List<Long> ids = new ArrayList<>();

    /**
     * Each one's kind, by full name, for one the player hasn't been sent before; empty for one they
     * already know.
     */
    private List<String> kinds = new ArrayList<>();

    /** Where each one's feet are, three numbers each, in fixed-point units. */
    private List<Long> positions = new ArrayList<>();

    /** Which way each one faces, a 16-bit angle. */
    private List<Integer> yaws = new ArrayList<>();

    /** The creatures gone, by entity: removed, or out of the player's chunks. */
    private List<Long> gone = new ArrayList<>();

    /**
     * Updates for a frame.
     *
     * @param frame The frame.
     */
    public CreatureUpdates(long frame) {
        this.frame = frame;
    }

    /**
     * Add a creature that appeared or moved.
     *
     * @param id Its entity.
     * @param kind Its kind, or empty if the player already knows it.
     * @param x The x of its feet, in units.
     * @param y The y of its feet.
     * @param z The z of its feet.
     * @param yaw Which way it faces.
     */
    public void update(long id, @NonNull String kind, long x, long y, long z, int yaw) {
        ids.add(id);
        kinds.add(kind);
        positions.add(x);
        positions.add(y);
        positions.add(z);
        yaws.add(yaw);
    }

    /**
     * Add a creature that went.
     *
     * @param id Its entity.
     */
    public void remove(long id) {
        gone.add(id);
    }

    /**
     * Whether there is nothing to send.
     *
     * @return True if nothing appeared, moved or went.
     */
    public boolean isEmpty() {
        return ids.isEmpty() && gone.isEmpty();
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
