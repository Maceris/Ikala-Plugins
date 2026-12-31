package com.ikalagaming.dialog.editor;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.play.Rehearsal;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.List;
import java.util.SortedMap;

/**
 * Everything a game has to say, as its files were when they were read.
 *
 * @param <T> What conditions are. They are written with {@code toString}.
 * @param <E> What effects are.
 */
public interface Project<T, E> {

    /** Asks {@link #choices} for the roles of a conversation, with whoever starts it. */
    String ROLES = "roles";

    /** Asks {@link #choices} for the roles of everyone but whoever starts it. */
    String OTHERS = "others";

    /** Asks {@link #choices} for whom a conversation can be with. */
    String PEOPLE = "people";

    /** Asks {@link #choices} for what can be tried. */
    String CHECKS = "checks";

    /** Asks {@link #choices} for the pools of words. */
    String POOLS = "pools";

    /** Asks {@link #choices} for the facts that words can ask for. */
    String FACTS = "facts";

    /** Asks {@link #choices} for what can be said about why a reply can't be picked. */
    String MESSAGES = "messages";

    /**
     * Another file that says the name of a line.
     *
     * @param file The file.
     * @param path The keys that lead to the name.
     */
    record Use(@NonNull Path file, @NonNull List<String> path) {
        /** Makes the list unchangeable. */
        public Use {
            path = List.copyOf(path);
        }
    }

    /**
     * The conversations, each with what it has from its parents.
     *
     * @return They, by ID.
     */
    SortedMap<String, Dialog<T, E>> dialogs();

    /**
     * What new conversations can be a part of.
     *
     * @return What goes before the colon of their IDs.
     */
    List<String> places();

    /**
     * What a new conversation usually builds on.
     *
     * @param dialog The ID it will have.
     * @return The ID of the parent, or null if nothing.
     */
    String usualParent(@NonNull String dialog);

    /**
     * The languages things are said in.
     *
     * @return What each is called in the files, the one everything is translated from first.
     */
    List<String> languages();

    /**
     * The file that says how a conversation goes.
     *
     * @param dialog Its ID, which there may not be yet.
     * @return The file.
     */
    Path logic(@NonNull String dialog);

    /**
     * The file with the words of a conversation.
     *
     * @param dialog Its ID, which there may not be yet.
     * @param language The language.
     * @return The file, which there may not be yet.
     */
    Path words(@NonNull String dialog, @NonNull String language);

    /**
     * The other files and folders that conversations depend on. When one changes, everything is
     * read again.
     *
     * @return They.
     */
    default List<Path> others() {
        return List.of();
    }

    /**
     * The words that the conversation's own file has for a line or a reply.
     *
     * @param dialog The ID of the conversation.
     * @param name The line or reply.
     * @param language The language.
     * @return The words, or null if that file has none.
     */
    Words find(@NonNull String dialog, @NonNull String name, @NonNull String language);

    /**
     * What is said, wherever the words are from.
     *
     * @param dialog The ID of the conversation.
     * @param name The line or reply.
     * @param language The language.
     * @return The ways to say it, none if there are no words, or it isn't said aloud.
     */
    List<Words.Way> said(@NonNull String dialog, @NonNull String name, @NonNull String language);

    /**
     * What a menu calls a reply, wherever the words are from.
     *
     * @param dialog The ID of the conversation.
     * @param name The reply.
     * @param language The language.
     * @return The text, or null if there is none.
     */
    String pick(@NonNull String dialog, @NonNull String name, @NonNull String language);

    /**
     * What is wrong with the files.
     *
     * @return The problems, the errors first.
     */
    List<Problem> problems();

    /**
     * Say a condition in words.
     *
     * @param test The condition.
     * @return The words, such as "Nell is angry".
     */
    String describe(@NonNull T test);

    /**
     * Say an effect in words.
     *
     * @param effect The effect.
     * @return The words, such as "gives a candle".
     */
    String describeEffect(@NonNull E effect);

    /**
     * The ways something can go that is tried.
     *
     * @param check What is tried, as the file says it.
     * @return The ways, as hoped first.
     */
    List<String> results(@NonNull String check);

    /**
     * What there is to pick from.
     *
     * @param what What for: one of the names in this interface, or one of an {@link
     *     EffectKind.Part}.
     * @param dialog The ID of the conversation it is for.
     * @return The choices, written as the file of that conversation has to.
     */
    List<Choice> choices(@NonNull String what, @NonNull String dialog);

    /**
     * What makes something new to pick from.
     *
     * @param what What for, as for {@link #choices}.
     * @return It, or null if there is no way to.
     */
    default Maker maker(@NonNull String what) {
        return null;
    }

    /**
     * How a file writes the ID of something.
     *
     * @param dialog The conversation the file is of.
     * @param id The whole ID.
     * @return It, or a shorter one that means the same there.
     */
    String within(@NonNull String dialog, @NonNull String id);

    /**
     * The other files that say the name of a line, and don't belong to conversations.
     *
     * @param dialog The ID of the conversation.
     * @param line The line.
     * @return Where.
     */
    default List<Use> uses(@NonNull String dialog, @NonNull String line) {
        return List.of();
    }

    /**
     * What can come of something said.
     *
     * @return The kinds, in the order to list them.
     */
    List<EffectKind> effects();

    /**
     * What conditions can ask.
     *
     * @param dialog The ID of the conversation they are for.
     * @return The questions, in the order to list them. Each can be used as it is.
     */
    List<Question> questions(@NonNull String dialog);

    /**
     * Get ready to play conversations.
     *
     * @param language The language to play them in.
     * @return How things are at first.
     */
    Rehearsal<T, E> rehearse(@NonNull String language);
}
