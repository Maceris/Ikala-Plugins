package com.ikalagaming.dialog.editor.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.dialog.editor.TownGame;
import com.ikalagaming.dialog.editor.Towns;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Puts conversations into the order people read them in. */
class OutlineTest {

    @TempDir Path folder;

    private static String show(TownGame game, String dialog) {
        return Outline.of(game.load().dialogs().get(dialog), Set.of()).stream()
                .map(
                        row ->
                                "  ".repeat(row.depth())
                                        + switch (row.kind()) {
                                            case LINE -> row.entry().name() + ":";
                                            case REPLY -> "- " + row.entry().name();
                                            case WAY ->
                                                    (row.result() == null ? "" : row.result() + " ")
                                                            + (row.test() == null
                                                                    ? ""
                                                                    : "if " + row.test() + " ")
                                                            + "=";
                                        }
                                        + (row.go() == null ? "" : " > " + row.go()))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    /** Every line is there once, below what leads to it first. */
    @Test
    void linesAreThereOnce() {
        assertEquals(
                """
                go_away:
                hello:
                  - ask
                    prices:
                      = > hello
                  - buy
                    sold:
                      = > hello
                  - beg
                    good = > fine
                      fine:
                        = > hello
                    bad if rude = > go_away
                  - bye
                """,
                show(Towns.in(folder), Towns.SMITH));
    }

    /** Lines and replies nobody gets to are there too, or they couldn't be used. */
    @Test
    void whatNobodyGetsToComesLast() {
        final TownGame game =
                new TownGame(folder)
                        .logic(
                                "lost",
                                """
                                cast: { smith: smith }
                                start: [{ go: hello }]
                                lines: { hello: {}, lost: {} }
                                replies: { never: {} }
                                """);
        assertEquals("hello:\nlost:\n- never\n", show(game, "town:lost"));
    }

    /** A long chain doesn't go off the side of the window. */
    @Test
    void longChainsStartAgain() {
        final String lines =
                IntStream.range(0, 30)
                        .mapToObj(i -> "  l" + i + ": { replies: [r" + i + "] }\n")
                        .collect(Collectors.joining());
        final String replies =
                IntStream.range(0, 29)
                        .mapToObj(i -> "  r" + i + ": { go: l" + (i + 1) + " }\n")
                        .collect(Collectors.joining());
        final TownGame game =
                new TownGame(folder)
                        .logic(
                                "long",
                                "cast: { smith: smith }\nstart: [{ go: l0 }]\nlines:\n"
                                        + lines
                                        + "replies:\n"
                                        + replies
                                        + "  r29: {}\n");
        final List<Row> rows = Outline.of(game.load().dialogs().get("town:long"), Set.of());
        assertEquals(60, rows.size());
        assertEquals(11, rows.stream().mapToInt(Row::depth).max().orElseThrow());
    }
}
