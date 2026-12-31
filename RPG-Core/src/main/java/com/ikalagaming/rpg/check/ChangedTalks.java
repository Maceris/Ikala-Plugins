package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.talk.ScriptReader;
import com.ikalagaming.rpg.talk.TalkReader;
import com.ikalagaming.rpg.talk.Talks;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Notices when someone saves a file with something that people say, while a game with it is being
 * played, and reads it.
 *
 * <p>Only conversations and words can change in a game that goes on. Maps, things and rules are
 * what the state of the game is made of, and conversations are about them. So once one of those has
 * changed too, everything waits until the game is loaded again.
 */
public final class ChangedTalks {

    /** The folders and files of a pack that are read again. */
    private static final Set<String> READ =
            Set.of(
                    TalkReader.DIALOGS_FOLDER,
                    TalkReader.QUESTS_FOLDER,
                    TalkReader.BARKS_FOLDER,
                    TalkReader.WATCHES_FOLDER,
                    TalkReader.MEMORY_FILE,
                    TalkReader.TOPICS_FILE,
                    ScriptReader.SCRIPTS_FOLDER,
                    PackLanguage.FOLDER);

    /** The folders with what only players see, and nothing that is said is about. */
    private static final Set<String> IGNORED = Set.of(Looks.FOLDER, Looks.ART_FOLDER);

    /** The ends of the names of files that count. Pictures and what editors leave behind don't. */
    private static final Set<String> ENDS = Set.of(PackYaml.EXTENSION, ScriptReader.EXTENSION);

    private final LoadedPacks packs;
    private final String language;

    /** What the files with maps, things and rules were like when the game began. */
    private final Map<Path, String> rest;

    /** What the files that are read again were like when they were read last. */
    private Map<Path, String> known;

    /** What all of them were like when this looked last. */
    private Map<Path, String> last;

    /** What was wrong with conversations when they were read last, though not enough to stop. */
    private List<Problem> odd;

    /** Whether it was said that something else changed. */
    private boolean isWaiting;

    /**
     * What came of files that changed.
     *
     * @param talks What people talk about now, or null if it stays as it was.
     * @param language The words for it, or null if it stays as it was.
     * @param isRestChanged Whether it stays as it was because maps, things or rules have changed.
     * @param problems What is wrong now. If there are no new conversations, that is why. If there
     *     are, it is only what wasn't wrong before.
     */
    public record Change(
            Talks talks,
            PackLanguage language,
            boolean isRestChanged,
            @NonNull List<Problem> problems) {
        /** Makes the list unchangeable. */
        public Change {
            problems = List.copyOf(problems);
        }
    }

    /**
     * Start with what was just read.
     *
     * @param packs The packs of a game, which aren't changed by this.
     * @param language The code of the language the player reads.
     */
    public ChangedTalks(@NonNull LoadedPacks packs, @NonNull String language) {
        this.packs = packs;
        this.language = language;
        last = stamps();
        rest = split(last, false);
        known = split(last, true);
        odd = findOdd();
    }

    /**
     * Look whether files changed, and read them if so. A file that changed since the last look is
     * left alone until the next one, since someone may still be writing it.
     *
     * @return What came of it, or empty if nothing changed.
     */
    public Optional<Change> look() {
        final Map<Path, String> now = stamps();
        final boolean isSettled = now.equals(last);
        last = now;
        final Map<Path, String> talks = split(now, true);
        if (!isSettled || talks.equals(known)) {
            return Optional.empty();
        }
        if (!split(now, false).equals(rest)) {
            final boolean isNews = !isWaiting;
            isWaiting = true;
            return isNews ? Optional.of(new Change(null, null, true, List.of())) : Optional.empty();
        }
        isWaiting = false;
        known = talks;
        return Optional.of(read());
    }

    private Change read() {
        final Problems problems = new Problems();
        final LoadedPacks fresh = LoadedPacks.read(packs.packs(), problems);
        if (!problems.errors().isEmpty()) {
            return new Change(null, null, false, problems.errors());
        }
        final PackLanguage words = PackLanguage.read(fresh, language, problems).orElse(null);
        if (words == null) {
            return new Change(null, null, false, problems.errors());
        }
        final List<Problem> before = odd;
        odd = findOdd();
        return new Change(
                fresh.talks(),
                words,
                false,
                odd.stream().filter(one -> !before.contains(one)).toList());
    }

    /** What a game can be played with, but whoever is writing wants to know about. */
    private List<Problem> findOdd() {
        final Problems problems = new Problems();
        PackChecker.check(packs.packs(), problems);
        return problems.all().stream().filter(one -> isRead(Path.of(one.file()))).toList();
    }

    private static Map<Path, String> split(@NonNull Map<Path, String> all, boolean isRead) {
        final Map<Path, String> out = new HashMap<>(all);
        out.keySet().removeIf(path -> isRead(path) != isRead);
        return out;
    }

    /** Whether a file is read again, by its path that begins with its pack's ID. */
    private static boolean isRead(@NonNull Path path) {
        return path.getNameCount() > 1 && isIn(path.subpath(1, path.getNameCount()), READ);
    }

    private static boolean isIn(@NonNull Path path, @NonNull Set<String> folders) {
        final int root = PackManifest.rootOf(path);
        return path.getNameCount() > root && folders.contains(path.getName(root).toString());
    }

    private Map<Path, String> stamps() {
        final Map<Path, String> out = new HashMap<>();
        for (PackManifest pack : packs.packs().packs()) {
            final Path name = Path.of(pack.id());
            try {
                Files.walkFileTree(
                        pack.folder(),
                        new SimpleFileVisitor<>() {
                            @Override
                            public FileVisitResult preVisitDirectory(
                                    Path folder, BasicFileAttributes attributes) {
                                return isIn(pack.folder().relativize(folder), IGNORED)
                                        ? FileVisitResult.SKIP_SUBTREE
                                        : FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFile(
                                    Path file, BasicFileAttributes attributes) {
                                final String called = file.getFileName().toString();
                                final Path path = pack.folder().relativize(file);
                                if (!called.startsWith(".")
                                        && ENDS.stream().anyMatch(called::endsWith)) {
                                    out.put(
                                            name.resolve(path),
                                            attributes.lastModifiedTime()
                                                    + " "
                                                    + attributes.size());
                                }
                                return FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFileFailed(Path file, IOException e) {
                                // It was there a moment ago, so the next look tells
                                return FileVisitResult.CONTINUE;
                            }
                        });
            } catch (IOException e) {
                // A folder that is being moved. The next look tells
                out.put(name.resolve(PackManifest.FILE_NAME), e.toString());
            }
        }
        return out;
    }
}
