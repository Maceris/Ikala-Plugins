package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.ParticleEffect;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.WaterBody;
import com.ikalagaming.graphics.scene.WaterTile;
import com.ikalagaming.graphics.ui.UiManager;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.List;

/** What a plugin that kept its context's parts may still place once it has unloaded: nothing. */
class UnloadedContextTest {

    /** The plugin's name. */
    private static final String OWNER = "Test-Plugin";

    /**
     * Assert something is refused because the context is closed, not as graphics isn't running.
     *
     * @param action What is refused.
     */
    private static void assertRefused(Executable action) {
        final String message = assertThrows(IllegalStateException.class, action).getMessage();
        assertTrue(message.contains(OWNER) && message.contains("closed"), message);
    }

    /** An emitter placed after the plugin unloads would never be removed. */
    @Test
    void testParticles() {
        final GraphicsContext context = new GraphicsContext(OWNER, null);
        final Scene scene = new Scene(16, 16);
        final Particles particles = new Particles(context, () -> scene);
        final ParticleEffect effect = ParticleEffect.builder().rate(1).build();
        assertNotNull(particles.spawn(effect, new Vector3d()));
        context.close();
        assertRefused(() -> particles.spawn(effect, new Vector3d()));
        assertRefused(() -> particles.spawn((EffectHandle) null, new Vector3d()));
    }

    /** Nor would a medium volume. */
    @Test
    void testMedia() {
        final GraphicsContext context = new GraphicsContext(OWNER, null);
        final MediumVolume volume =
                MediumVolume.of(MediumVolume.Shape.BOX, new Vector3d(), new Vector3f(1));
        final Media media = context.media();
        context.close();
        assertRefused(() -> media.add(volume));
    }

    /** Nor would water. */
    @Test
    void testWater() {
        final GraphicsContext context = new GraphicsContext(OWNER, null);
        final WaterTile tile = WaterTile.flat(new Vector3d(), 1, 1, 1, 0, WaterBody.OCEAN);
        final Water water = context.water();
        context.close();
        assertRefused(() -> water.add(tile));
    }

    /**
     * What work in the background posts is dropped if the plugin unloaded, whether before it was
     * posted or before it ran.
     */
    @Test
    void testPostIfOpen() {
        final List<Integer> ran = new ArrayList<>();
        final UiManager manager = new UiManager();
        final GraphicsContext context = new GraphicsContext(OWNER, null);
        final UI ui = new UI(context, () -> manager);
        ui.postIfOpen(() -> ran.add(1));
        manager.tickWithoutGui();
        assertEquals(List.of(1), ran);
        ui.postIfOpen(() -> ran.add(2));
        context.close();
        ui.postIfOpen(() -> ran.add(3));
        context.postIfOpen(() -> ran.add(4));
        manager.tickWithoutGui();
        assertEquals(List.of(1), ran);
    }
}
