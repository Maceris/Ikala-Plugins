package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.Textures;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * An image decoded to RGBA pixels, ready to load as a texture: decoding is slow, so it is done off
 * the render thread (see {@link #all}).
 *
 * @param pixels Its pixels, four bytes each, rows from the top; direct, as uploads read it
 *     natively. Loading reads a duplicate, so one decoding can load more than once.
 * @param width Its width in pixels.
 * @param height Its height in pixels.
 * @author Ches Burks
 */
@Slf4j
public record DecodedImage(@NonNull ByteBuffer pixels, int width, int height) {
    /** The widest or tallest image a character may use, in pixels. */
    static final int MAX_IMAGE_SIDE = 16_384;

    /**
     * The most pixels an image a character uses may have, 2^26 (8192 x 8192), so its RGBA copy
     * stays under 256 MB and its size in bytes fits an int.
     */
    static final long MAX_IMAGE_PIXELS = 1L << 26;

    /**
     * Decode a character's images, from any thread, for a {@link ShownCharacter} to load.
     *
     * @param character The character.
     * @return Its images decoded, by index, null for any that can't be.
     */
    public static List<DecodedImage> all(@NonNull ImportedCharacter character) {
        List<DecodedImage> decoded = new ArrayList<>(character.images().size());
        for (ImportedCharacter.ImageData image : character.images()) {
            decoded.add(of(image));
        }
        return decoded;
    }

    /**
     * Decode an image to RGBA pixels, from any thread.
     *
     * @param image The image.
     * @return The pixels, or null if it can't be decoded.
     */
    static DecodedImage of(ImportedCharacter.ImageData image) {
        BufferedImage decoded;
        try {
            decoded = readImage(image.bytes());
        } catch (IOException e) {
            log.warn("Couldn't decode the image {}: {}", image.name(), e.getMessage());
            return null;
        }
        if (decoded == null) {
            log.warn("Couldn't decode the image {} ({})", image.name(), image.mimeType());
            return null;
        }
        final int width = decoded.getWidth();
        final int height = decoded.getHeight();
        // Direct, as uploads read it natively; it is copied to staging memory before load returns
        ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4);
        int[] row = new int[width];
        for (int y = 0; y < height; ++y) {
            decoded.getRGB(0, y, width, 1, row, 0, width);
            for (int argb : row) {
                pixels.put((byte) (argb >> 16));
                pixels.put((byte) (argb >> 8));
                pixels.put((byte) argb);
                pixels.put((byte) (argb >>> 24));
            }
        }
        pixels.flip();
        return new DecodedImage(pixels, width, height);
    }

    /**
     * Decode an image, reading its size from the header first so a forged one claiming huge
     * dimensions is refused before any pixels are allocated.
     *
     * @param bytes The encoded image.
     * @return The image, or null if no reader knows its format.
     * @throws IOException If it can't be decoded, or is larger than {@link #MAX_IMAGE_SIDE} on a
     *     side or {@link #MAX_IMAGE_PIXELS} in all.
     */
    static BufferedImage readImage(@NonNull byte[] bytes) throws IOException {
        try (ImageInputStream input =
                ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                final int width = reader.getWidth(0);
                final int height = reader.getHeight(0);
                if (width <= 0
                        || height <= 0
                        || width > MAX_IMAGE_SIDE
                        || height > MAX_IMAGE_SIDE
                        || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IOException(
                            "The image is " + width + " x " + height + ", past the size limit");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * Load the pixels of an image as a texture.
     *
     * @param textures The textures API.
     * @param image The image, or null for one that couldn't be decoded.
     * @param format The format to load it as: sRGB for colors, unsigned normalized for masks.
     * @param wrap How it wraps past its edges.
     * @return The texture, or null for no image.
     */
    static TextureHandle load(
            Textures textures, DecodedImage image, Format format, TextureWrap wrap) {
        if (image == null) {
            return null;
        }
        return textures.load(image.pixels.duplicate(), format, image.width, image.height, wrap);
    }
}
