package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.edit.Entry;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Says in words what lines and replies need and do.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
final class Phrases<T, E> {

    private final Desk<T, E> desk;

    /**
     * Make phrases.
     *
     * @param desk What they are about.
     */
    Phrases(@NonNull Desk<T, E> desk) {
        this.desk = desk;
    }

    /**
     * What has to be true for a reply, and what is special about it.
     *
     * @param reply The reply.
     * @return Short notes, for beside it.
     */
    List<String> needs(@NonNull Dialog.Reply<T, E> reply) {
        final List<String> out = new ArrayList<>();
        if (reply.test() != null) {
            out.add("if " + desk.project().describe(reply.test()));
        }
        if (!reply.with().isEmpty()) {
            out.add("with " + String.join(", ", reply.with()));
        }
        reply.needs().forEach(one -> out.add("needs " + desk.project().describe(one.test())));
        if (reply.price() != null) {
            out.add("costs " + reply.price());
        }
        if (reply.trial() != null) {
            out.add("try " + label(reply.trial().check()) + " " + reply.trial().difficulty());
        }
        if (reply.isOnce()) {
            out.add("once");
        }
        if (reply.use() != null) {
            out.add("lists " + reply.use());
        }
        return out;
    }

    private String label(String check) {
        return desk.project().choices(Project.CHECKS, desk.getDialog()).stream()
                .filter(one -> check.equals(one.value()) || check.endsWith(":" + one.value()))
                .findFirst()
                .map(Choice::label)
                .orElse(check);
    }

    /**
     * What comes of something, in words.
     *
     * @param effects The effects.
     * @return One text for each.
     */
    List<String> effects(@NonNull List<E> effects) {
        return effects.stream().map(desk.project()::describeEffect).toList();
    }

    /**
     * Where something leads, with the beginning of what is said there.
     *
     * @param go The line, or null for the end.
     * @return It.
     */
    String target(String go) {
        if (go == null) {
            return "ends";
        }
        final int into = go.lastIndexOf(Dialog.INTO);
        final String gist =
                desk.gist(
                        into < 0 ? desk.getDialog() : desk.whole(go.substring(0, into)),
                        Entry.line(go.substring(into + 1)));
        return go + (gist.isEmpty() ? "" : "  \"" + Look.shortened(gist, 40) + "\"");
    }
}
