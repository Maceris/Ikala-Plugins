package com.ikalagaming.dialog.editor;

import lombok.NonNull;

import java.nio.file.Path;

/** Conversations for tests. */
public final class Towns {

    /** The ID of the conversation with the smith. */
    public static final String SMITH = "town:smith";

    /** How the conversation with the smith goes. */
    public static final String LOGIC =
            """
            parent: anyone
            cast:
              smith: smith
              ada: { who: ada, optional: true }

            start: # The usual
              - { if: angry, go: go_away }
              - { go: hello }

            lines:
              hello:
                replies: [ask, buy, beg, bye]
              prices:
                go: hello
              sold:
                do: { fact: sold }
                go: hello
              fine: { go: hello }
              go_away: {}

            replies:
              ask: { go: prices }  # He likes that
              buy:
                price: 5
                needs: [{ test: rich, say: too_dear }]
                go: sold
              beg:
                if: raining
                check: talking
                difficulty: 12
                then:
                  good: fine
                  bad: [{ if: rude, go: go_away }]
            """;

    /** What is said in it. */
    public static final String WORDS =
            """
            # The smith is short with everyone.
            hello: What do you want?
            prices: "Five coins: take it or leave it."
            sold:
              - There.
            fine: Oh, well.
            go_away: Go away!

            ask: { pick: "What does it cost?" }
            buy: { pick: I'll take it. }
            beg:
              pick: Please, I'm wet.
              lines: Please, let me in!
            """;

    /**
     * Write a game with a few conversations.
     *
     * @param folder An empty folder.
     * @return The game.
     */
    public static TownGame in(@NonNull Path folder) {
        return new TownGame(folder)
                .logic(
                        "anyone",
                        """
                        cast: { anyone: smith }
                        start: [{ go: hm }]
                        lines: { hm: { replies: [bye] } }
                        replies:
                          bye: {}
                        """)
                .words("anyone", TownGame.ENGLISH, "hm: Hm.\nbye: { pick: Goodbye. }\n")
                .logic("smith", LOGIC)
                .words(
                        "smith",
                        TownGame.ENGLISH,
                        WORDS.replace("sold:\n  - There.", "sold: There."))
                .words("smith", TownGame.GERMAN, "hello: Was gibt es?\nfine: Na gut.\n")
                .logic(
                        "night",
                        """
                        parent: smith
                        cast: { smith: smith }
                        start: [{ go: smith/hello }, { go: hello }]
                        """);
    }

    private Towns() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
