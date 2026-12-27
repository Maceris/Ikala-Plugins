package com.ikalagaming.rpg.content;

/**
 * How much room a kind of thing takes up, in thousandths of a meter. It is a box, round, or an
 * opening in a wall, which is as thick as the wall.
 *
 * @param width How wide a box is, or how far along the wall an opening goes. 0 if round.
 * @param depth How deep a box is. 0 if round or an opening.
 * @param radius How far a round thing goes from its middle. 0 if it isn't round.
 * @param height How high it is.
 * @param up How far above the floor an opening starts.
 */
public record Size(int width, int depth, int radius, int height, int up) {

    /**
     * Whether this is an opening in a wall.
     *
     * @return True for a door or a window.
     */
    public boolean isOpening() {
        return depth == 0 && radius == 0;
    }

    /**
     * Whether this is round.
     *
     * @return True for anything given by its radius.
     */
    public boolean isRound() {
        return radius > 0;
    }
}
