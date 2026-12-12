package com.ikalagaming.factory.render;

import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.bake.IconRaster;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryUtil;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Item icons: the picture an item's item look names, or else a drawing of its block's look, made
 * and uploaded the first time each is asked for. Render thread only.
 */
@Slf4j
public final class ItemIcons implements AutoCloseable {

    /**
     * An icon's width and height in pixels: more than a slot ever shows, so it shrinks smoothly.
     */
    public static final int SIZE = 64;

    /** Bytes per pixel. */
    private static final int RGBA_BYTES = 4;

    /** The shift of alpha in a packed color. */
    private static final int ALPHA_SHIFT = 24;

    /** The shift of red in a packed color. */
    private static final int RED_SHIFT = 16;

    /** The shift of green in a packed color. */
    private static final int GREEN_SHIFT = 8;

    /** One channel. */
    private static final int CHANNEL_MASK = 0xFF;

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** Where models and textures come from. */
    private final BlockMeshes meshes;

    /** Icons by item name, null for items without one. */
    private final Map<String, TextureHandle> icons = new HashMap<>();

    /**
     * Set up the icons.
     *
     * @param graphics The plugin's graphics.
     * @param meshes Where models and textures come from.
     */
    public ItemIcons(@NonNull GraphicsContext graphics, @NonNull BlockMeshes meshes) {
        this.graphics = graphics;
        this.meshes = meshes;
    }

    /**
     * An item's icon, made the first time.
     *
     * @param item The item's full name.
     * @return The icon, or null for items without a block look, which are drawn some other way.
     */
    public TextureHandle icon(@NonNull String item) {
        if (icons.containsKey(item)) {
            return icons.get(item);
        }
        TextureHandle made = null;
        if (!graphics.isClosed()) {
            try {
                // An item's own picture wins over a drawing of its block
                final BufferedImage picture = meshes.itemPicture(item);
                if (picture != null) {
                    made = upload(IconRaster.picture(picture, SIZE));
                } else {
                    final List<IconRaster.Part> parts = meshes.iconParts(item);
                    if (!parts.isEmpty()) {
                        made = upload(IconRaster.draw(parts, SIZE));
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Couldn't make the icon for {}", item, e);
            }
        }
        icons.put(item, made);
        return made;
    }

    /**
     * Upload a picture.
     *
     * @param pixels The picture, SIZE by SIZE, rows down, sRGB 0xAARRGGBB with straight alpha.
     * @return The texture.
     */
    private TextureHandle upload(int[] pixels) {
        final ByteBuffer buffer = MemoryUtil.memAlloc(pixels.length * RGBA_BYTES);
        try {
            for (int pixel : pixels) {
                buffer.put((byte) ((pixel >> RED_SHIFT) & CHANNEL_MASK));
                buffer.put((byte) ((pixel >> GREEN_SHIFT) & CHANNEL_MASK));
                buffer.put((byte) (pixel & CHANNEL_MASK));
                buffer.put((byte) (pixel >>> ALPHA_SHIFT));
            }
            buffer.flip();
            // The interface draws sRGB values as they are, as the lab's pictures are
            return graphics.textures().load(buffer, Format.R8G8B8A8_UNORM, SIZE, SIZE);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /** Release every icon. Render thread. */
    @Override
    public void close() {
        if (!graphics.isClosed()) {
            icons.values().forEach(graphics.textures()::release);
        }
        icons.clear();
    }
}
