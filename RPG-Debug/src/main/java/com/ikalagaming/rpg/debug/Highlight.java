package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Explanation.Choice;
import com.ikalagaming.textcommand.Explanation.Miss;
import com.ikalagaming.textcommand.Explanation.Option;
import com.ikalagaming.textcommand.Order;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Something to mark on the map.
 *
 * @param thing What.
 * @param look How.
 * @param text What to write next to it, below its name.
 */
record Highlight(@NonNull ThingId thing, @NonNull Look look, @NonNull String text) {

    /** How things are marked. The same colors are used for what was typed. */
    enum Look {
        /** What something is done to. */
        PATIENT(Color.rgba(110, 220, 120, 255)),
        /** What it is done with. */
        INSTRUMENT(Color.rgba(90, 190, 255, 255)),
        /** Where it is taken from, which only helps to tell what is meant. */
        PLACE(Color.rgba(200, 150, 255, 255)),
        /** What it could have been as well. */
        OPTION(Color.rgba(250, 210, 80, 255)),
        /** What it couldn't have been. */
        MISS(Color.rgba(215, 105, 95, 255));

        /** The color, as the engine packs them. */
        final int color;

        Look(int color) {
            this.color = color;
        }

        /**
         * The look of what has a role.
         *
         * @param role The role.
         * @return The look.
         */
        static Look of(@NonNull String role) {
            return switch (role) {
                case Rules.PATIENT -> PATIENT;
                case Rules.INSTRUMENT -> INSTRUMENT;
                default -> PLACE;
            };
        }
    }

    /**
     * What a way to understand something is about.
     *
     * @param answer What it comes to.
     * @return What is involved, or what it could be if that isn't clear.
     */
    static List<Highlight> of(@NonNull Answer<ThingId> answer) {
        final Map<ThingId, Highlight> out = new LinkedHashMap<>();
        if (answer instanceof Answer.Understood<ThingId> clear) {
            for (Order<ThingId> order : clear.orders()) {
                order.things()
                        .forEach(
                                (role, thing) ->
                                        out.putIfAbsent(
                                                thing,
                                                new Highlight(
                                                        thing,
                                                        Look.of(role),
                                                        order.guessed().contains(role)
                                                                ? DebugStrings.format(
                                                                        "MARK_GUESSED", role)
                                                                : role)));
            }
        } else if (answer instanceof Answer.Unclear<ThingId> unclear) {
            for (ThingId thing : unclear.options()) {
                out.put(
                        thing,
                        new Highlight(thing, Look.OPTION, DebugStrings.format("MARK_WHICH")));
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * What a way to understand something is about, as far as that is known.
     *
     * @param reading The way.
     * @return What is involved, what it could be where that isn't clear, and what the rest means.
     */
    static List<Highlight> of(@NonNull Explanation.Reading<ThingId> reading) {
        final Map<ThingId, Highlight> out = new LinkedHashMap<>();
        of(reading.answer()).forEach(mark -> out.put(mark.thing(), mark));
        if (!(reading.answer() instanceof Answer.Understood)) {
            for (Explanation.Step<ThingId> step : reading.steps()) {
                of(step).forEach(mark -> out.putIfAbsent(mark.thing(), mark));
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * What a name could have meant.
     *
     * @param choice How that was worked out.
     * @return What it means and what else it could have been. For something nobody mentioned, what
     *     wouldn't do is left out, since that is nearly everything.
     */
    static List<Highlight> of(@NonNull Choice<ThingId> choice) {
        final List<Highlight> out = new ArrayList<>();
        for (Option<ThingId> option : choice.options()) {
            if (option.miss() != Miss.UNFIT) {
                out.add(of(choice, option));
            }
        }
        return out;
    }

    /**
     * One thing a name could have meant.
     *
     * @param choice How that was worked out.
     * @param option The thing.
     * @return The same, to be marked.
     */
    static Highlight of(@NonNull Choice<ThingId> choice, @NonNull Option<ThingId> option) {
        final Look look;
        if (option.isChosen()) {
            look = Look.of(choice.role());
        } else {
            look = option.miss() == null ? Look.OPTION : Look.MISS;
        }
        return new Highlight(option.thing(), look, why(choice, option));
    }

    /**
     * Why a name means something or not.
     *
     * @param choice How that was worked out.
     * @param option The thing.
     * @return The reason.
     */
    static String why(@NonNull Choice<ThingId> choice, @NonNull Option<ThingId> option) {
        final String objections = String.join("; ", option.objections());
        if (option.isChosen()) {
            final String why = DebugStrings.format("WHY_" + choice.why());
            return objections.isEmpty() ? why : DebugStrings.format("STILL", why, objections);
        }
        final List<String> out = new ArrayList<>();
        if (option.miss() != null) {
            out.add(DebugStrings.format("MISS_" + option.miss()));
        } else if (option.objections().isEmpty()) {
            out.add(DebugStrings.format(asGood(choice)));
        }
        out.addAll(option.objections());
        return String.join("; ", out);
    }

    /**
     * What to say about something that would have done, too.
     *
     * @param choice How the name was worked out.
     * @return The key of the message.
     */
    private static String asGood(@NonNull Choice<ThingId> choice) {
        return switch (choice.why()) {
            case ASKED -> "OPTION_ASKED";
            case CLOSEST, COUNTED -> "OPTION_FURTHER";
            case IN_HAND -> "OPTION_NOT_IN_HAND";
            case MENTIONED, LAST -> "OPTION_NOT_MENTIONED";
            default -> "OPTION_LEFT";
        };
    }

    /**
     * What one thing to do is about.
     *
     * @param step How it was understood.
     * @return What its names mean.
     */
    static List<Highlight> of(@NonNull Explanation.Step<ThingId> step) {
        final List<Highlight> out = new ArrayList<>();
        for (Choice<ThingId> choice : step.choices()) {
            choice.options().stream()
                    .filter(Option::isChosen)
                    .forEach(option -> out.add(of(choice, option)));
        }
        return out;
    }
}
