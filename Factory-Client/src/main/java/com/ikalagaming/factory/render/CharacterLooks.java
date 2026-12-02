package com.ikalagaming.factory.render;

import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Draws the entities that have an {@link Appearance} as characters, and rebuilds a character's look
 * when its appearance changes, as when it equips something. Builds run off the render thread and
 * are swapped in when ready, the old look staying until then; a few start each frame, so a crowd
 * arriving at once doesn't stall. A build finished for an appearance that changed again meanwhile
 * is dropped without being shown. Render thread only.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterLooks {

    /** The most builds started in one update. */
    static final int MAX_STARTS = 2;

    /** The entities drawn as characters. */
    private static final Query DRAWN = Query.of(Appearance.COMPONENT, PlayerSimulation.MOVEMENT);

    /** A character shown in the world. */
    public interface Look {
        /**
         * Put it where its entity is, facing and moving as the entity does.
         *
         * @param movement The entity's movement.
         */
        void place(@NonNull Movement movement);

        /**
         * Whether the camera views from inside it, so its head and what is on the head only cast
         * shadows.
         *
         * @param firstPerson Whether it is viewed in first person.
         */
        default void setFirstPerson(boolean firstPerson) {}

        /**
         * What it draws, to compare with the character editor's build of the same design.
         *
         * @return The description, or an empty string if it can't say.
         */
        default String fingerprint() {
            return "";
        }

        /** Take it out of the world, freeing what it holds. */
        void close();
    }

    /** Builds looks. */
    @FunctionalInterface
    public interface Builder {
        /**
         * Start building a look, reading files and building meshes on another thread.
         *
         * @param appearance The appearance.
         * @return What shows the look once built, called on the render thread only if it is still
         *     wanted; it completes exceptionally if the look can't be built.
         */
        CompletableFuture<Supplier<Look>> build(@NonNull Appearance appearance);
    }

    /** One entity's look. */
    private static final class Entry {
        /** The appearance the entity has now. */
        Appearance wanted;

        /** The look shown, or null before the first is built. */
        Look shown;

        /** The appearance {@link #shown} was built for, or null. */
        Appearance shownFor;

        /** The build in flight, or null. */
        CompletableFuture<Supplier<Look>> pending;

        /** The appearance {@link #pending} builds. */
        Appearance building;

        /** The last appearance that failed to build, so it isn't tried every frame, or null. */
        Appearance failed;

        /** The update that last saw the entity. */
        long seen;
    }

    /** Builds looks. */
    private final Builder builder;

    /** Each drawn entity's look, by entity. */
    private final Map<Long, Entry> entries = new HashMap<>();

    /** Counts updates. */
    private long updates;

    /** Builds started this update. */
    private int started;

    /** The entity the camera views from inside, or -1 for none. */
    private long firstPerson = -1;

    /**
     * Draw nothing yet.
     *
     * @param builder Builds looks.
     */
    public CharacterLooks(@NonNull Builder builder) {
        this.builder = builder;
    }

    /**
     * Name the entity the camera views from inside, whose head only casts shadows.
     *
     * @param entity The entity, or -1 for none.
     */
    public void setFirstPerson(long entity) {
        firstPerson = entity;
    }

    /**
     * Swap in finished looks, start builds for changed appearances, place every shown look where
     * its entity is, and close the looks of entities that are gone or no longer have an appearance.
     * Call once a frame.
     *
     * @param world The world the entities are in.
     */
    public void update(@NonNull World world) {
        final long update = ++updates;
        started = 0;
        world.each(
                DRAWN,
                entity -> {
                    Entry entry = entries.computeIfAbsent(entity, ignored -> new Entry());
                    entry.seen = update;
                    entry.wanted = world.get(Appearance.COMPONENT, entity);
                    finish(entity, entry);
                    startIfChanged(entry);
                    if (entry.shown != null) {
                        entry.shown.setFirstPerson(entity == firstPerson);
                        entry.shown.place(world.get(PlayerSimulation.MOVEMENT, entity));
                    }
                });
        entries.values()
                .removeIf(
                        entry -> {
                            if (entry.seen == update) {
                                return false;
                            }
                            closeLook(entry);
                            return true;
                        });
    }

    /**
     * What an entity's shown look draws.
     *
     * @param entity The entity.
     * @return The description, or an empty string if it has no look shown.
     */
    public String fingerprint(long entity) {
        final Entry entry = entries.get(entity);
        return entry == null || entry.shown == null ? "" : entry.shown.fingerprint();
    }

    /**
     * Whether an entity has a look shown.
     *
     * @param entity The entity.
     * @return True if so.
     */
    public boolean isShown(long entity) {
        final Entry entry = entries.get(entity);
        return entry != null && entry.shown != null;
    }

    /**
     * How many entities have a look shown.
     *
     * @return The count.
     */
    public int shownCount() {
        int count = 0;
        for (Entry entry : entries.values()) {
            if (entry.shown != null) {
                ++count;
            }
        }
        return count;
    }

    /**
     * How many builds are in flight.
     *
     * @return The count.
     */
    public int buildingCount() {
        int count = 0;
        for (Entry entry : entries.values()) {
            if (entry.pending != null) {
                ++count;
            }
        }
        return count;
    }

    /** Close every look, as when leaving the world. Builds in flight are dropped when done. */
    public void close() {
        entries.values().forEach(CharacterLooks::closeLook);
        entries.clear();
    }

    /**
     * Swap in a finished build if its appearance is still the one wanted.
     *
     * @param entity The entity, for logs.
     * @param entry Its look.
     */
    private static void finish(long entity, Entry entry) {
        if (entry.pending == null || !entry.pending.isDone()) {
            return;
        }
        CompletableFuture<Supplier<Look>> done = entry.pending;
        Appearance built = entry.building;
        entry.pending = null;
        entry.building = null;
        if (done.isCompletedExceptionally()) {
            entry.failed = built;
            try {
                done.join();
            } catch (RuntimeException e) {
                log.warn("Could not build the look of entity {}: {}", entity, built, e);
            }
            return;
        }
        if (!built.equals(entry.wanted)) {
            // It changed again while this was building; the next build is started after this
            return;
        }
        Look made = done.join().get();
        closeLook(entry);
        entry.shown = made;
        entry.shownFor = built;
    }

    /**
     * Start a build when the appearance differs from the one shown, unless one is in flight, it
     * failed before, or this update started enough.
     *
     * @param entry The look.
     */
    private void startIfChanged(Entry entry) {
        if (entry.pending != null
                || entry.wanted.equals(entry.shownFor)
                || entry.wanted.equals(entry.failed)
                || started >= MAX_STARTS) {
            return;
        }
        ++started;
        entry.building = entry.wanted;
        entry.pending = builder.build(entry.wanted);
    }

    /**
     * Close an entry's shown look, if it has one.
     *
     * @param entry The entry.
     */
    private static void closeLook(Entry entry) {
        if (entry.shown != null) {
            entry.shown.close();
            entry.shown = null;
            entry.shownFor = null;
        }
    }
}
