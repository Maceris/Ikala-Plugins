package com.ikalagaming.dialog.editor;

/**
 * A game whose conversations are written.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@FunctionalInterface
public interface EditorGame<T, E> {
    /**
     * Read everything from its files again.
     *
     * @return All there is. If files are broken, that is less, and has the problems.
     */
    Project<T, E> load();
}
