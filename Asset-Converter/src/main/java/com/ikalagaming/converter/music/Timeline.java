package com.ikalagaming.converter.music;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.music.compose.Bar;
import com.ikalagaming.music.compose.Mix;
import com.ikalagaming.music.compose.Note;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.play.MusicView;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws bars as they scroll past: the tuned parts' notes by pitch, the drums in lanes, and the
 * energy underneath. What has been heard is left of the line, and what is drafted is paler, to its
 * right.
 */
final class Timeline {
    /** Beats shown. */
    private static final double SHOWN = 44;

    /** How far across the line for now is. */
    private static final double NOW = 0.6;

    /** The height of a drum lane. */
    private static final float LANE = 13;

    /** The height of the energy graph. */
    private static final float ENERGY = 56;

    /** The height of the row of chords and themes. */
    private static final float HEADER = 34;

    /** Room on the left for names. */
    private static final float MARGIN = 58;

    /** The size of small text. */
    private static final int SMALL = 12;

    /** The most energy there is. */
    private static final double MOST = 10;

    /** Pitches shown at least. */
    private static final double FEWEST = 30;

    /** How quickly the range of pitches shown follows the notes. */
    private static final double FOLLOW = 0.06;

    private static final int BACKGROUND = Color.rgba(18, 20, 26, 255);
    private static final int BAR_LINE = Color.rgba(255, 255, 255, 26);
    private static final int PHRASE_LINE = Color.rgba(255, 255, 255, 110);
    private static final int TEXT = Color.rgba(214, 218, 226, 255);

    /** Text that matters less. */
    static final int FAINT_TEXT = Color.rgba(150, 156, 168, 255);

    private static final int NOW_LINE = Color.rgba(255, 255, 255, 230);
    private static final int DRAFT_SHADE = Color.rgba(18, 20, 26, 120);
    private static final int DRUM = Color.rgba(196, 200, 208, 255);
    private static final int GOT = Color.rgba(238, 164, 72, 255);
    private static final int GOT_FILL = Color.rgba(238, 164, 72, 70);
    private static final int WANTED = Color.rgba(255, 255, 255, 170);

    /** The least opaque a note is drawn. */
    private static final int FAINTEST = 40;

    private static final Role[] DRUMS = {Role.PERC, Role.HATS, Role.SNARE, Role.KICK};

    /** Names worked out once for each bar, since drawing shouldn't make strings every frame. */
    private final Map<Bar, String> chordNames = new IdentityHashMap<>();

    /** The bars the names are for. */
    private MusicView named;

    /** The lowest pitch shown. */
    private double low = 36;

    /** The highest pitch shown. */
    private double high = 84;

    /**
     * A role's color.
     *
     * @param role The role.
     * @return The color.
     */
    static int color(Role role) {
        return switch (role) {
            case PAD -> Color.rgba(96, 128, 214, 255);
            case KEYS -> Color.rgba(64, 178, 166, 255);
            case ARP -> Color.rgba(170, 116, 214, 255);
            case BASS -> Color.rgba(214, 96, 92, 255);
            case LEAD -> Color.rgba(246, 206, 84, 255);
            default -> DRUM;
        };
    }

    /**
     * Draw the timeline where the cursor is.
     *
     * @param view What the music is doing.
     * @param beat The beat being heard.
     * @param width How wide.
     * @param height How tall.
     */
    void draw(MusicView view, double beat, float width, float height) {
        final DrawList draw = IkGui.getWindowDrawList();
        final var corner = IkGui.getCursorScreenPos();
        final float left = corner.x;
        final float top = corner.y;
        IkGui.dummy(width, height);
        draw.addRectFilled(left, top, left + width, top + height, BACKGROUND, 4);

        final Plot plot =
                new Plot(
                        draw,
                        left + MARGIN,
                        left + width,
                        top + HEADER,
                        top + height - ENERGY - DRUMS.length * LANE - 8,
                        beat - SHOWN * NOW,
                        (width - MARGIN) / SHOWN);
        name(view);
        follow(view);
        names(draw, left + 6, plot);
        draw.pushClipRect(plot.left, top, plot.right, top + height, true);
        for (Bar bar : view.played()) {
            bar(plot, bar, top, top + height);
        }
        final float now = plot.x(beat);
        for (Bar bar : view.draft()) {
            bar(plot, bar, top, top + height);
        }
        energy(plot, view, top + height - 4);
        // Everything past now is still only a draft
        draw.addRectFilled(now, top, plot.right, top + height, DRAFT_SHADE);
        draw.addLine(now, top, now, top + height, NOW_LINE, 2);
        draw.popClipRect();
    }

    /**
     * Where things go.
     *
     * @param draw What to draw with.
     * @param left The left edge.
     * @param right The right edge.
     * @param top The top of the pitched notes.
     * @param bottom The bottom of the pitched notes.
     * @param first The beat at the left edge.
     * @param scale Pixels a beat.
     */
    private record Plot(
            DrawList draw,
            float left,
            float right,
            float top,
            float bottom,
            double first,
            double scale) {
        float x(double beat) {
            return (float) (left + (beat - first) * scale);
        }

        float lane(int lane) {
            return bottom + 4 + lane * LANE;
        }
    }

    private void names(DrawList draw, float x, Plot plot) {
        draw.addText(SMALL, x, plot.top - HEADER + 3, FAINT_TEXT, "Theme");
        draw.addText(SMALL, x, plot.top - HEADER + 18, FAINT_TEXT, "Chord");
        for (int i = 0; i < DRUMS.length; ++i) {
            draw.addText(SMALL, x, plot.lane(i), FAINT_TEXT, MusicWindow.label(DRUMS[i]));
        }
        draw.addText(SMALL, x, plot.lane(DRUMS.length) + 6, FAINT_TEXT, "Energy");
        for (double pitch = Math.ceil(low / 12) * 12; pitch <= high; pitch += 12) {
            final float y = y(plot, pitch);
            draw.addLine(plot.left, y, plot.right, y, BAR_LINE, 1);
            draw.addText(SMALL, x, y - 6, FAINT_TEXT, OCTAVES[octave(pitch)]);
        }
    }

    /** Names of the Cs, from the lowest. */
    private static final String[] OCTAVES = {"C-1", "C0", "C1", "C2", "C3", "C4", "C5", "C6", "C7"};

    private static int octave(double pitch) {
        return Math.max(0, Math.min(OCTAVES.length - 1, (int) Math.round(pitch / 12)));
    }

    private float y(Plot plot, double pitch) {
        return (float) (plot.bottom - (pitch - low) / (high - low) * (plot.bottom - plot.top));
    }

    private void bar(Plot plot, Bar bar, float top, float bottom) {
        final float from = plot.x(bar.startBeat());
        final float to = plot.x(bar.startBeat() + bar.beats());
        if (to < plot.left || from > plot.right) {
            return;
        }
        final DrawList draw = plot.draw;
        final boolean phrase = bar.inPhrase() == 0;
        draw.addLine(from, top, from, bottom, phrase ? PHRASE_LINE : BAR_LINE, phrase ? 2 : 1);
        if (phrase && !bar.theme().isEmpty()) {
            draw.addText(SMALL, from + 5, top + 3, TEXT, bar.theme());
            draw.addText(SMALL, from + 58, top + 3, FAINT_TEXT, bar.section());
        }
        final String chord = chordNames.get(bar);
        if (chord != null) {
            draw.addText(SMALL, from + 5, top + 18, TEXT, chord);
        }
        final float tall = Math.max(3, y(plot, 0) - y(plot, 1));
        for (Note note : bar.notes()) {
            final double beat = bar.startBeat() + note.beat();
            final float start = plot.x(beat);
            if (note.role().isDrum()) {
                drum(plot, note, start, level(bar, note));
                continue;
            }
            final float end = Math.max(start + 2, plot.x(beat + note.length()) - 1);
            final float y = y(plot, note.pitch());
            draw.addRectFilled(
                    start,
                    y - tall / 2,
                    end,
                    y + tall / 2,
                    faded(color(note.role()), level(bar, note)),
                    2);
        }
    }

    /** How far a note's layer has faded in, so that fades can be seen. */
    private static double level(Bar bar, Note note) {
        final List<Mix> mixes = bar.mix();
        for (int i = 0; i < mixes.size(); ++i) {
            final Mix mix = mixes.get(i);
            if (mix.role() == note.role() && mix.genre().id().equals(note.layer())) {
                final double done = note.beat() / bar.beats();
                return mix.levelStart() + (mix.levelEnd() - mix.levelStart()) * done;
            }
        }
        return 1;
    }

    private static int faded(int color, double level) {
        final int alpha = (int) (FAINTEST + (255 - FAINTEST) * level);
        return color & ~0xFF | alpha;
    }

    private void drum(Plot plot, Note note, float x, double level) {
        for (int lane = 0; lane < DRUMS.length; ++lane) {
            if (DRUMS[lane] == note.role()) {
                final float y = plot.lane(lane);
                // Louder hits are taller
                final float inset = (float) (1 - note.velocity()) * (LANE - 5) / 2 + 1.5f;
                plot.draw.addRectFilled(
                        x, y + inset, x + 4, y + LANE - inset, faded(DRUM, level), 1);
            }
        }
    }

    private void energy(Plot plot, MusicView view, float bottom) {
        final double scale = (ENERGY - 8) / MOST;
        for (List<Bar> bars : List.of(view.played(), view.draft())) {
            for (Bar bar : bars) {
                final float from = plot.x(bar.startBeat());
                final float to = plot.x(bar.startBeat() + bar.beats());
                final float y = (float) (bottom - bar.energy() * scale);
                plot.draw.addRectFilled(from, y, to, bottom, GOT_FILL);
                plot.draw.addLine(from, y, to, y, GOT, 2);
            }
        }
        final double wanted = view.target().silent() ? 0 : view.target().energy();
        final float y = (float) (bottom - wanted * scale);
        plot.draw.addLine(plot.left, y, plot.right, y, WANTED, 1);
    }

    /** Works out chord names when the bars change, leaving out repeats. */
    private void name(MusicView view) {
        if (view == named) {
            return;
        }
        named = view;
        chordNames.clear();
        String last = "";
        for (List<Bar> bars : List.of(view.played(), view.draft())) {
            for (Bar bar : bars) {
                final String name = bar.theme().isEmpty() ? "" : bar.chord().describe(bar.scale());
                if (!name.equals(last) || bar.inPhrase() == 0) {
                    chordNames.put(bar, name);
                }
                last = name;
            }
        }
    }

    /** Eases the range of pitches toward what the notes need. */
    private void follow(MusicView view) {
        double lowest = Double.MAX_VALUE;
        double highest = -Double.MAX_VALUE;
        for (Bar bar : view.played()) {
            for (Note note : bar.notes()) {
                if (!note.role().isDrum()) {
                    lowest = Math.min(lowest, note.pitch());
                    highest = Math.max(highest, note.pitch());
                }
            }
        }
        if (lowest > highest) {
            return;
        }
        final double middle = (lowest + highest) / 2;
        final double half = Math.max(FEWEST, highest - lowest + 6) / 2;
        low += (middle - half - low) * FOLLOW;
        high += (middle + half - high) * FOLLOW;
    }
}
