package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Explanation.Choice;
import com.ikalagaming.textcommand.Explanation.Reading;
import com.ikalagaming.textcommand.Explanation.Span;
import com.ikalagaming.textcommand.Explanation.Step;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A piece of what was typed that is all for the same thing.
 *
 * @param text The piece.
 * @param at Where it starts.
 * @param color What color it has.
 * @param role What it is for, for a tooltip.
 * @param marks What to mark on the map while it is pointed at.
 */
record Segment(
        @NonNull String text,
        int at,
        int color,
        @NonNull String role,
        @NonNull List<Highlight> marks) {

    /** The color of verbs. */
    static final int VERB = Color.WHITE;

    /** The color of words that change nothing, and of those between others. */
    static final int REST = Color.rgba(150, 150, 150, 255);

    /** The color of what isn't understood. */
    static final int WRONG = Color.rgba(255, 90, 90, 255);

    /**
     * Take what was typed apart.
     *
     * @param typed What was typed.
     * @param out How it was understood.
     * @param reading Which way to understand it, or null if there is none.
     * @return The pieces, which are all of it.
     */
    static List<Segment> of(
            @NonNull String typed, @NonNull Explanation<ThingId> out, Reading<ThingId> reading) {
        final Segment rest = new Segment("", 0, REST, DebugStrings.format("PIECE_REST"), List.of());
        final Segment[] pieces = new Segment[typed.length()];
        Arrays.fill(pieces, rest);
        if (reading != null) {
            for (Step<ThingId> step : reading.steps()) {
                final Segment verb =
                        new Segment(
                                "",
                                0,
                                VERB,
                                DebugStrings.format("PIECE_VERB", step.action()),
                                Highlight.of(step));
                step.said().forEach(span -> paint(pieces, span, verb));
                for (Choice<ThingId> choice : step.choices()) {
                    if (choice.at() != null) {
                        paint(pieces, choice.at(), name(choice));
                    }
                }
            }
        } else if (out.answer() instanceof Answer.Unknown<ThingId> unknown) {
            final int at = Math.max(0, typed.indexOf(unknown.words()));
            final String why = DebugStrings.format("PIECE_UNKNOWN");
            paint(
                    pieces,
                    new Span(at, at + unknown.words().length()),
                    new Segment("", 0, WRONG, why, List.of()));
        } else {
            final String why = DebugStrings.format("PIECE_SENSELESS");
            paint(
                    pieces,
                    new Span(out.readTo(), typed.length()),
                    new Segment("", 0, WRONG, why, List.of()));
        }
        return joined(typed, pieces);
    }

    private static Segment name(@NonNull Choice<ThingId> choice) {
        final int color;
        if (choice.why() == Explanation.Why.ASKED) {
            color = Highlight.Look.OPTION.color;
        } else if (choice.options().stream().anyMatch(Explanation.Option::isChosen)) {
            color = Highlight.Look.of(choice.role()).color;
        } else {
            color = WRONG;
        }
        return new Segment(
                "",
                0,
                color,
                DebugStrings.format("PIECE_NAME", choice.role()),
                Highlight.of(choice));
    }

    private static void paint(
            Segment @NonNull [] pieces, @NonNull Span span, @NonNull Segment piece) {
        for (int i = span.at(); i < Math.min(span.end(), pieces.length); ++i) {
            pieces[i] = piece;
        }
    }

    private static List<Segment> joined(@NonNull String typed, Segment @NonNull [] pieces) {
        final List<Segment> out = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= pieces.length; ++i) {
            // One object is one piece, however alike another is
            if (i == pieces.length || pieces[i] != pieces[start]) {
                final Segment piece = pieces[start];
                out.add(
                        new Segment(
                                typed.substring(start, i),
                                start,
                                piece.color(),
                                piece.role(),
                                piece.marks()));
                start = i;
            }
        }
        return out;
    }
}
