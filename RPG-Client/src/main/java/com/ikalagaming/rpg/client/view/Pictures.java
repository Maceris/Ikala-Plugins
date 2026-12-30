package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.ColorSpace;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.look.ThingLook;
import com.ikalagaming.rpg.message.ThingView;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** The pictures of characters and items that windows show. */
@Slf4j
@RequiredArgsConstructor
final class Pictures {

    /** How much of a character's drawing its portrait shows, from the top. */
    private static final float HEAD = 0.42f;

    private final GraphicsContext graphics;
    private final LoadedPacks packs;
    private final Looks looks;

    /** The pictures by file, with null for those that can't be read. */
    private final Map<Path, TextureHandle> loaded = new HashMap<>();

    /**
     * A picture from a file.
     *
     * @param file The file, or null.
     * @return The picture, or null if there is none.
     */
    TextureHandle get(Path file) {
        if (file == null) {
            return null;
        }
        if (!loaded.containsKey(file)) {
            TextureHandle out = null;
            try {
                out = graphics.textures().load(file.toString(), ColorSpace.SRGB, TextureWrap.CLAMP);
            } catch (RuntimeException e) {
                log.warn("Can't load the picture {}", file, e);
            }
            loaded.put(file, out);
        }
        return loaded.get(file);
    }

    /** Let go of all of them. */
    void close() {
        loaded.values().forEach(graphics.textures()::release);
        loaded.clear();
    }

    /**
     * The drawing something is shown as on the map.
     *
     * @param view The thing.
     * @return The drawing, or null if it has none.
     */
    TextureHandle drawing(@NonNull ThingView view) {
        final ThingLook look =
                looks.of(packs, packs.blueprint(view.blueprint()))
                        .map(found -> found.in(Set.copyOf(view.states())))
                        .orElse(null);
        return look == null || look.drawing() == null ? null : get(look.drawing().path());
    }

    /**
     * Draw a whole picture as big as it fits.
     *
     * @param on What to draw on.
     * @param picture The picture.
     * @param left The left edge of the room for it.
     * @param top The top.
     * @param width How wide that is.
     * @param height How high.
     */
    static void fit(
            @NonNull DrawList on,
            @NonNull TextureHandle picture,
            float left,
            float top,
            float width,
            float height) {
        final float scale = Math.min(width / picture.width(), height / picture.height());
        final float wide = picture.width() * scale;
        final float high = picture.height() * scale;
        final float x = left + (width - wide) / 2;
        final float y = top + (height - high) / 2;
        on.addImage(picture, x, y, x + wide, y + high);
    }

    /**
     * Draw the head of a character's drawing.
     *
     * @param on What to draw on.
     * @param drawing The whole drawing.
     * @param left The left edge of the portrait.
     * @param top The top.
     * @param width How wide it is.
     * @param height How high.
     */
    static void head(
            @NonNull DrawList on,
            @NonNull TextureHandle drawing,
            float left,
            float top,
            float width,
            float height) {
        // As wide as the portrait asks for, or all of a narrow drawing
        final float part = drawing.height() * HEAD * width / height / drawing.width();
        final float half = Math.min(1, part) / 2;
        final float wide = part > 1 ? width / part : width;
        final float x = left + (width - wide) / 2;
        on.addImage(drawing, x, top, x + wide, top + height, 0.5f - half, 0, 0.5f + half, HEAD);
    }
}
