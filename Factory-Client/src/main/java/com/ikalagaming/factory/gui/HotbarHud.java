package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Layer;
import com.ikalagaming.graphics.ui.Length;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.NonNull;
import org.joml.Vector2f;

import java.util.function.Supplier;

/**
 * The hotbar at the bottom of the screen: the shown hotbar's ten slots with each item's count in
 * the inventory, the selected slot outlined, and the hotbar's number beside them. When the selected
 * item changes, its name shows above the slots for a moment. It takes no input. See the Inventories
 * design doc, "Hotbars". Main thread only.
 */
public final class HotbarHud {

    /** The hotbar's surface. */
    public static final String SURFACE_ID = "factory/hotbar";

    /** A slot's size, in UI units. */
    static final float SLOT = 44;

    /** Space between slots, in UI units. */
    private static final float GAP = 2;

    /** Room for the hotbar's number at the left, in UI units. */
    private static final float NUMBER_WIDTH = 28;

    /** How far above the bottom of the screen it sits, in UI units. */
    private static final float MARGIN = 8;

    /** The graphics that own the surface. */
    private final GraphicsContext graphics;

    /** The inventory to show, or null while not playing. */
    private final Supplier<ClientInventory> inventory;

    /** How long the selected item's name shows, in milliseconds, fading over the last half. */
    static final long NAME_MILLIS = 2000;

    /** Whether the surface is shown. */
    private boolean shown;

    /** The selected item when last drawn. */
    private String lastSelected = Hotbars.EMPTY;

    /** When the selected item last changed, in milliseconds. */
    private long selectedAt = Long.MIN_VALUE;

    /**
     * A hotbar display.
     *
     * @param graphics The plugin's graphics.
     * @param inventory The inventory to show, or null while not playing.
     */
    public HotbarHud(
            @NonNull GraphicsContext graphics, @NonNull Supplier<ClientInventory> inventory) {
        this.graphics = graphics;
        this.inventory = inventory;
    }

    /**
     * Show or hide the hotbar, as when joining or leaving a game, or in spectator mode.
     *
     * @param show Whether to show it.
     */
    public void setShown(boolean show) {
        if (show == shown || graphics.isClosed()) {
            return;
        }
        shown = show;
        if (!show) {
            graphics.ui().remove(SURFACE_ID);
            return;
        }
        final float width = NUMBER_WIDTH + Hotbars.SLOTS * SLOT + (Hotbars.SLOTS - 1) * GAP;
        graphics.ui()
                .show(
                        graphics.ui()
                                .surface(SURFACE_ID)
                                .anchors(Anchors.at(0.5f, 1).offset(Length.ZERO, Length.u(-MARGIN)))
                                .width(Sizing.fixed(width))
                                .height(Sizing.fixed(SLOT))
                                .layer(Layer.BACKGROUND)
                                .transparent()
                                .content(new Immediate("slots", this::draw))
                                .hud());
    }

    /**
     * Whether the hotbar is shown.
     *
     * @return True if shown.
     */
    public boolean isShown() {
        return shown;
    }

    /**
     * Draw the slots, each frame.
     *
     * @param frame The frame.
     */
    private void draw(@NonNull UiFrame frame) {
        final ClientInventory held = inventory.get();
        if (held == null) {
            return;
        }
        final Vector2f origin = IkGui.getCursorScreenPos();
        final float height = IkGui.getContentRegionAvailableY();
        final float width = IkGui.getContentRegionAvailableX();
        final float total = NUMBER_WIDTH + Hotbars.SLOTS * SLOT + (Hotbars.SLOTS - 1) * GAP;
        final float scale = width / total;
        final float size = Math.min(height, SLOT * scale);
        final float gap = GAP * scale;
        final DrawList draw = IkGui.getWindowDrawList();
        final String number = Integer.toString(held.getShownBar() + 1);
        ItemSlots.text(
                draw,
                IkGui.getFontSize(),
                origin.x + 4,
                origin.y + (size - IkGui.getFontSize()) / 2,
                number,
                ItemSlots.SELECTED);
        float x = origin.x + NUMBER_WIDTH * scale;
        for (int i = 0; i < Hotbars.SLOTS; ++i) {
            final String item = held.shownItem(i);
            ItemSlots.draw(
                    draw,
                    x,
                    origin.y,
                    size,
                    item,
                    item.isEmpty() ? -1 : held.count(item),
                    i == held.getSelectedSlot() ? ItemSlots.SELECTED : ItemSlots.FRAME);
            x += size + gap;
        }
        drawSelectedName(held.selectedItem(), origin.x, origin.y, width);
    }

    /**
     * Show the selected item's name over the slots for a moment after it changes. It is drawn on
     * the foreground, since it sits outside the hotbar's own window.
     *
     * @param selected The selected item.
     * @param left The hotbar's left.
     * @param top The hotbar's top.
     * @param width The hotbar's width.
     */
    private void drawSelectedName(@NonNull String selected, float left, float top, float width) {
        final long now = System.currentTimeMillis();
        if (!selected.equals(lastSelected)) {
            lastSelected = selected;
            selectedAt = now;
        }
        final long age = now - selectedAt;
        if (selected.isEmpty() || age >= NAME_MILLIS) {
            return;
        }
        final float fade = Math.min(1, 2f * (NAME_MILLIS - age) / NAME_MILLIS);
        final String name = ItemSearch.displayName(selected);
        final float textWidth = IkGui.calcTextSize(name).x;
        ItemSlots.text(
                IkGui.getForegroundDrawList(),
                IkGui.getFontSize(),
                left + (width - textWidth) / 2,
                top - IkGui.getFontSize() - 8,
                name,
                Color.rgba(255, 255, 255, Math.round(255 * fade)));
    }
}
