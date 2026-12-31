package com.ikalagaming.rpg.talk;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.Pools;
import com.ikalagaming.dialog.Told;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Sayings;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What people say in one language.
 *
 * @param files The file with the words of each conversation, by its ID.
 * @param dialogs The words in those files, by what they are for.
 * @param pools The words that many lines share, and everyone's own versions of them.
 * @param entries What files say about pools.
 * @param barkFiles The files with what people say without being spoken to, by their IDs.
 * @param barks The words in those, by the ID of the {@link Bark}.
 */
public record TalkWords(
        @NonNull SortedMap<String, PackFile> files,
        @NonNull Map<String, Map<String, Words>> dialogs,
        @NonNull Pools pools,
        @NonNull List<Entry> entries,
        @NonNull SortedMap<String, PackFile> barkFiles,
        @NonNull SortedMap<String, Words> barks) {

    /** The folder with pools that anyone can use. */
    public static final String POOLS_FOLDER = "pools";

    /** The folder with people's own versions of them. */
    public static final String VOICES_FOLDER = "voices";

    /** Makes the maps unchangeable. */
    public TalkWords {
        files = Collections.unmodifiableSortedMap(new TreeMap<>(files));
        dialogs = Map.copyOf(dialogs);
        entries = List.copyOf(entries);
        barkFiles = Collections.unmodifiableSortedMap(new TreeMap<>(barkFiles));
        barks = Collections.unmodifiableSortedMap(new TreeMap<>(barks));
    }

    /**
     * What a file says about a pool.
     *
     * @param file The file.
     * @param name What it calls the pool.
     * @param pools The IDs of the pools it means.
     * @param words The words.
     * @param isWhole Whether they take the place of others instead of joining them.
     * @param isVoice Whether they are only someone's own.
     */
    public record Entry(
            @NonNull PackFile file,
            @NonNull String name,
            @NonNull List<String> pools,
            @NonNull Words words,
            boolean isWhole,
            boolean isVoice) {
        /** Makes the list unchangeable. */
        public Entry {
            pools = List.copyOf(pools);
        }
    }

    /**
     * The ways to say something.
     *
     * @param from Where they are from. What was said from there before is said again last, whoever
     *     says it.
     * @param ways The ways, none if it isn't said aloud.
     */
    public record Said(@NonNull String from, @NonNull List<Words.Way> ways) {
        /** Makes the list unchangeable. */
        public Said {
            ways = List.copyOf(ways);
        }
    }

    /**
     * Read the words of a language.
     *
     * @param loaded The packs.
     * @param code The language.
     * @param problems Told about whatever is wrong.
     * @return What is good.
     */
    public static TalkWords read(
            @NonNull LoadedPacks loaded, @NonNull String code, @NonNull Problems problems) {
        final PackSet packs = loaded.packs();
        final SortedMap<String, PackFile> files =
                PackFiles.list(packs, PackLanguage.path(code, TalkReader.DIALOGS_FOLDER), problems);
        final Told told = TalkReader.told(files, problems);
        final Map<String, Map<String, Words>> dialogs = new TreeMap<>();
        files.forEach(
                (id, file) -> {
                    final Map<String, Object> raw = PackYaml.read(file, problems).orElse(Map.of());
                    final Schema.Values values =
                            PackYaml.values(file, "", raw, Words.schema(raw.keySet()), problems);
                    if (!values.errors().isEmpty()) {
                        return;
                    }
                    final Map<String, Object> given = fields(values.given());
                    final Map<String, Words> all = new LinkedHashMap<>();
                    given.forEach(
                            (name, words) -> all.put(name, Words.read(id, name, words, told)));
                    dialogs.put(id, Collections.unmodifiableMap(all));
                });
        final Pools pools = new Pools();
        final List<Entry> entries = new ArrayList<>();
        for (PackFile file : inOrder(packs, code, POOLS_FOLDER, problems).values()) {
            readPools(
                    file,
                    problems,
                    (name, words, isAdded) -> {
                        final String pool = PackIds.within(file.pack(), name);
                        pools.share(pool, words, isAdded);
                        entries.add(new Entry(file, name, List.of(pool), words, !isAdded, false));
                    });
        }
        inOrder(packs, code, VOICES_FOLDER, problems)
                .forEach((id, file) -> readVoice(loaded, id, file, problems, pools, entries));
        final SortedMap<String, PackFile> barkFiles =
                PackFiles.list(packs, PackLanguage.path(code, TalkReader.BARKS_FOLDER), problems);
        final SortedMap<String, Words> barks = new TreeMap<>();
        barkFiles.forEach(
                (id, file) ->
                        readPools(
                                file,
                                problems,
                                (name, words, isAdded) -> barks.put(id + "/" + name, words)));
        return new TalkWords(files, dialogs, pools, entries, barkFiles, barks);
    }

    /** Gets what a file says about a pool. */
    @FunctionalInterface
    private interface PoolTaker {
        void take(@NonNull String name, @NonNull Words words, boolean isAdded);
    }

    /** The files of a kind by ID, those of packs that load later last. */
    private static SequencedMap<String, PackFile> inOrder(
            @NonNull PackSet packs,
            @NonNull String code,
            @NonNull String folder,
            @NonNull Problems problems) {
        final SortedMap<String, PackFile> files =
                PackFiles.list(packs, PackLanguage.path(code, folder), problems);
        final SequencedMap<String, PackFile> out = new LinkedHashMap<>();
        for (PackManifest pack : packs.packs()) {
            files.forEach(
                    (id, file) -> {
                        if (file.pack().equals(pack.id())) {
                            out.put(id, file);
                        }
                    });
        }
        return out;
    }

    private static void readPools(
            @NonNull PackFile file, @NonNull Problems problems, @NonNull PoolTaker taker) {
        final Map<String, Object> raw = PackYaml.read(file, problems).orElse(Map.of());
        final Schema.Values values =
                PackYaml.values(file, "", raw, Words.poolSchema(raw.keySet()), problems);
        if (values.errors().isEmpty()) {
            fields(values.given())
                    .forEach(
                            (name, given) ->
                                    taker.take(
                                            name,
                                            Words.read("", name, given, told(file, problems)),
                                            Words.isAdded(given)));
        }
    }

    /**
     * Notes what is wrong with the words in one file.
     *
     * @param file The file.
     * @param problems Told about it.
     * @return What to tell.
     */
    public static Told told(@NonNull PackFile file, @NonNull Problems problems) {
        return (id, field, isError, message) ->
                problems.add(
                        file,
                        field,
                        isError ? ProblemKind.DIALOG_BAD : ProblemKind.DIALOG_ODD,
                        message);
    }

    /** Read someone's own versions of pools, in a file that is called like them. */
    private static void readVoice(
            @NonNull LoadedPacks loaded,
            @NonNull String id,
            @NonNull PackFile file,
            @NonNull Problems problems,
            @NonNull Pools pools,
            @NonNull List<Entry> entries) {
        final Set<String> kinds = loaded.definitions().blueprints().keySet();
        final List<String> who =
                kinds.contains(id)
                        ? List.of(id)
                        : Sayings.meant(loaded, file.pack(), PackIds.nameOf(id), kinds);
        if (who.isEmpty()) {
            final String name = PackIds.nameOf(id);
            problems.add(
                    file, "", ProblemKind.VOICE_NOBODY, name, References.suggestion(id, kinds));
        }
        readPools(
                file,
                problems,
                (name, words, isAdded) -> {
                    final List<String> meant =
                            PackIds.hasPack(name)
                                    ? List.of(name)
                                    : Sayings.meant(loaded, file.pack(), name, pools.names());
                    meant.forEach(
                            pool -> who.forEach(one -> pools.voice(one, pool, words, isAdded)));
                    entries.add(new Entry(file, name, meant, words, !isAdded, true));
                });
    }

    /**
     * What someone and what they build on are called, for finding their voice.
     *
     * @param packs The packs.
     * @param who The ID of their blueprint, or null if nobody knows.
     * @return The IDs, the closest first.
     */
    public static List<String> kinds(@NonNull LoadedPacks packs, String who) {
        final List<String> out = new ArrayList<>();
        Blueprint now = who == null ? null : packs.definitions().blueprints().get(who);
        while (now != null) {
            out.add(now.id());
            now = now.parent() == null ? null : packs.definitions().blueprints().get(now.parent());
        }
        return out;
    }

    /**
     * The ways to say a line or a reply. What a dialog says itself counts more than its pool, and
     * both count more than what it has from its parent.
     *
     * @param talks The conversations.
     * @param dialog The ID of the conversation.
     * @param name What was said, as an {@link DialogRunner.Offer} has it.
     * @param who Who says it, and what they build on.
     * @return The ways, or null if this language has none.
     */
    public Said said(
            @NonNull Talks talks,
            @NonNull String dialog,
            @NonNull String name,
            @NonNull List<String> who) {
        if (DialogRunner.found(name) != null) {
            return pool(DialogRunner.found(name), who);
        }
        String id = dialog;
        while (id != null) {
            final Words found = dialogs.getOrDefault(id, Map.of()).get(name);
            if (found != null && !found.ways().isEmpty()) {
                return new Said(id + Dialog.INTO + name, found.ways());
            }
            final Dialog<Formula, Consequence> now = talks.dialogs().get(id);
            final String pool = now == null ? null : ownPool(now, name);
            if (pool != null) {
                return pool(pool, who);
            }
            if (found != null) {
                return new Said(id, List.of());
            }
            id = now == null ? null : now.parent();
        }
        return null;
    }

    private Said pool(@NonNull String pool, @NonNull List<String> who) {
        final Words out = pools.find(pool, who);
        return out == null ? null : new Said(pool, out.ways());
    }

    private static String ownPool(
            @NonNull Dialog<Formula, Consequence> dialog, @NonNull String name) {
        final Dialog.Line<Formula, Consequence> line = dialog.lines().get(name);
        if (line != null) {
            return line.from().equals(dialog.id()) ? line.pool() : null;
        }
        final Dialog.Reply<Formula, Consequence> reply = dialog.replies().get(name);
        return reply != null && reply.from().equals(dialog.id()) ? reply.pool() : null;
    }

    /**
     * Read what players read about quests in a language.
     *
     * @param packs The packs.
     * @param code The language.
     * @param problems Told about whatever is wrong.
     * @return The texts of each quest by its states, and by {@link Quest#NAME} what it is called.
     */
    public static Map<String, Map<String, String>> quests(
            @NonNull PackSet packs, @NonNull String code, @NonNull Problems problems) {
        final Map<String, Map<String, String>> out = new HashMap<>();
        PackFiles.list(packs, PackLanguage.path(code, TalkReader.QUESTS_FOLDER), problems)
                .forEach(
                        (id, file) -> {
                            final Map<String, String> texts = new HashMap<>();
                            PackYaml.read(file, problems)
                                    .orElse(Map.of())
                                    .forEach((name, text) -> texts.put(name, String.valueOf(text)));
                            out.put(id, texts);
                        });
        return out;
    }

    /**
     * The words of a line or a reply, which are the conversation's own or else those its nearest
     * parent has.
     *
     * @param talks The conversations.
     * @param dialog The ID of the conversation.
     * @param name What they are for.
     * @return The words, or null if there are none.
     */
    public Words find(@NonNull Talks talks, @NonNull String dialog, @NonNull String name) {
        if (DialogRunner.found(name) != null) {
            return pools.find(DialogRunner.found(name), List.of());
        }
        String id = dialog;
        while (id != null) {
            final Words found = dialogs.getOrDefault(id, Map.of()).get(name);
            if (found != null) {
                return found;
            }
            final Dialog<Formula, Consequence> now = talks.dialogs().get(id);
            id = now == null ? null : now.parent();
        }
        return null;
    }
}
