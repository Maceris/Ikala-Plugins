package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.NonNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Tests for rebuilding characters' looks as their appearances change, with builds faked. */
class TestCharacterLooks {

    /** A design. */
    private static final Appearance MINER = Appearance.of("test:design/miner");

    /** The design with a helmet. */
    private static final Appearance HELMETED = MINER.withEquipped("head", "test:item/helmet");

    /** A look that records what was done to it. */
    private static final class FakeLook implements CharacterLooks.Look {
        /** What it was built for. */
        final Appearance appearance;

        /** The last movement it was placed at, or null. */
        Movement placed;

        /** Whether it was closed. */
        boolean closed;

        /** Whether it was last told it is viewed in first person. */
        boolean firstPerson;

        /**
         * A look.
         *
         * @param appearance What it was built for.
         */
        FakeLook(Appearance appearance) {
            this.appearance = appearance;
        }

        @Override
        public void place(@NonNull Movement movement) {
            placed = movement;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public void setFirstPerson(boolean firstPerson) {
            this.firstPerson = firstPerson;
        }
    }

    /** One build, finished by the test. */
    private record Build(
            Appearance appearance, CompletableFuture<Supplier<CharacterLooks.Look>> done) {}

    /** The builds started, oldest first. */
    private final List<Build> builds = new ArrayList<>();

    /** The looks shown, by the builds' suppliers being called. */
    private final List<FakeLook> made = new ArrayList<>();

    /** The world. */
    private World world;

    /** The looks. */
    private CharacterLooks looks;

    /** Start with an empty world. */
    @BeforeEach
    void setUp() {
        world = new World();
        looks =
                new CharacterLooks(
                        appearance -> {
                            Build build = new Build(appearance, new CompletableFuture<>());
                            builds.add(build);
                            return build.done();
                        });
    }

    /**
     * Finish a build.
     *
     * @param build The build.
     */
    private void finish(Build build) {
        build.done()
                .complete(
                        () -> {
                            FakeLook look = new FakeLook(build.appearance());
                            made.add(look);
                            return look;
                        });
    }

    /**
     * An entity drawn as a character.
     *
     * @param appearance How it looks.
     * @return The entity.
     */
    private long character(Appearance appearance) {
        long entity = world.create();
        world.set(
                PlayerSimulation.MOVEMENT,
                entity,
                Movement.at(MoveMode.WALKING, Fixed.ONE, 0, 2 * Fixed.ONE));
        world.set(Appearance.COMPONENT, entity, appearance);
        return entity;
    }

    /** A new character is built once, shown when done, and placed where its entity is. */
    @Test
    void testShownWhenBuilt() {
        character(MINER);
        looks.update(world);
        assertEquals(1, builds.size());
        assertEquals(0, looks.shownCount());
        looks.update(world);
        assertEquals(1, builds.size(), "Not started again while in flight");
        finish(builds.getFirst());
        looks.update(world);
        assertEquals(1, looks.shownCount());
        assertEquals(0, looks.buildingCount());
        assertEquals(Fixed.ONE, made.getFirst().placed.x());
        looks.update(world);
        assertEquals(1, builds.size(), "Nothing changed, so nothing is rebuilt");
    }

    /** Only the entity viewed from inside is told so, and is told again when that changes. */
    @Test
    void testFirstPerson() {
        long self = character(MINER);
        character(HELMETED);
        looks.setFirstPerson(self);
        looks.update(world);
        builds.forEach(this::finish);
        looks.update(world);
        assertTrue(looks.isShown(self));
        FakeLook selfLook = made.stream().filter(l -> l.appearance == MINER).findFirst().get();
        FakeLook otherLook = made.stream().filter(l -> l.appearance == HELMETED).findFirst().get();
        assertTrue(selfLook.firstPerson);
        assertFalse(otherLook.firstPerson);
        looks.setFirstPerson(-1);
        looks.update(world);
        assertFalse(selfLook.firstPerson);
        assertFalse(looks.isShown(world.create()));
    }

    /** Equipping something keeps the old look until the new one is ready, then closes it. */
    @Test
    void testOldLookStaysUntilNewIsReady() {
        long entity = character(MINER);
        looks.update(world);
        finish(builds.getFirst());
        looks.update(world);
        FakeLook old = made.getFirst();

        world.set(Appearance.COMPONENT, entity, HELMETED);
        looks.update(world);
        assertEquals(2, builds.size());
        assertEquals(HELMETED, builds.get(1).appearance());
        assertFalse(old.closed);
        assertEquals(1, looks.shownCount());

        finish(builds.get(1));
        looks.update(world);
        assertTrue(old.closed);
        assertEquals(HELMETED, made.get(1).appearance);
        assertFalse(made.get(1).closed);
    }

    /** A build finished for an appearance that changed again is dropped without being shown. */
    @Test
    void testStaleBuildDropped() {
        long entity = character(MINER);
        looks.update(world);
        world.set(Appearance.COMPONENT, entity, HELMETED);
        looks.update(world);
        assertEquals(1, builds.size(), "One build at a time per character");

        finish(builds.getFirst());
        looks.update(world);
        assertTrue(made.isEmpty(), "The miner's look is no longer wanted");
        assertEquals(2, builds.size());
        assertEquals(HELMETED, builds.get(1).appearance());

        finish(builds.get(1));
        looks.update(world);
        assertEquals(1, made.size());
        assertEquals(HELMETED, made.getFirst().appearance);
    }

    /** Entities that are destroyed or lose their appearance have their looks closed. */
    @Test
    void testGoneEntitiesClosed() {
        long first = character(MINER);
        long second = character(HELMETED);
        looks.update(world);
        builds.forEach(this::finish);
        looks.update(world);
        assertEquals(2, looks.shownCount());

        world.destroy(first);
        world.remove(Appearance.COMPONENT, second);
        looks.update(world);
        assertEquals(0, looks.shownCount());
        assertTrue(made.stream().allMatch(look -> look.closed));
    }

    /** A look that fails to build isn't tried again until the appearance changes. */
    @Test
    void testFailureNotRetriedEachFrame() {
        long entity = character(MINER);
        looks.update(world);
        builds.getFirst().done().completeExceptionally(new IllegalArgumentException("No design"));
        looks.update(world);
        looks.update(world);
        assertEquals(1, builds.size());
        assertEquals(0, looks.shownCount());

        world.set(Appearance.COMPONENT, entity, HELMETED);
        looks.update(world);
        assertEquals(2, builds.size());
    }

    /** Only a few builds start each update, so a crowd arriving at once doesn't stall. */
    @Test
    void testStartsLimitedPerUpdate() {
        for (int i = 0; i < CharacterLooks.MAX_STARTS * 2 + 1; ++i) {
            character(MINER);
        }
        looks.update(world);
        assertEquals(CharacterLooks.MAX_STARTS, builds.size());
        looks.update(world);
        assertEquals(CharacterLooks.MAX_STARTS * 2, builds.size());
        looks.update(world);
        assertEquals(CharacterLooks.MAX_STARTS * 2 + 1, builds.size());
    }

    /** Closing closes every look and drops builds in flight. */
    @Test
    void testClose() {
        character(MINER);
        character(HELMETED);
        looks.update(world);
        finish(builds.getFirst());
        looks.update(world);
        looks.close();
        assertTrue(made.getFirst().closed);
        assertEquals(0, looks.buildingCount());
        finish(builds.get(1));
        assertEquals(1, made.size(), "The dropped build is never shown");
        assertSame(MINER, made.getFirst().appearance);
    }
}
