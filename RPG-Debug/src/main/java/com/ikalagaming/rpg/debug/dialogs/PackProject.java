package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.EffectKind;
import com.ikalagaming.dialog.editor.Maker;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.Question;
import com.ikalagaming.dialog.editor.play.Rehearsal;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.ScriptReader;
import com.ikalagaming.rpg.talk.TalkReader;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.rpg.talk.Watch;

import lombok.Getter;
import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The conversations of some packs, as they were when those were read. */
final class PackProject implements Project<Formula, Consequence> {

    private static final String EXTENSION = ".yml";

    /** What a file is called that is a conversation's or has its words. */
    private static final Pattern DIALOG_FILE =
            Pattern.compile(
                    "([^/]+)/(?:"
                            + PackLanguage.FOLDER
                            + "/[^/]+/)?"
                            + TalkReader.DIALOGS_FOLDER
                            + "/(.+)\\"
                            + EXTENSION);

    /** The packs. */
    @Getter private final LoadedPacks packs;

    private final List<com.ikalagaming.dialog.editor.Problem> problems;
    private final List<String> languages;
    private final List<Path> others;

    /** The words in each language, read when somebody asks for them. */
    private final Map<String, TalkWords> words = new HashMap<>();

    /** What there is to pick from, by what for and for which conversation. */
    private final Map<List<String>, List<Choice>> choices = new HashMap<>();

    /** What conditions can ask, by conversation. */
    private final Map<String, List<Question>> questions = new HashMap<>();

    private final Wordings wordings;
    private final Things things;
    private final Makers makers;

    /**
     * Take what was read.
     *
     * @param packs The packs.
     * @param problems What is wrong with them.
     */
    PackProject(@NonNull LoadedPacks packs, @NonNull List<Problem> problems) {
        this.packs = packs;
        this.problems =
                problems.stream()
                        .distinct()
                        .map(PackProject::told)
                        .sorted(Comparator.comparing(one -> !one.isError()))
                        .toList();
        languages = findLanguages();
        others = findOthers();
        wordings = new Wordings(packs, narration(PackLanguage.SOURCE));
        things = new Things(packs, wordings, words(PackLanguage.SOURCE));
        makers = new Makers(packs);
    }

    private static com.ikalagaming.dialog.editor.Problem told(Problem problem) {
        final Matcher file = DIALOG_FILE.matcher(problem.file());
        return new com.ikalagaming.dialog.editor.Problem(
                file.matches() ? file.group(1) + PackIds.SEPARATOR + file.group(2) : null,
                problem.file(),
                problem.field(),
                problem.isError(),
                problem.message());
    }

    private List<String> findLanguages() {
        final TreeSet<String> found = new TreeSet<>();
        for (PackManifest pack : packs.packs().packs()) {
            final Path folder = pack.folder().resolve(PackLanguage.FOLDER);
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> all = Files.list(folder)) {
                all.filter(Files::isDirectory)
                        .forEach(one -> found.add(one.getFileName().toString()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        found.remove(PackLanguage.SOURCE);
        final List<String> out = new ArrayList<>(List.of(PackLanguage.SOURCE));
        out.addAll(found);
        return List.copyOf(out);
    }

    /**
     * What tells things in a language, and in the one that has everything where that has no words.
     *
     * @param language The language.
     * @return It.
     */
    Narration narration(@NonNull String language) {
        return new Narration(
                packs,
                Stream.of(language, PackLanguage.SOURCE)
                        .distinct()
                        .map(code -> PackLanguage.read(packs, code, new Problems()).orElse(null))
                        .filter(Objects::nonNull)
                        .toList());
    }

    private TalkWords words(String language) {
        return words.computeIfAbsent(language, code -> TalkWords.read(packs, code, new Problems()));
    }

    /**
     * What says conditions and effects in words.
     *
     * @return It.
     */
    Wordings wordings() {
        return wordings;
    }

    @Override
    public SortedMap<String, Dialog<Formula, Consequence>> dialogs() {
        return packs.talks().dialogs();
    }

    @Override
    public List<String> places() {
        final List<String> out =
                new ArrayList<>(packs.packs().packs().stream().map(PackManifest::id).toList());
        // A pack comes after those it needs, and new conversations usually are the campaign's
        return out.reversed();
    }

    /** What most others have, since that is what everybody shares. */
    @Override
    public String usualParent(@NonNull String dialog) {
        return dialogs().values().stream()
                .map(Dialog::parent)
                .filter(Objects::nonNull)
                .filter(parent -> !parent.equals(dialog))
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet()
                .stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    @Override
    public List<String> languages() {
        return languages;
    }

    @Override
    public Path logic(@NonNull String dialog) {
        final PackFile file = packs.talks().files().get(dialog);
        return file == null ? file(dialog, TalkReader.DIALOGS_FOLDER) : file.path();
    }

    @Override
    public Path words(@NonNull String dialog, @NonNull String language) {
        final PackFile file = words(language).files().get(dialog);
        return file == null
                ? file(dialog, PackLanguage.path(language, TalkReader.DIALOGS_FOLDER))
                : file.path();
    }

    @Override
    public List<Path> others() {
        return others;
    }

    /** Everything there is besides pictures. Folders change when something is added to them. */
    private List<Path> findOthers() {
        final List<Path> out = new ArrayList<>();
        for (PackManifest pack : packs.packs().packs()) {
            try (Stream<Path> all = Files.walk(pack.folder())) {
                all.filter(
                                one ->
                                        Files.isDirectory(one)
                                                || one.toString().endsWith(EXTENSION)
                                                || one.toString().endsWith(ScriptReader.EXTENSION))
                        .forEach(out::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return List.copyOf(out);
    }

    private Path file(String dialog, String folder) {
        return packs.packs()
                .pack(PackIds.packOf(dialog))
                .orElseThrow(() -> new IllegalArgumentException("No pack for " + dialog))
                .folder()
                .resolve(folder)
                .resolve(PackIds.nameOf(dialog) + EXTENSION);
    }

    @Override
    public Words find(@NonNull String dialog, @NonNull String name, @NonNull String language) {
        return words(language).dialogs().getOrDefault(dialog, Map.of()).get(name);
    }

    @Override
    public List<Words.Way> said(
            @NonNull String dialog, @NonNull String name, @NonNull String language) {
        final Dialog<Formula, Consequence> now = dialogs().get(dialog);
        if (now == null) {
            return List.of();
        }
        final Dialog.Line<Formula, Consequence> line = now.lines().get(name);
        final Dialog.Member by =
                DialogRunner.found(name) != null
                        ? now.cast().get(now.partner())
                        : line == null ? null : now.cast().get(now.speaker(line));
        final TalkWords.Said out =
                words(language)
                        .said(
                                packs.talks(),
                                dialog,
                                name,
                                TalkWords.kinds(packs, by == null ? null : by.who()));
        return out == null ? List.of() : out.ways();
    }

    @Override
    public String pick(@NonNull String dialog, @NonNull String name, @NonNull String language) {
        final Words out = words(language).find(packs.talks(), dialog, name);
        return out == null ? null : out.pick();
    }

    @Override
    public List<com.ikalagaming.dialog.editor.Problem> problems() {
        return problems;
    }

    @Override
    public String describe(@NonNull Formula test) {
        return wordings.describe(test);
    }

    @Override
    public String describeEffect(@NonNull Consequence effect) {
        return wordings.describe(effect);
    }

    @Override
    public List<String> results(@NonNull String check) {
        final Skills skills = packs.rules().skills();
        return skills == null
                ? List.of()
                : skills.check().degrees().stream().map(Check.Degree::name).toList();
    }

    @Override
    public List<Choice> choices(@NonNull String what, @NonNull String dialog) {
        return choices.computeIfAbsent(
                List.of(what, dialog), key -> List.copyOf(things.choices(what, dialog)));
    }

    @Override
    public Maker maker(@NonNull String what) {
        return makers.of(what);
    }

    @Override
    public String within(@NonNull String dialog, @NonNull String id) {
        return Things.within(dialog, id);
    }

    @Override
    public List<Use> uses(@NonNull String dialog, @NonNull String line) {
        final List<Use> out = new ArrayList<>();
        for (Watch watch : packs.talks().watches().values()) {
            final Dialog<Formula, Consequence> with =
                    packs.talks().of(watch.by(), packs.definitions());
            if (with != null && with.id().equals(dialog) && watch.go().equals(line)) {
                final String name = watch.id().substring(watch.id().lastIndexOf('/') + 1);
                out.add(new Use(watch.file().path(), List.of(name, TalkReader.KEY_GO)));
            }
        }
        return out;
    }

    @Override
    public List<EffectKind> effects() {
        return Effects.ALL;
    }

    @Override
    public List<Question> questions(@NonNull String dialog) {
        return questions.computeIfAbsent(dialog, things::questions);
    }

    @Override
    public Rehearsal<Formula, Consequence> rehearse(@NonNull String language) {
        return new PackRehearsal(this, language);
    }
}
