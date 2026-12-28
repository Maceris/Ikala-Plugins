package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.ClientItems;
import com.ikalagaming.factory.client.EntityList;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.ItemEntities;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.scene.debug.DebugBox;

import lombok.NonNull;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.List;

/**
 * Draws item entities lying in the world: block items as their block at 0.25 m, more copies for
 * bigger counts (1, 2+, 16+, 64+), bobbing and spinning by the client's clock, and flying to the
 * player who picked one up. Drawing only; nothing here is simulated. See the Item Entities design
 * doc, "Looks". Main thread only.
 */
public final class ItemRenderer implements AutoCloseable {

    /** How big an item is drawn: a quarter of a block. */
    static final float SCALE = 0.25f;

    /** How high items bob, in meters. */
    private static final double BOB_HEIGHT = 0.05;

    /** How long one bob takes, in frames: 2.5 s. */
    private static final double BOB_FRAMES = 2500.0 / 16;

    /** How long one turn takes, in frames: 4 s. */
    private static final double SPIN_FRAMES = 4000.0 / 16;

    /** How far above a player's feet a picked up item flies to, in meters. */
    private static final double CATCH_HEIGHT = 0.8;

    /** Where each copy sits from the first, in meters. */
    private static final float[][] COPIES = {
        {0, 0, 0}, {0.06f, 0.04f, 0.05f}, {-0.05f, 0.08f, -0.04f}, {0.03f, 0.12f, -0.06f}
    };

    /** The counts at which each copy shows. */
    private static final long[] COPY_COUNTS = {1, 2, 16, 64};

    /** The color of an item's simulated box, packed RGBA. */
    private static final int BODY_COLOR = Color.rgba(64, 255, 64, 255);

    /** The color of the box the drawn model fills, packed RGBA. */
    private static final int MODEL_COLOR = Color.rgba(255, 160, 64, 255);

    /** Whether item boxes are drawn, with the F3 entity boxes. */
    private static volatile boolean boxes;

    /** One drawn item. */
    private static final class Shown implements EntityList.Entry {
        /** Its entity. */
        private final long id;

        /** Its item name. */
        private final String item;

        /** Its copies' instances. */
        private final InstanceHandle[] copies = new InstanceHandle[COPIES.length];

        /** The last update it was drawn in. */
        private long seen;

        /**
         * An item shown.
         *
         * @param id Its entity.
         * @param item Its item name.
         */
        private Shown(long id, String item) {
            this.id = id;
            this.item = item;
        }

        @Override
        public long id() {
            return id;
        }
    }

    /** Draws. */
    private final GraphicsContext graphics;

    /** Where item models come from. */
    private final WorldRenderer blocks;

    /** The items drawn, by entity. */
    private final EntityList<Shown> shown = new EntityList<>();

    /** How many updates there have been. */
    private long updates;

    /** Where the copy being drawn is, kept to be used again. */
    private final Vector3d position = new Vector3d();

    /** How it is turned. */
    private final Quaternionf turn = new Quaternionf();

    /** Where its model's corner is from the middle of its bottom. */
    private final Vector3f corner = new Vector3f();

    /** Where the player an item flies to is. */
    private final Vector3d catcher = new Vector3d();

    /** Finds where players are. */
    @FunctionalInterface
    public interface PlayerPlaces {
        /**
         * Find a player.
         *
         * @param entity Their entity.
         * @param into Where to put the middle of their feet.
         * @return False if they aren't near, with nothing put.
         */
        boolean find(long entity, @NonNull Vector3d into);
    }

    /**
     * Start drawing items.
     *
     * @param graphics The graphics to draw with.
     * @param blocks The world's renderer, which makes the items' models.
     */
    public ItemRenderer(@NonNull GraphicsContext graphics, @NonNull WorldRenderer blocks) {
        this.graphics = graphics;
        this.blocks = blocks;
    }

    /**
     * Draw item boxes or not: the simulated box and the box the model fills.
     *
     * @param show True to draw them.
     */
    public static void setBoxes(boolean show) {
        boxes = show;
    }

    /**
     * How many copies a count shows.
     *
     * @param count The count.
     * @return 1 to 4.
     */
    static int copies(long count) {
        int copies = 1;
        while (copies < COPY_COUNTS.length && count >= COPY_COUNTS[copies]) {
            ++copies;
        }
        return copies;
    }

    /**
     * Draw the items as they are at a time.
     *
     * @param items The items.
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     * @param players Where the players items fly to are.
     */
    public void update(
            @NonNull ClientItems items, double clientFrame, @NonNull PlayerPlaces players) {
        if (graphics.isClosed()) {
            return;
        }
        final List<ClientItems.Drawn> drawn = items.drawn(clientFrame);
        ++updates;
        for (int i = 0; i < drawn.size(); ++i) {
            final ClientItems.Drawn item = drawn.get(i);
            Shown entry = shown.find(item.id());
            if (entry == null || !entry.item.equals(item.item())) {
                if (entry != null) {
                    remove(entry);
                }
                entry = new Shown(item.id(), item.item());
                shown.put(entry);
            }
            entry.seen = updates;
            final int wanted = item.flying() >= 0 ? 1 : copies(item.count());
            final double phase = (item.id() * 0.618_034) % 1.0;
            final double bob =
                    BOB_HEIGHT * (1 + Math.sin(2 * Math.PI * (clientFrame / BOB_FRAMES + phase)));
            turn.rotationY((float) (2 * Math.PI * (clientFrame / SPIN_FRAMES + phase)));
            double x = item.x();
            double y = item.y() + bob;
            double z = item.z();
            if (item.flying() >= 0 && players.find(item.collector(), catcher)) {
                final double t = item.flying();
                x += (catcher.x - x) * t;
                y += (catcher.y + CATCH_HEIGHT - y) * t;
                z += (catcher.z - z) * t;
            }
            for (int copy = 0; copy < COPIES.length; ++copy) {
                if (copy >= wanted) {
                    if (entry.copies[copy] != null) {
                        graphics.instances().remove(entry.copies[copy]);
                        entry.copies[copy] = null;
                    }
                    continue;
                }
                // The model's corner is at its origin, so turn about its middle
                corner.set(-SCALE / 2, 0, -SCALE / 2);
                turn.transform(corner);
                position.set(
                        x + COPIES[copy][0] + corner.x,
                        y + COPIES[copy][1] + corner.y,
                        z + COPIES[copy][2] + corner.z);
                if (entry.copies[copy] == null) {
                    entry.copies[copy] =
                            graphics.instances()
                                    .place(blocks.itemModel(item.item()), position, turn, SCALE);
                } else {
                    graphics.instances().transform(entry.copies[copy], position, turn, SCALE);
                }
                if (boxes) {
                    drawModelBox(item.item(), position, turn);
                }
            }
            if (boxes) {
                final double half = ItemEntities.HALF_SIZE / (double) Fixed.ONE;
                graphics.debug()
                        .draw(
                                new DebugBox(
                                        new Vector3d(item.x(), item.y() + half, item.z()),
                                        new Vector3d(half, half, half),
                                        new Quaterniond(),
                                        BODY_COLOR,
                                        false));
            }
        }
        for (int i = shown.size() - 1; i >= 0; --i) {
            if (shown.get(i).seen != updates) {
                remove(shown.remove(i));
            }
        }
    }

    /**
     * Draw the box one copy's model fills, from the model's own bounds.
     *
     * @param item The item.
     * @param position Where the copy's origin is.
     * @param turn How the copy is turned.
     */
    private void drawModelBox(String item, Vector3dc position, Quaternionf turn) {
        final MeshData mesh = blocks.itemModel(item).getMeshDataList().getFirst();
        final Vector3f middle =
                new Vector3f(mesh.getAabbMin()).add(mesh.getAabbMax()).mul(SCALE / 2);
        final Vector3f half = new Vector3f(mesh.getAabbMax()).sub(mesh.getAabbMin()).mul(SCALE / 2);
        turn.transform(middle);
        graphics.debug()
                .draw(
                        new DebugBox(
                                new Vector3d(position).add(middle.x, middle.y, middle.z),
                                new Vector3d(half),
                                new Quaterniond(turn),
                                MODEL_COLOR,
                                true));
    }

    /**
     * Take an item's copies away.
     *
     * @param entry The item.
     */
    private void remove(Shown entry) {
        for (int copy = 0; copy < entry.copies.length; ++copy) {
            if (entry.copies[copy] != null) {
                graphics.instances().remove(entry.copies[copy]);
                entry.copies[copy] = null;
            }
        }
    }

    @Override
    public void close() {
        if (!graphics.isClosed()) {
            for (int i = 0; i < shown.size(); ++i) {
                remove(shown.get(i));
            }
        }
        shown.clear();
    }
}
