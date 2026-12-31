package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.editor.EffectKind;
import com.ikalagaming.dialog.editor.Maker;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.edit.Draft;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Sayings;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.talk.Owner;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.TalkReader;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Makes what conversations name and other files have: quests, memories and messages. */
final class Makers {

    /** What a message can say, in its file. */
    static final String LINES = "lines";

    /** What the names of new things have to look like. */
    private static final String NAME_FORMAT = "[a-z][a-z0-9_]*";

    private final LoadedPacks packs;

    /**
     * Get ready to make things.
     *
     * @param packs The packs.
     */
    Makers(@NonNull LoadedPacks packs) {
        this.packs = packs;
    }

    /**
     * What makes something new to pick from.
     *
     * @param what What for.
     * @return It, or null if there is no way to.
     */
    Maker of(@NonNull String what) {
        return switch (what) {
            case Things.QUEST_STATES ->
                    new Maker(
                            "New quest",
                            List.of(
                                    typed("Name in files", ""),
                                    typed("Title", ""),
                                    typed("When it is mentioned", ""),
                                    typed("When it is accepted", ""),
                                    typed("When it is completed", "")),
                            this::quest);
            case Things.MEMORIES ->
                    new Maker(
                            "New memory",
                            List.of(
                                    typed("Name in files", ""),
                                    new EffectKind.Part(
                                            "Who remembers", Things.OWNERS, Owner.CHARACTER.key())),
                            this::memory);
            case Project.MESSAGES ->
                    new Maker(
                            "New message",
                            List.of(typed("Name in files", ""), typed("Text", "{Who} ")),
                            this::message);
            default -> null;
        };
    }

    private static EffectKind.Part typed(String label, String usual) {
        return new EffectKind.Part(label, null, usual);
    }

    /** A file of the pack a conversation is in. */
    private Path file(String dialog, String name) {
        return packs.packs().pack(PackIds.packOf(dialog)).orElseThrow().folder().resolve(name);
    }

    private static void check(String name, Map<String, Object> there) {
        if (!name.matches(NAME_FORMAT)) {
            throw new IllegalArgumentException(
                    "A name in files has only small letters, digits and _, such as lost_ring");
        }
        if (there.containsKey(name)) {
            throw new IllegalArgumentException("There is a " + name + " already");
        }
    }

    private String quest(Draft draft, String dialog, String language, List<String> values) {
        final String name = values.getFirst();
        check(name, Map.of());
        final String path = TalkReader.QUESTS_FOLDER + "/" + name + ".yml";
        final Map<String, Object> quest = draft.open(file(dialog, path), 0);
        if (!quest.isEmpty()) {
            throw new IllegalArgumentException("There is a quest " + name + " already");
        }
        quest.put(TalkReader.KEY_OF, Owner.PARTY.key());
        final Dialog<?, ?> now = packs.talks().dialogs().get(dialog);
        if (now != null) {
            quest.put(TalkReader.KEY_GIVER, now.cast().firstEntry().getValue().who());
        }
        final Map<String, Object> texts =
                draft.open(file(dialog, PackLanguage.path(language, path)), 0);
        texts.put(Quest.NAME, values.get(1));
        texts.put(Quest.MENTIONED, values.get(2));
        texts.put(Quest.ACCEPTED, values.get(3));
        texts.put(Quest.COMPLETED, values.get(4));
        return name + State.SEPARATOR + Quest.MENTIONED;
    }

    private String memory(Draft draft, String dialog, String language, List<String> values) {
        final String name = values.getFirst();
        final Map<String, Object> all = draft.open(file(dialog, TalkReader.MEMORY_FILE), 0);
        check(name, all);
        all.put(name, new LinkedHashMap<>(Map.of(TalkReader.KEY_OF, values.get(1))));
        return name;
    }

    private String message(Draft draft, String dialog, String language, List<String> values) {
        final String name = values.getFirst();
        final Map<String, Object> all =
                draft.open(file(dialog, PackLanguage.path(language, Sayings.MESSAGES_FILE)), 1);
        check(name, all);
        all.put(name, new LinkedHashMap<>(Map.of(LINES, List.of(values.get(1)))));
        return name;
    }
}
