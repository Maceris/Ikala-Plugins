package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;

import java.util.List;

/**
 * What follows when something happens to a thing.
 *
 * @param id Its ID: that of its file, a slash and its name.
 * @param file The file it is in.
 * @param trigger What sets it off.
 * @param patient Which things it is about.
 * @param actor Whose doing it has to be.
 * @param instrument What it has to be done with. That is the actor if nothing was used.
 * @param test What has to be true, with dice at their highest, or null.
 * @param over The IDs of the rules it goes before.
 * @param outcome What follows.
 */
public record Rule(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull Trigger trigger,
        @NonNull Selector patient,
        @NonNull Selector actor,
        @NonNull Selector instrument,
        Formula test,
        @NonNull List<String> over,
        @NonNull Outcome outcome) {

    /** Makes the list unchangeable. */
    public Rule {
        over = List.copyOf(over);
    }
}
