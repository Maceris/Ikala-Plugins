package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.rules.Fact;
import com.ikalagaming.rpg.rules.Info;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Everything there is to show about a thing, in the player's language. How it looks is up to
 * whoever shows it, and {@link #plain} is for where there is only text.
 *
 * @param blueprint The ID of the kind of thing.
 * @param title What it is called.
 * @param picture The file with its picture, or null if it has none.
 * @param entries What the rules say about it, in order.
 * @param texts The texts about it, in order.
 */
public record ItemCard(
        @NonNull String blueprint,
        @NonNull String title,
        Path picture,
        @NonNull List<Entry> entries,
        @NonNull List<Text> texts) {

    /** Makes the lists unchangeable. */
    public ItemCard {
        entries = List.copyOf(entries);
        texts = List.copyOf(texts);
    }

    /**
     * Something the rules say about it.
     *
     * @param fact What, for comparing and searching.
     * @param name What it is called, or null if it doesn't need that.
     * @param text What it says.
     */
    public record Entry(@NonNull Fact fact, String name, @NonNull String text) {}

    /**
     * A text about it.
     *
     * @param kind The ID of the kind of text.
     * @param style What it is for.
     * @param text The text.
     */
    public record Text(@NonNull String kind, @NonNull Info.Style style, @NonNull String text) {}

    /**
     * What the rules say that belongs in one place.
     *
     * @param place The place.
     * @return The entries, in order.
     */
    public List<Entry> at(@NonNull Info.Place place) {
        return entries.stream().filter(entry -> entry.fact().place() == place).toList();
    }

    /**
     * All of it as lines of text.
     *
     * @return The lines, from top to bottom.
     */
    public List<String> plain() {
        final List<String> out = new ArrayList<>(List.of(title));
        entries.stream()
                .filter(entry -> entry.fact().place().compareTo(Info.Place.TYPE) < 0)
                .sorted(Comparator.comparing(entry -> entry.fact().place()))
                .forEach(entry -> out.add(line(entry)));
        texts.forEach(text -> out.add(text.text()));
        entries.stream()
                .filter(entry -> entry.fact().place().compareTo(Info.Place.TYPE) >= 0)
                .sorted(Comparator.comparing(entry -> entry.fact().place()))
                .forEach(entry -> out.add(line(entry)));
        return out;
    }

    private static String line(@NonNull Entry entry) {
        return entry.name() == null ? entry.text() : entry.name() + ": " + entry.text();
    }
}
