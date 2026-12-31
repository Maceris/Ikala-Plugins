package com.ikalagaming.rpg.talk;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.Told;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What people say in one language.
 *
 * @param files The file with the words of each conversation, by its ID.
 * @param dialogs The words in those files, by what they are for.
 */
public record TalkWords(
        @NonNull SortedMap<String, PackFile> files,
        @NonNull Map<String, Map<String, Words>> dialogs) {

    /** Makes the maps unchangeable. */
    public TalkWords {
        files = Collections.unmodifiableSortedMap(new TreeMap<>(files));
        dialogs = Map.copyOf(dialogs);
    }

    /**
     * Read the words of a language.
     *
     * @param packs The packs.
     * @param code The language.
     * @param problems Told about whatever is wrong.
     * @return What is good.
     */
    public static TalkWords read(
            @NonNull PackSet packs, @NonNull String code, @NonNull Problems problems) {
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
        return new TalkWords(files, dialogs);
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
