package com.ikalagaming.music.synth;

/** A filter with two steps of memory, after the well-known audio cookbook formulas. */
final class Filter {
    private final double b0;
    private final double b1;
    private final double b2;
    private final double a1;
    private final double a2;
    private double one;
    private double two;

    private Filter(double b0, double b1, double b2, double a0, double a1, double a2) {
        this.b0 = b0 / a0;
        this.b1 = b1 / a0;
        this.b2 = b2 / a0;
        this.a1 = a1 / a0;
        this.a2 = a2 / a0;
    }

    private static double turn(double hertz) {
        return 2 * Math.PI * hertz / Synth.SAMPLE_RATE;
    }

    /**
     * Make one that takes out what is above a frequency.
     *
     * @param hertz The frequency.
     * @param sharp How sharply it turns; 0.7 is plain.
     * @return The filter.
     */
    static Filter lowPass(double hertz, double sharp) {
        final double cos = Math.cos(turn(hertz));
        final double wide = Math.sin(turn(hertz)) / (2 * sharp);
        final double side = (1 - cos) / 2;
        return new Filter(side, 1 - cos, side, 1 + wide, -2 * cos, 1 - wide);
    }

    /**
     * Make one that takes out what is below a frequency.
     *
     * @param hertz The frequency.
     * @param sharp How sharply it turns; 0.7 is plain.
     * @return The filter.
     */
    static Filter highPass(double hertz, double sharp) {
        final double cos = Math.cos(turn(hertz));
        final double wide = Math.sin(turn(hertz)) / (2 * sharp);
        final double side = (1 + cos) / 2;
        return new Filter(side, -1 - cos, side, 1 + wide, -2 * cos, 1 - wide);
    }

    /**
     * Make one that raises or lowers what is around a frequency.
     *
     * @param hertz The frequency.
     * @param sharp How narrow it is.
     * @param decibels How much it adds.
     * @return The filter.
     */
    static Filter bell(double hertz, double sharp, double decibels) {
        final double cos = Math.cos(turn(hertz));
        final double wide = Math.sin(turn(hertz)) / (2 * sharp);
        final double gain = Math.pow(10, decibels / 40);
        return new Filter(
                1 + wide * gain,
                -2 * cos,
                1 - wide * gain,
                1 + wide / gain,
                -2 * cos,
                1 - wide / gain);
    }

    /**
     * Filter a sample.
     *
     * @param in The sample.
     * @return The result.
     */
    double next(double in) {
        final double out = b0 * in + one;
        one = b1 * in - a1 * out + two;
        two = b2 * in - a2 * out;
        return out;
    }
}
