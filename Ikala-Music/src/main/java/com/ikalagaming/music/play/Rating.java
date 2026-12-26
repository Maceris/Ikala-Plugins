package com.ikalagaming.music.play;

import com.ikalagaming.music.compose.Decision;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** How well a change of genre worked, as judged by ear. */
public enum Rating {
    /** It sounded planned. */
    SEAMLESS,
    /** It was noticeable but pleasant. */
    FINE,
    /** It sounded wrong. */
    FORCED;

    /** The file ratings are added to. */
    public static final String FILE = "ratings.csv";

    /** The file's first line. */
    private static final String HEADER = "time,change,way,energy,tension,seed,rating";

    /** How composers report a change of genre starting. */
    private static final String CHANGE = "Genre";

    /** What the reason starts with when a change starts, before the way. */
    private static final String BY = "by ";

    /**
     * The latest change of genre.
     *
     * @param view What the music is doing.
     * @return The decision that started it, or empty if there wasn't one lately.
     */
    public static Optional<Decision> lastChange(@NonNull MusicView view) {
        return view.decisions().stream()
                .filter(made -> CHANGE.equals(made.what()) && made.why().startsWith(BY))
                .findFirst();
    }

    /**
     * Add this rating of the latest change to a folder's ratings.
     *
     * @param folder The folder, made if missing.
     * @param view What the music is doing.
     * @return What was rated, or empty if there was no change to rate.
     * @throws IOException If it can't be written.
     */
    public Optional<Decision> save(@NonNull Path folder, @NonNull MusicView view)
            throws IOException {
        final Optional<Decision> change = lastChange(view);
        if (change.isEmpty()) {
            return change;
        }
        final Path file = folder.resolve(FILE);
        Files.createDirectories(folder);
        if (Files.notExists(file)) {
            Files.write(file, List.of(HEADER));
        }
        final String line =
                String.format(
                        Locale.ROOT,
                        "%s,%s,%s,%.1f,%.1f,%d,%s",
                        LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS),
                        change.get().chosen(),
                        change.get().why().substring(BY.length()),
                        view.target().energy(),
                        view.target().tension(),
                        view.seed(),
                        name().toLowerCase(Locale.ROOT));
        Files.write(file, List.of(line), StandardOpenOption.APPEND);
        return change;
    }
}
