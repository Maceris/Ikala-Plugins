package com.ikalagaming.graphics.vulkan.stages;

import com.ikalagaming.graphics.gui.data.DrawData;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where every draw list of every window's draw data goes in the packed GUI buffers. The draw data
 * are laid out one after another, each draw list right after the one before.
 */
final class GuiLayout {

    /**
     * Where a draw list starts in each of the packed buffers.
     *
     * @param vertexBytes The byte offset in the vertex buffer.
     * @param commands The index of its first command.
     * @param points The index of its first point.
     * @param details The index of its first point detail.
     */
    static final class DrawListOffsets {
        /** Where its vertices start, in bytes. */
        private long vertexBytes;

        /** Where its commands start, counted in commands. */
        private int commands;

        /** Where its points start, counted in points. */
        private int points;

        /** Where its point details start, counted in details. */
        private int details;

        /**
         * Offsets of a draw list.
         *
         * @param vertexBytes Where its vertices start, in bytes.
         * @param commands Where its commands start.
         * @param points Where its points start.
         * @param details Where its point details start.
         */
        DrawListOffsets(long vertexBytes, int commands, int points, int details) {
            set(vertexBytes, commands, points, details);
        }

        /**
         * Change the offsets, as a layout reuses them each frame.
         *
         * @param vertexBytes Where its vertices start, in bytes.
         * @param commands Where its commands start.
         * @param points Where its points start.
         * @param details Where its point details start.
         */
        void set(long vertexBytes, int commands, int points, int details) {
            this.vertexBytes = vertexBytes;
            this.commands = commands;
            this.points = points;
            this.details = details;
        }

        long vertexBytes() {
            return vertexBytes;
        }

        int commands() {
            return commands;
        }

        int points() {
            return points;
        }

        int details() {
            return details;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof DrawListOffsets that
                    && vertexBytes == that.vertexBytes
                    && commands == that.commands
                    && points == that.points
                    && details == that.details;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(vertexBytes, commands, points, details);
        }

        @Override
        public String toString() {
            return "DrawListOffsets[vertexBytes="
                    + vertexBytes
                    + ", commands="
                    + commands
                    + ", points="
                    + points
                    + ", details="
                    + details
                    + "]";
        }
    }

    /**
     * The offsets arrays, by place in the layout's order, reused while a draw data at that place
     * has as many draw lists, as the layout is made again every frame.
     */
    private final List<DrawListOffsets[]> kept = new ArrayList<>();

    /** An empty layout, for frames with no GUI. */
    static final GuiLayout EMPTY = new GuiLayout();

    /** Where each draw list of each draw data starts, by draw data. */
    private final Map<DrawData, DrawListOffsets[]> offsets = new IdentityHashMap<>();

    /** The draw data in the order they were laid out. */
    private final List<DrawData> order = new ArrayList<>();

    /** The total size of every vertex buffer, in bytes. */
    long vertexBytes;

    /** The total size of every command buffer, in bytes. */
    long commandBytes;

    /** The total size of every point buffer, in bytes. */
    long pointBytes;

    /** The total size of every point detail buffer, in bytes. */
    long detailBytes;

    /**
     * Lay out draw data one after another.
     *
     * @param drawData The draw data for each window that shows GUI. Each is laid out once.
     * @return The layout.
     */
    static GuiLayout of(@NonNull Collection<DrawData> drawData) {
        GuiLayout layout = new GuiLayout();
        layout.layOut(drawData);
        return layout;
    }

    /**
     * Lay out draw data one after another, replacing what this layout held, so a renderer can keep
     * one layout rather than make one each frame.
     *
     * @param drawData The draw data for each window that shows GUI. Each is laid out once.
     */
    void layOut(@NonNull Collection<DrawData> drawData) {
        offsets.clear();
        order.clear();
        vertexBytes = 0;
        commandBytes = 0;
        pointBytes = 0;
        detailBytes = 0;
        // By index when it is a list, so no iterator is made each frame
        if (drawData instanceof List<DrawData> list) {
            for (int i = 0; i < list.size(); ++i) {
                add(list.get(i));
            }
        } else {
            for (DrawData data : drawData) {
                add(data);
            }
        }
    }

    /**
     * Lay out one draw data after those before it, unless it is already laid out.
     *
     * @param data The draw data.
     */
    private void add(@NonNull DrawData data) {
        final GuiLayout layout = this;
        if (layout.offsets.containsKey(data)) {
            return;
        }
        final int count = data.getDrawListCount();
        final int place = layout.order.size();
        DrawListOffsets[] lists = place < kept.size() ? kept.get(place) : null;
        if (lists == null || lists.length != count) {
            lists = new DrawListOffsets[count];
            for (int i = 0; i < count; ++i) {
                lists[i] = new DrawListOffsets(0, 0, 0, 0);
            }
            if (place < kept.size()) {
                kept.set(place, lists);
            } else {
                kept.add(lists);
            }
        }
        for (int i = 0; i < count; ++i) {
            lists[i].set(
                    layout.vertexBytes,
                    (int) (layout.commandBytes / DrawData.SIZE_OF_DRAW_COMMAND),
                    (int) (layout.pointBytes / DrawData.SIZE_OF_POINT),
                    (int) (layout.detailBytes / DrawData.SIZE_OF_POINT_DETAIL));
            layout.vertexBytes += remaining(data.getDrawListVertexBuffer(i));
            layout.commandBytes += remaining(data.getDrawListCommandBuffer(i));
            layout.pointBytes += remaining(data.getDrawListPointBuffer(i));
            layout.detailBytes += remaining(data.getDrawListPointDetailBuffer(i));
        }
        layout.offsets.put(data, lists);
        layout.order.add(data);
    }

    /**
     * Where each draw list of some draw data starts.
     *
     * @param drawData The draw data.
     * @return The offsets in draw list order, or null if the draw data isn't in this layout.
     */
    DrawListOffsets[] offsetsOf(@NonNull DrawData drawData) {
        return offsets.get(drawData);
    }

    /**
     * The draw data in this layout.
     *
     * @return The draw data, in the order they were laid out.
     */
    List<DrawData> drawData() {
        return order;
    }

    /**
     * The number of bytes left in a buffer, treating null as empty.
     *
     * @param buffer The buffer, which may be null.
     * @return The number of bytes remaining.
     */
    static int remaining(ByteBuffer buffer) {
        return buffer == null ? 0 : buffer.remaining();
    }
}
