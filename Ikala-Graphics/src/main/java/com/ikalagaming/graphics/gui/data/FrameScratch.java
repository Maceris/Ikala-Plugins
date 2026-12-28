package com.ikalagaming.graphics.gui.data;

import com.ikalagaming.graphics.gui.util.RectFloat;

import lombok.NonNull;
import org.joml.Vector2f;
import org.joml.Vector2fc;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Rectangles and vectors for IkGui's temporaries, the C++ original's values on the stack: each one
 * handed out is new to this frame, and all of them are handed out again from the next {@link
 * #reset()}, at the start of a frame. The pools grow to the most a frame takes and then stay, so a
 * steady frame allocates none. What is handed out must not be kept past the frame it was taken in:
 * IkGui keeps rectangles and vectors in fields it sets, never by reference.
 */
public final class FrameScratch {
    /**
     * The most of each kind handed out in a frame before plain new ones are made instead, so code
     * that takes them without frames, or a runaway loop, can't grow the pools without end.
     */
    private static final int LIMIT = 1 << 16;

    /** The rectangles, those before {@link #rectsUsed} handed out this frame. */
    private final List<RectFloat> rects = new ArrayList<>();

    /** The vectors, those before {@link #vectorsUsed} handed out this frame. */
    private final List<Vector2f> vectors = new ArrayList<>();

    /** Arrays of three floats, those before {@link #triplesUsed} handed out this frame. */
    private final List<float[]> triples = new ArrayList<>();

    /** Arrays of four floats, those before {@link #quadsUsed} handed out this frame. */
    private final List<float[]> quads = new ArrayList<>();

    /** Arrays of four ints, those before {@link #intQuadsUsed} handed out this frame. */
    private final List<int[]> intQuads = new ArrayList<>();

    /** Item data, those before {@link #itemDataUsed} handed out this frame. */
    private final List<LastItemData> itemData = new ArrayList<>();

    /** How many item data were handed out this frame. */
    private int itemDataUsed;

    /** How many arrays of four ints were handed out this frame. */
    private int intQuadsUsed;

    /** How many arrays of three were handed out this frame. */
    private int triplesUsed;

    /** How many arrays of four were handed out this frame. */
    private int quadsUsed;

    /** How many rectangles were handed out this frame. */
    private int rectsUsed;

    /** How many vectors were handed out this frame. */
    private int vectorsUsed;

    /** Hand everything out again, at the start of a frame. */
    public void reset() {
        rectsUsed = 0;
        vectorsUsed = 0;
        triplesUsed = 0;
        quadsUsed = 0;
        intQuadsUsed = 0;
        itemDataUsed = 0;
    }

    /**
     * A copy of an item's data for this frame, to put back after submitting other items. Each one
     * is its own, so items may nest between taking it and putting it back.
     *
     * @param other The data to copy.
     * @return The copy.
     */
    public LastItemData itemData(@NonNull LastItemData other) {
        final LastItemData data;
        if (itemDataUsed >= LIMIT) {
            data = new LastItemData();
        } else {
            if (itemDataUsed == itemData.size()) {
                itemData.add(new LastItemData());
            }
            data = itemData.get(itemDataUsed++);
        }
        data.set(other);
        return data;
    }

    /**
     * An array of four ints for this frame, as {@code new int[] {a, b, c, d}}.
     *
     * @param a The first.
     * @param b The second.
     * @param c The third.
     * @param d The fourth.
     * @return The array.
     */
    public int[] ints(int a, int b, int c, int d) {
        final int[] array;
        if (intQuadsUsed >= LIMIT) {
            array = new int[4];
        } else {
            if (intQuadsUsed == intQuads.size()) {
                intQuads.add(new int[4]);
            }
            array = intQuads.get(intQuadsUsed++);
        }
        array[0] = a;
        array[1] = b;
        array[2] = c;
        array[3] = d;
        return array;
    }

    /**
     * An array of three floats for this frame, as {@code new float[] {a, b, c}}.
     *
     * @param a The first.
     * @param b The second.
     * @param c The third.
     * @return The array.
     */
    public float[] floats(float a, float b, float c) {
        final float[] array;
        if (triplesUsed >= LIMIT) {
            array = new float[3];
        } else {
            if (triplesUsed == triples.size()) {
                triples.add(new float[3]);
            }
            array = triples.get(triplesUsed++);
        }
        array[0] = a;
        array[1] = b;
        array[2] = c;
        return array;
    }

    /**
     * An array of four floats for this frame, as {@code new float[] {a, b, c, d}}.
     *
     * @param a The first.
     * @param b The second.
     * @param c The third.
     * @param d The fourth.
     * @return The array.
     */
    public float[] floats(float a, float b, float c, float d) {
        final float[] array;
        if (quadsUsed >= LIMIT) {
            array = new float[4];
        } else {
            if (quadsUsed == quads.size()) {
                quads.add(new float[4]);
            }
            array = quads.get(quadsUsed++);
        }
        array[0] = a;
        array[1] = b;
        array[2] = c;
        array[3] = d;
        return array;
    }

    /**
     * How many rectangles and vectors were handed out this frame, for tests.
     *
     * @return The count.
     */
    public int used() {
        return rectsUsed + vectorsUsed;
    }

    /**
     * A rectangle for this frame, all zeros, as {@code new RectFloat()}.
     *
     * @return The rectangle.
     */
    public RectFloat rect() {
        return rect(0, 0, 0, 0);
    }

    /**
     * A rectangle for this frame, as {@code new RectFloat(left, top, right, bottom)}.
     *
     * @param left The left edge.
     * @param top The top edge.
     * @param right The right edge.
     * @param bottom The bottom edge.
     * @return The rectangle.
     */
    public RectFloat rect(float left, float top, float right, float bottom) {
        if (rectsUsed >= LIMIT) {
            return new RectFloat(left, top, right, bottom);
        }
        if (rectsUsed == rects.size()) {
            rects.add(new RectFloat());
        }
        final RectFloat rect = rects.get(rectsUsed++);
        rect.set(left, top, right, bottom);
        return rect;
    }

    /**
     * A copy of a rectangle for this frame, as {@code new RectFloat(other)}.
     *
     * @param other The rectangle to copy.
     * @return The copy.
     */
    public RectFloat rect(@NonNull RectFloat other) {
        return rect(other.getLeft(), other.getTop(), other.getRight(), other.getBottom());
    }

    /**
     * A rectangle for this frame from its corner and size, as {@code new RectFloat(topLeft, size)}.
     *
     * @param topLeft The top left corner.
     * @param size The width and height.
     * @return The rectangle.
     */
    public RectFloat rect(@NonNull Vector2f topLeft, @NonNull Vector2f size) {
        return rect(topLeft.x, topLeft.y, topLeft.x + size.x, topLeft.y + size.y);
    }

    /**
     * A rectangle for this frame from a vector of its edges, as {@code new RectFloat(values)}.
     *
     * @param values The left, top, right and bottom edges.
     * @return The rectangle.
     */
    public RectFloat rect(@NonNull Vector4f values) {
        return rect(values.x, values.y, values.z, values.w);
    }

    /**
     * A vector for this frame, zero, as {@code new Vector2f()}.
     *
     * @return The vector.
     */
    public Vector2f vector() {
        return vector(0, 0);
    }

    /**
     * A vector for this frame, as {@code new Vector2f(x, y)}.
     *
     * @param x Across.
     * @param y Down.
     * @return The vector.
     */
    public Vector2f vector(float x, float y) {
        if (vectorsUsed >= LIMIT) {
            return new Vector2f(x, y);
        }
        if (vectorsUsed == vectors.size()) {
            vectors.add(new Vector2f());
        }
        final Vector2f vector = vectors.get(vectorsUsed++);
        vector.set(x, y);
        return vector;
    }

    /**
     * A vector for this frame with both parts the same, as {@code new Vector2f(value)}.
     *
     * @param value Both parts.
     * @return The vector.
     */
    public Vector2f vector(float value) {
        return vector(value, value);
    }

    /**
     * A copy of a vector for this frame, as {@code new Vector2f(other)}.
     *
     * @param other The vector to copy.
     * @return The copy.
     */
    public Vector2f vector(@NonNull Vector2fc other) {
        return vector(other.x(), other.y());
    }
}
