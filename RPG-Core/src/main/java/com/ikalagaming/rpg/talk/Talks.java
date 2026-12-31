package com.ikalagaming.rpg.talk;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.rules.Formula;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * What people can talk about, as packs have it.
 *
 * @param dialogs The conversations by ID, each with what it has from its parents.
 * @param files The file of each conversation.
 * @param quests The quests by ID.
 * @param memories Whose each thing is that can be remembered, by its ID.
 * @param scripts The scripts by ID.
 * @param topics What anyone can be asked about by ID, in the order to offer it.
 * @param barks What people say without being spoken to, by ID.
 * @param watches Where people mind the party being, by ID.
 */
public record Talks(
        @NonNull SortedMap<String, Dialog<Formula, Consequence>> dialogs,
        @NonNull Map<String, PackFile> files,
        @NonNull SortedMap<String, Quest> quests,
        @NonNull SortedMap<String, Owner> memories,
        @NonNull SortedMap<String, Script> scripts,
        @NonNull SequencedMap<String, Topic> topics,
        @NonNull SortedMap<String, Bark> barks,
        @NonNull SortedMap<String, Watch> watches) {

    /** Nothing at all. */
    public static final Talks NONE =
            new Talks(
                    Collections.emptySortedMap(),
                    Map.of(),
                    Collections.emptySortedMap(),
                    Collections.emptySortedMap(),
                    Collections.emptySortedMap(),
                    new LinkedHashMap<>(),
                    Collections.emptySortedMap(),
                    Collections.emptySortedMap());

    /** Makes the maps unchangeable. */
    public Talks {
        dialogs = Collections.unmodifiableSortedMap(new TreeMap<>(dialogs));
        files = Map.copyOf(files);
        quests = Collections.unmodifiableSortedMap(new TreeMap<>(quests));
        memories = Collections.unmodifiableSortedMap(new TreeMap<>(memories));
        scripts = Collections.unmodifiableSortedMap(new TreeMap<>(scripts));
        topics = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(topics));
        barks = Collections.unmodifiableSortedMap(new TreeMap<>(barks));
        watches = Collections.unmodifiableSortedMap(new TreeMap<>(watches));
    }

    /**
     * The conversation someone has: their own, or else that of the closest thing their blueprint
     * builds on.
     *
     * @param who The ID of their blueprint.
     * @param definitions What there is.
     * @return The conversation, or null if they have nothing to say.
     */
    public Dialog<Formula, Consequence> of(@NonNull String who, @NonNull Definitions definitions) {
        String id = who;
        while (id != null) {
            for (Dialog<Formula, Consequence> dialog : dialogs.values()) {
                if (dialog.cast().firstEntry().getValue().who().equals(id)) {
                    return dialog;
                }
            }
            final Blueprint kind = definitions.blueprints().get(id);
            id = kind == null ? null : kind.parent();
        }
        return null;
    }

    /**
     * What players are told when they can't pick a reply, or about what makes one easier or harder.
     *
     * @return The IDs of the messages.
     */
    public Set<String> messages() {
        final Set<String> out = new TreeSet<>();
        for (Dialog<Formula, Consequence> dialog : dialogs.values()) {
            for (Dialog.Reply<Formula, Consequence> reply : dialog.replies().values()) {
                out.addAll(messages(reply));
            }
        }
        scripts.values().forEach(script -> out.addAll(script.says()));
        return out;
    }

    /**
     * What players are told about whether they can pick a reply, and about what makes it easier or
     * harder.
     *
     * @param reply The reply.
     * @return The IDs of the messages.
     */
    public static List<String> messages(@NonNull Dialog.Reply<Formula, Consequence> reply) {
        final Dialog.Trial<Formula> trial = reply.trial();
        return Stream.of(
                        reply.needs(),
                        trial == null ? List.<Dialog.Need<Formula>>of() : trial.helps(),
                        trial == null ? List.<Dialog.Need<Formula>>of() : trial.hurts())
                .flatMap(List::stream)
                .map(Dialog.Need::say)
                .toList();
    }
}
