package com.ikalagaming.graphics.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.graphics.Allocations;
import com.ikalagaming.graphics.EmitterHandle;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Collecting each frame's spawns allocates nothing, however many emitters there are. */
@Tag("slow")
class EmitterAllocationTest {
    /** Who owns the emitters. */
    private static final String OWNER = "owner";

    /** Skip where the allocation counts would mean nothing. */
    @BeforeAll
    static void requireMeaningfulCounts() {
        Allocations.requireMeaningfulCounts();
    }

    /** Emitters that spawn, that wait, that are linked, and one that moves. */
    @Test
    void testCollect() {
        final EmitterRegistry registry = new EmitterRegistry();
        final Vector3d position = new Vector3d();
        final ParticleEffect steady = ParticleEffect.builder().rate(100).build();
        final EmitterHandle moving = registry.add(OWNER, steady, position);
        for (int i = 0; i < 20; ++i) {
            registry.add(OWNER, steady, position);
            registry.add(OWNER, ParticleEffect.builder().rate(0).build(), position);
            registry.add(OWNER, ParticleEffect.builder().rate(1).follow(1).build(), position);
        }
        final List<EmitterRegistry.Spawn> spawns = new ArrayList<>();
        assertEquals(
                0,
                Allocations.perRun(
                        () -> {
                            position.x += 0.01;
                            registry.move(OWNER, moving, position);
                            registry.collect(1 / 60.0, spawns);
                        }));
    }
}
