package com.ikalagaming.graphics.ui.graph;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import javax.annotation.Nullable;

/** Which links light up while the mouse is over a node. */
public enum Highlight {
    /** None. */
    NONE,
    /** The node's own links, in and out. */
    EDGES,
    /** The links leading to the node, back to where they start, like a skill's prerequisites. */
    ANCESTORS,
    /** The links leading on from the node, to everything it unlocks. */
    DESCENDANTS;

    /**
     * Light up the links that belong to a node, setting whether each {@link Router.Link#isLit}.
     *
     * @param links Every link.
     * @param node The key of the node the mouse is over, or null.
     */
    public void light(@NonNull List<Router.Link> links, @Nullable Object node) {
        for (int i = 0; i < links.size(); ++i) {
            links.get(i).lit = false;
        }
        if (node == null || this == NONE) {
            return;
        }
        if (this == EDGES) {
            for (int i = 0; i < links.size(); ++i) {
                final Router.Link link = links.get(i);
                link.lit = link.from().equals(node) || link.to().equals(node);
            }
            return;
        }
        // Follow the links one at a time, each only once so cycles end
        Router.Link toFollow = lightFrom(links, node, null);
        while (toFollow != null) {
            final Router.Link link = toFollow;
            toFollow = link.nextToFollow;
            link.nextToFollow = null;
            toFollow = lightFrom(links, this == ANCESTORS ? link.from() : link.to(), toFollow);
        }
    }

    /**
     * Light up the links next to a node, on the side being followed, that aren't yet.
     *
     * @param links Every link.
     * @param node The node's key.
     * @param toFollow The first link to follow after this, or null.
     * @return The first link to follow, with the new ones before the rest.
     */
    private Router.Link lightFrom(
            @NonNull List<Router.Link> links,
            @NonNull Object node,
            @Nullable Router.Link toFollow) {
        Router.Link first = toFollow;
        for (int i = 0; i < links.size(); ++i) {
            final Router.Link link = links.get(i);
            if (!link.lit && (this == ANCESTORS ? link.to() : link.from()).equals(node)) {
                link.lit = true;
                link.nextToFollow = first;
                first = link;
            }
        }
        return first;
    }

    /**
     * Read a highlight from a spec.
     *
     * @param text The text, like {@code ancestors}.
     * @return The highlight.
     * @throws IllegalArgumentException If it isn't one.
     */
    public static Highlight parse(@NonNull String text) {
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "not a highlight, use none, edges, ancestors or descendants: " + text, e);
        }
    }
}
