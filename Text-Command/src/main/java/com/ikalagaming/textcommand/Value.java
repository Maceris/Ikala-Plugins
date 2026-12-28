package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What goes into a hole of a {@link Line}. How it is written is up to the {@link Wording}. */
public sealed interface Value {

    /** The trait of a name that belongs to one thing, like a person's. */
    String PROPER = "proper";

    /** The trait of whoever is spoken to. */
    String YOU = "you";

    /** The trait of what something is done to if that is whoever does it. */
    String SELF = "self";

    /** The trait of an amount of something, such as 2 hours, which is said with its number. */
    String AMOUNT = "amount";

    /** What only the game can say about something. */
    Set<String> TRAITS = Set.of(PROPER, YOU, SELF, AMOUNT);

    /**
     * Something with a name.
     *
     * @param about What its name says about itself, as {@link LanguageReader#nameSchema()} read it.
     * @param count How many there are.
     * @param traits What else is true of it that lines and ways to say it can ask for, such as
     *     those in {@link #TRAITS}.
     */
    record Named(@NonNull Map<String, ?> about, int count, @NonNull Set<String> traits)
            implements Value {
        /** Makes the collections unchangeable. */
        public Named {
            about = Map.copyOf(about);
            traits = Set.copyOf(traits);
        }
    }

    /**
     * A number.
     *
     * @param amount The number.
     */
    record Number(@NonNull BigDecimal amount) implements Value {}

    /**
     * Something written already.
     *
     * @param text The text.
     */
    record Text(@NonNull String text) implements Value {}

    /**
     * Several of these.
     *
     * @param values The values, in order.
     */
    record Several(@NonNull List<Value> values) implements Value {
        /** Makes the list unchangeable. */
        public Several {
            values = List.copyOf(values);
        }
    }

    /**
     * The name of one thing that is written as it is, like a player's.
     *
     * @param name The name.
     * @return The value.
     */
    static Value proper(@NonNull String name) {
        return new Named(Map.of(LanguageReader.KEY_NAME, name), 1, Set.of(PROPER));
    }
}
