package com.ikalagaming.music.genre;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tests reading genre files. */
class TestGenreLibrary {
    /** The plugin's own files have no mistakes, and every part's instrument exists. */
    @Test
    void readsItsOwnGenres() {
        final GenreLibrary library = GenreLibrary.load(null);

        assertEquals(List.of(), library.problems());
        assertEquals(17, library.genres().size());
        for (Genre genre : library.genres().values()) {
            for (Part part : genre.parts().values()) {
                assertTrue(library.patches().containsKey(part.patch()), genre.id());
            }
        }
        for (String needed : List.of("crash", "tom", "drum_low")) {
            assertTrue(library.patches().containsKey(needed), needed);
        }
    }

    /** Copied files can be edited, and one with a mistake only loses that genre. */
    @Test
    void readsEditedCopies(@TempDir Path folder) throws IOException {
        final int written = GenreLibrary.copyTo(folder);
        assertEquals(19, written);
        assertEquals(0, GenreLibrary.copyTo(folder), "Edited files must be left alone");

        final Path techno = folder.resolve("techno" + GenreLibrary.GENRE_SUFFIX);
        Files.writeString(techno, Files.readString(techno).replaceFirst("name: .*", "name: Mine"));
        Files.writeString(folder.resolve("rock" + GenreLibrary.GENRE_SUFFIX), "name: Broken");

        final GenreLibrary library = GenreLibrary.load(folder);
        assertEquals("Mine", library.genres().get("techno").name());
        assertFalse(library.genres().containsKey("rock"));
        assertEquals(1, library.problems().size());
    }

    /** Chords a scale doesn't have are caught while reading, wherever a harmony table has them. */
    @ParameterizedTest
    @ValueSource(strings = {"1: {8: 1}", "1: {0: 1}", "8: {1: 1}"})
    void refusesHarmonyOutsideTheScale(String row, @TempDir Path folder) throws IOException {
        final Path harmony = folder.resolve(GenreLibrary.HARMONY);
        Files.writeString(
                folder.resolve("mine" + GenreLibrary.GENRE_SUFFIX),
                """
                tempo: [80, 90]
                scales: [minor]
                harmony: odd
                parts: {bass: {patch: upright}}
                """);
        Files.writeString(harmony, "odd: {1: {7: 1}, 7: {1: 1}}");
        assertEquals(List.of(), GenreLibrary.load(folder).problems());

        Files.writeString(harmony, "odd: {" + row + "}");
        final GenreLibrary library = GenreLibrary.load(folder);
        assertFalse(library.genres().containsKey("mine"));
        assertEquals(1, library.problems().size());
    }

    /** Mistakes that would only show once the music got there are caught while reading. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "barsPerChord: 0",
                "phraseBars: -4",
                "chordSize: 2.5",
                "beats: three",
                "tempo: [0, 90]",
                "tempo: [140, 90]",
                "parts: {bass: {patch: upright, style: wolk}}",
                "parts: {pad: {patch: upright, style: walk}}",
                "parts: {fx: {patch: upright}}",
                "parts: {bass: {patch: upright, range: [50, 30]}}"
            })
    void refusesBadValues(String mistake, @TempDir Path folder) throws IOException {
        final String key = mistake.substring(0, mistake.indexOf(':'));
        final Map<String, String> lines =
                new LinkedHashMap<>(
                        Map.of(
                                "tempo", "tempo: [80, 90]",
                                "scales", "scales: [minor]",
                                "parts", "parts: {bass: {patch: upright}}"));
        final Path file = folder.resolve("mine" + GenreLibrary.GENRE_SUFFIX);
        Files.write(file, lines.values());
        assertEquals(List.of(), GenreLibrary.load(folder).problems());

        lines.put(key, mistake);
        Files.write(file, lines.values());
        final GenreLibrary library = GenreLibrary.load(folder);
        assertFalse(library.genres().containsKey("mine"));
        assertEquals(1, library.problems().size());
    }
}
