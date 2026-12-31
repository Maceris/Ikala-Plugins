package com.ikalagaming.dialog.editor.play;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogGame;
import com.ikalagaming.dialog.DialogRunner;

import lombok.NonNull;

import java.util.List;
import java.util.SequencedMap;

/**
 * How things are while a conversation is tried out. Nothing of it is the real game: what
 * conversations ask about is a few {@link Setting settings}, and what comes of them changes those.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
public interface Rehearsal<T, E> {

    /**
     * What one person says.
     *
     * @param who What they are called.
     * @param text What they say.
     */
    record Spoken(@NonNull String who, @NonNull String text) {}

    /**
     * Something that is tried.
     *
     * @param text What there is to know about it, such as how hard it is.
     * @param chances How likely each way is that it can go, from 0 to 1.
     */
    record Attempt(@NonNull String text, @NonNull SequencedMap<String, Double> chances) {}

    /**
     * What can be changed about how things are. It is everything the conversations that were {@link
     * #on asked for} so far ask about.
     *
     * @return The settings, in the order to show them.
     */
    List<Setting> settings();

    /**
     * What can be changed that matters to one conversation.
     *
     * @param dialog Its ID.
     * @return The settings, in the order to show them.
     */
    default List<Setting> settings(@NonNull String dialog) {
        on(dialog);
        return settings();
    }

    /**
     * How things are for those in a conversation.
     *
     * @param dialog Its ID.
     * @return What answers its conditions.
     */
    DialogRunner.Stage<T> on(@NonNull String dialog);

    /**
     * What is said for a line or a reply. It counts as heard from then on.
     *
     * @param dialog The ID of the conversation.
     * @param name The line or reply, as an {@link DialogRunner.Offer} has it.
     * @param number How much was said before.
     * @return What is said, one after the other. Nothing if it isn't said aloud.
     */
    List<Spoken> say(@NonNull String dialog, @NonNull String name, int number);

    /**
     * What a menu calls a reply.
     *
     * @param dialog The ID of the conversation.
     * @param reply The reply, as an {@link DialogRunner.Offer} has it.
     * @return The text.
     */
    String pick(@NonNull String dialog, @NonNull String reply);

    /**
     * What players are told about why they can't pick something, or about what makes it easier.
     *
     * @param message The ID of the message.
     * @return The text.
     */
    String message(@NonNull String message);

    /**
     * What a reply costs.
     *
     * @param dialog The ID of the conversation.
     * @param price The price.
     * @return It, with the name of the coin.
     */
    String price(@NonNull String dialog, @NonNull T price);

    /**
     * Pay for a reply.
     *
     * @param dialog The ID of the conversation.
     * @param price The price.
     */
    void pay(@NonNull String dialog, @NonNull T price);

    /**
     * Have come true what comes of something said.
     *
     * @param dialog The ID of the conversation.
     * @param effect What it is.
     * @return What happened, in words.
     */
    String carryOut(@NonNull String dialog, @NonNull E effect);

    /**
     * What can come after an effect.
     *
     * @param effect The effect.
     * @return What.
     */
    DialogGame.After after(@NonNull E effect);

    /**
     * What there is to know about something that can be tried.
     *
     * @param dialog The ID of the conversation.
     * @param trial What.
     * @return It.
     */
    Attempt attempt(@NonNull String dialog, @NonNull Dialog.Trial<T> trial);

    /**
     * Remember that something was tried and won't be again.
     *
     * @param dialog The ID of the conversation.
     * @param reply The reply.
     */
    void settle(@NonNull String dialog, @NonNull String reply);

    /**
     * Take over what was said and tried before some files changed. The settings are taken over by
     * whoever plays.
     *
     * @param before How things were then.
     */
    void resume(@NonNull Rehearsal<T, E> before);
}
