package com.ikalagaming.rpg.check;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogChecker;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.talk.Bark;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.TalkReader;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.rpg.talk.Talks;
import com.ikalagaming.rpg.talk.Topic;
import com.ikalagaming.rpg.talk.Watch;
import com.ikalagaming.textcommand.Line;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Checks conversations and quests, and what each language has for them. */
final class TalkChecker {

    /** Who takes part in whatever is said to someone. */
    private static final Set<String> BOTH = Set.of(Manners.SPEAKER, Manners.LISTENER);

    /** The packs. */
    private final LoadedPacks packs;

    /** What people talk about. */
    private final Talks talks;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Checks how conversations go. */
    private final DialogChecker<Formula, Consequence> checker;

    TalkChecker(@NonNull LoadedPacks packs, @NonNull Problems problems) {
        this.packs = packs;
        this.problems = problems;
        talks = packs.talks();
        checker = new DialogChecker<>(talks.dialogs(), TalkReader.told(talks.files(), problems));
    }

    /**
     * Check all of it.
     *
     * @param languages The languages packs have words in, or null for those without a grammar.
     */
    void check(@NonNull Map<String, PackLanguage> languages) {
        checker.check(entrances());
        checkTwice();
        checkSteps();
        languages.forEach(this::checkWords);
    }

    /** The lines people start with because of what they see. */
    private Set<String> entrances() {
        final Set<String> out = new HashSet<>();
        for (Watch watch : talks.watches().values()) {
            final Dialog<Formula, Consequence> dialog = talks.of(watch.by(), packs.definitions());
            if (dialog != null) {
                out.add(dialog.id() + Dialog.INTO + watch.go());
            }
        }
        return out;
    }

    /** Check that nobody has two conversations of their own, since only one would be used. */
    private void checkTwice() {
        final Map<String, String> with = new HashMap<>();
        talks.dialogs()
                .forEach(
                        (id, dialog) -> {
                            final String who = dialog.cast().firstEntry().getValue().who();
                            final String other = with.putIfAbsent(who, id);
                            if (other != null) {
                                problems.add(
                                        talks.files().get(id),
                                        "cast." + dialog.partner(),
                                        ProblemKind.DIALOG_TWICE,
                                        other,
                                        who);
                            }
                        });
    }

    /** Check that something gets quests to each of their steps. */
    private void checkSteps() {
        final Set<String> set = new HashSet<>();
        for (Dialog<Formula, Consequence> dialog : talks.dialogs().values()) {
            final List<Consequence> all = new ArrayList<>();
            dialog.lines().values().forEach(line -> all.addAll(line.effects()));
            dialog.replies().values().forEach(reply -> all.addAll(reply.effects()));
            for (Consequence one : all) {
                if (one instanceof Consequence.SetQuest quest) {
                    set.add(quest.quest() + "!" + quest.state());
                }
            }
        }
        for (Quest quest : talks.quests().values()) {
            final List<String> needed = new ArrayList<>(List.of(Quest.ACCEPTED));
            needed.addAll(quest.steps());
            needed.add(Quest.COMPLETED);
            for (String state : needed) {
                if (!set.contains(quest.id() + "!" + state)) {
                    problems.add(quest.file(), "", ProblemKind.QUEST_UNSET, state);
                }
            }
        }
    }

    private void checkWords(@NonNull String code, PackLanguage language) {
        final boolean isSource = PackLanguage.SOURCE.equals(code);
        final TalkWords words = TalkWords.read(packs, code, problems);
        final Predicate<String> isFact = TalkFacts.known(packs);
        final Map<String, PackFile> files = new HashMap<>(words.files());
        words.files()
                .forEach(
                        (id, file) -> {
                            if (!talks.dialogs().containsKey(id)) {
                                problems.add(
                                        file,
                                        "",
                                        ProblemKind.TALK_UNUSED,
                                        id,
                                        References.suggestion(id, talks.dialogs().keySet()));
                            }
                        });
        talks.dialogs()
                .forEach(
                        (id, dialog) -> {
                            files.computeIfAbsent(
                                    id, missing -> wordsFile(code, TalkReader.DIALOGS_FOLDER, id));
                            final Map<String, Words> own =
                                    words.dialogs().getOrDefault(id, Map.of());
                            checker.checkWords(
                                    id,
                                    own,
                                    name -> words.find(talks, id, name),
                                    isSource,
                                    isFact,
                                    TalkReader.told(files, problems));
                            if (language != null) {
                                checkHoles(files.get(id), dialog, own, language);
                            }
                        });
        checkPools(code, words, isFact, language);
        checkBarks(code, words, isFact, language);
        checkQuests(code, isSource);
        if (isSource && language != null) {
            checkIntroduced(code, language);
        }
    }

    /** Check that those whom quests introduce have a name to be known by. */
    private void checkIntroduced(@NonNull String code, @NonNull PackLanguage language) {
        final Narration narration = new Narration(packs, List.of(language));
        for (Quest quest : talks.quests().values()) {
            for (String who : quest.introduces()) {
                if (!narration.hasProperName(who)) {
                    problems.add(
                            quest.file(), "introduces", ProblemKind.INTRODUCED_NAMELESS, who, code);
                }
            }
        }
    }

    /** Check what many lines share, and people's own versions of it. */
    private void checkPools(
            @NonNull String code,
            @NonNull TalkWords words,
            @NonNull Predicate<String> isFact,
            PackLanguage language) {
        final Collection<String> names = words.pools().names();
        for (TalkWords.Entry entry : words.entries()) {
            if (entry.pools().stream().noneMatch(names::contains)) {
                unknownPool(entry.file(), entry.name(), entry.name(), names);
            }
            checkPool(entry.file(), entry.name(), entry.words(), entry.isWhole(), BOTH, isFact);
            if (language != null) {
                checkHoles(entry.file(), entry.words(), BOTH, language);
            }
        }
        for (Topic topic : talks.topics().values()) {
            final Words about = words.pools().find(topic.id(), List.of());
            if (about == null || about.pick() == null) {
                final String name = PackIds.nameOf(topic.id());
                problems.add(topic.file(), name, ProblemKind.TOPIC_NAMELESS, name, code);
            }
        }
        if (!PackLanguage.SOURCE.equals(code)) {
            return;
        }
        for (Dialog<Formula, Consequence> dialog : talks.dialogs().values()) {
            final PackFile file = talks.files().get(dialog.id());
            dialog.lines()
                    .forEach(
                            (name, line) -> {
                                if (line.from().equals(dialog.id())
                                        && line.pool() != null
                                        && !names.contains(line.pool())) {
                                    unknownPool(
                                            file, "lines." + name + ".pool", line.pool(), names);
                                }
                            });
            dialog.replies()
                    .forEach(
                            (name, reply) -> {
                                if (reply.from().equals(dialog.id())
                                        && reply.pool() != null
                                        && !names.contains(reply.pool())) {
                                    unknownPool(
                                            file, "replies." + name + ".pool", reply.pool(), names);
                                }
                            });
        }
    }

    private void unknownPool(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String name,
            @NonNull Collection<String> there) {
        problems.add(
                file,
                field,
                ProblemKind.TALK_POOL_UNKNOWN,
                name,
                References.suggestion(name, there));
    }

    private void checkPool(
            @NonNull PackFile file,
            @NonNull String name,
            @NonNull Words words,
            boolean isWhole,
            @NonNull Set<String> roles,
            @NonNull Predicate<String> isFact) {
        DialogChecker.checkPool(
                name, name, words, isWhole, roles, isFact, TalkWords.told(file, problems));
    }

    /** Check what people say without being spoken to. */
    private void checkBarks(
            @NonNull String code,
            @NonNull TalkWords words,
            @NonNull Predicate<String> isFact,
            PackLanguage language) {
        words.barks()
                .forEach(
                        (id, said) -> {
                            final int slash = id.lastIndexOf('/');
                            final PackFile file = words.barkFiles().get(id.substring(0, slash));
                            final String name = id.substring(slash + 1);
                            final Bark bark = talks.barks().get(id);
                            if (bark == null) {
                                problems.add(
                                        file,
                                        name,
                                        ProblemKind.TALK_UNUSED,
                                        id,
                                        References.suggestion(id, talks.barks().keySet()));
                                return;
                            }
                            final Set<String> roles = new HashSet<>(bark.with().keySet());
                            roles.add(Manners.SPEAKER);
                            if (bark.isSeen()) {
                                roles.add(Bark.PATIENT);
                            }
                            checkPool(file, name, said, true, roles, isFact);
                            if (language != null) {
                                checkHoles(file, said, roles, language);
                            }
                        });
        if (PackLanguage.SOURCE.equals(code)) {
            for (Bark bark : talks.barks().values()) {
                if (!words.barks().containsKey(bark.id())) {
                    final String name = bark.id().substring(bark.id().lastIndexOf('/') + 1);
                    problems.add(bark.file(), name, ProblemKind.BARK_WORDLESS, bark.id(), code);
                }
            }
        }
    }

    private void checkHoles(
            @NonNull PackFile file,
            @NonNull Dialog<Formula, Consequence> dialog,
            @NonNull Map<String, Words> words,
            @NonNull PackLanguage language) {
        final Set<String> values = new HashSet<>(dialog.cast().keySet());
        values.add(Dialog.ACTOR);
        values.addAll(BOTH);
        words.values().forEach(one -> checkHoles(file, one, values, language));
    }

    private void checkHoles(
            @NonNull PackFile file,
            @NonNull Words one,
            @NonNull Set<String> values,
            @NonNull PackLanguage language) {
        for (Words.Way way : one.ways()) {
            for (Words.Said said : way.said()) {
                language.getWording()
                        .check(new Line(List.of(), said.text()), values, null)
                        .forEach(
                                wrong ->
                                        problems.add(
                                                file, way.field(), ProblemKind.LINE_HOLE, wrong));
            }
        }
    }

    /**
     * The file that words belong in, whether there is one or not.
     *
     * @param code The language.
     * @param folder The kind of file.
     * @param id The ID of what the words are for.
     * @return The file.
     */
    private PackFile wordsFile(@NonNull String code, @NonNull String folder, @NonNull String id) {
        final var pack = packs.packs().pack(PackIds.packOf(id)).orElseThrow();
        return pack.file(
                pack.folder()
                        .resolve(PackLanguage.path(code, folder))
                        .resolve(PackIds.nameOf(id) + PackYaml.EXTENSION));
    }

    private void checkQuests(@NonNull String code, boolean isComplete) {
        final Map<String, PackFile> files =
                PackFiles.list(
                        packs.packs(), PackLanguage.path(code, TalkReader.QUESTS_FOLDER), problems);
        files.forEach(
                (id, file) -> {
                    if (!talks.quests().containsKey(id)) {
                        problems.add(
                                file,
                                "",
                                ProblemKind.TALK_UNUSED,
                                id,
                                References.suggestion(id, talks.quests().keySet()));
                    }
                });
        for (Quest quest : talks.quests().values()) {
            final PackFile file = files.get(quest.id());
            final PackFile named =
                    file == null ? wordsFile(code, TalkReader.QUESTS_FOLDER, quest.id()) : file;
            final Map<String, Object> texts =
                    file == null ? Map.of() : PackYaml.read(file, problems).orElse(Map.of());
            final List<String> known = new ArrayList<>(quest.states());
            known.remove(Quest.UNKNOWN);
            known.addFirst(Quest.NAME);
            if (quest.botched() == null) {
                known.remove(Quest.BOTCHED);
            }
            for (Map.Entry<String, Object> text : texts.entrySet()) {
                if (!known.contains(text.getKey())) {
                    problems.add(
                            named,
                            text.getKey(),
                            ProblemKind.FIELD_UNKNOWN,
                            String.join(", ", known));
                } else if (!(text.getValue() instanceof String)) {
                    problems.add(named, text.getKey(), ProblemKind.LINE_BAD);
                }
            }
            known.removeAll(texts.keySet());
            if (isComplete && !known.isEmpty()) {
                problems.add(named, "", ProblemKind.QUEST_WORDS_MISSING, String.join(", ", known));
            }
        }
    }
}
