package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How big things are, roughly.
 *
 * @param name What it is called.
 * @param upTo The longest side of the biggest things in it, in thousandths of a meter.
 * @param numbers What the ruleset says about things this big, in thousandths.
 */
public record SizeClass(@NonNull String name, int upTo, @NonNull SortedMap<String, Long> numbers) {

    /** Makes the map unchangeable. */
    public SizeClass {
        numbers = Collections.unmodifiableSortedMap(new TreeMap<>(numbers));
    }
}
