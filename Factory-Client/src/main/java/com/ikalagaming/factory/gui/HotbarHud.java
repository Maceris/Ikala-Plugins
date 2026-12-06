package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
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
 * the inventory, the selected slot outlined, and the hotbar's number beside them. It takes no
 * input. See the Inventories design doc, "Hotbars". Main thread only.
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

    /** Whether the surface is shown. */
    private boolean shown;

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
    }
}
