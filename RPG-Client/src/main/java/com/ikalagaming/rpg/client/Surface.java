package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/** What is around a {@link TextPlayer}: the way to the server, and where the player reads. */
public interface Surface {

    /**
     * Send something to the server.
     *
     * @param message What.
     */
    void send(@NonNull ToServer message);

    /**
     * Add something to what the player reads.
     *
     * @param text A paragraph, which can have several lines.
     */
    void print(@NonNull String text);

    /**
     * Add something to what the player reads, with what else there is to know about it. Unless
     * something does more with it, only the text is printed, and no bare numbers.
     *
     * @param line What.
     */
    default void print(@NonNull Line line) {
        if (line.kind() != Line.Kind.NUMBERS) {
            print(line.text());
        }
    }

    /**
     * Show what is in something someone just looked into, if there is a way to besides the text.
     *
     * @param who Whoever looks.
     * @param thing What they look into.
     */
    default void open(@NonNull ThingId who, @NonNull ThingId thing) {
        // The text says it as well
    }

    /**
     * Show everything about a thing the player asked about, if there is a way to besides the text.
     *
     * @param thing The thing.
     */
    default void examine(@NonNull ThingId thing) {
        // The text says it as well
    }

    /**
     * Show something for a moment where it happened, if there is a way to.
     *
     * @param floating What.
     */
    default void show(@NonNull Floating floating) {
        // Whoever only reads was told already
    }

    /** The player wants the game saved. */
    void save();

    /** The player wants to stop playing. */
    void quit();
}
