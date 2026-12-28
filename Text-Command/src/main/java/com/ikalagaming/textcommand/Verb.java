package com.ikalagaming.textcommand;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Map;

/** One way to say an action. Two are only the same if they are the same object. */
@RequiredArgsConstructor
final class Verb {

    /** The action. */
    @NonNull final Action action;

    /** The part of the sentence that each of the action's roles is. */
    @NonNull final Map<String, String> said;

    /** How parts are marked, where that differs from the language's usual ways. */
    @NonNull final Map<String, List<Mark>> marks;

    /** Sentences of its own, or null if it goes into the language's usual ones. */
    final List<List<Token>> sentences;

    /** The verb, or its first piece. Empty if it has sentences of its own. */
    @NonNull final String word;

    /** The second piece, or null if it is in one piece. */
    final String end;

    /** The form it is in, or null. */
    final String form;

    @Override
    public String toString() {
        return action.id();
    }
}
