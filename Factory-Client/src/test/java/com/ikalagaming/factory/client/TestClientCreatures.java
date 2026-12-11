package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for {@link ClientCreatures}. */
class TestClientCreatures {

    /**
     * Creatures are drawn two frames behind the newest update, between the places sent, facing as
     * last sent, and go once the frame they went in is drawn.
     */
    @Test
    void testDrawing() {
        final ClientCreatures creatures = new ClientCreatures();
        final CreatureUpdates first = new CreatureUpdates(10);
        first.update(5, "t:rat", 0, 0, 0, 0);
        first.update(6, "t:ogre", 0, Fixed.ONE, 0, Angle.HALF);
        creatures.onUpdates(first, 10);
        final CreatureUpdates second = new CreatureUpdates(11);
        second.update(5, "", Fixed.ONE, 0, 2 * Fixed.ONE, Angle.HALF);
        creatures.onUpdates(second, 11);

        // The lead is 0, so 12.5 draws frame 10.5
        List<ClientCreatures.Drawn> drawn = creatures.drawn(12.5);
        assertEquals(2, drawn.size());
        final ClientCreatures.Drawn rat = drawn.getFirst();
        assertEquals("t:rat", rat.kind());
        assertEquals(0.5, rat.x(), 1e-9);
        assertEquals(1, rat.z(), 1e-9);
        assertEquals(0, rat.yaw(), "faces as at frame 10 until 11");
        assertEquals(1, drawn.get(1).y(), 1e-9);
        assertEquals(Angle.HALF, creatures.drawn(13).getFirst().yaw());

        final CreatureUpdates gone = new CreatureUpdates(12);
        gone.remove(5);
        creatures.onUpdates(gone, 12);
        drawn = creatures.drawn(13.5);
        assertEquals(2, drawn.size(), "still here before frame 12 is drawn");
        drawn = creatures.drawn(14);
        assertEquals(1, drawn.size());
        assertEquals(6, drawn.getFirst().id());
        assertEquals(1, creatures.size());
    }

    /**
     * Nothing is drawn before a creature appears, and a move for one not known is ignored until it
     * is sent with its kind.
     */
    @Test
    void testAppearing() {
        final ClientCreatures creatures = new ClientCreatures();
        final CreatureUpdates later = new CreatureUpdates(20);
        later.update(1, "t:rat", 0, 0, 0, 0);
        later.update(2, "", 0, 0, 0, 0);
        creatures.onUpdates(later, 20);
        assertTrue(creatures.drawn(21).isEmpty());
        assertEquals(1, creatures.drawn(22).size());
        assertEquals(1, creatures.drawn(21).size(), "Doesn't go back to before it appeared");
        creatures.clear();
        assertEquals(0, creatures.size());
    }
}
