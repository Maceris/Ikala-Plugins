package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;

/** Tests writing dialogs down as a script. */
class DialogTextTest {

    private final TestDialogs dialogs = new TestDialogs();

    private String write(String dialog, String words) {
        final Map<String, Words> said = dialogs.words("town:it", words);
        return String.join(
                "\n",
                new DialogText<>(
                                dialogs.with("town:it", dialog).join().get("town:it"),
                                said::get,
                                Function.identity())
                        .write());
    }

    /** Every line is there in full once, with what leads to it above it. */
    @Test
    void dialogsAreWrittenAsScripts() {
        assertEquals(
                """
                town:it
                    smith: town:smith
                    wife: town:wife (optional)
                    Starts at: closed if at night, hello

                SMITH  closed
                    (ends)

                SMITH  hello
                    "Hello."
                    (again) "What is it?"
                    - Buy a nail  [if rich; needs strong; costs 5; once]
                        "One nail, please."
                        does: give coin
                        SMITH  sold
                            does: give nail, give receipt
                            TO DO: Wrap it
                            -> hello
                    - Ask his wife  [with wife]  -> hello if late, answer
                        ACTOR: "Hey."
                        WIFE: "Hey."
                    - <haggle>  [check: talking against 12; easier if rich; can be tried again]
                        good: -> sold
                        bad: (ends)
                    - Ask about  [a menu of news]  -> hello
                    - <leave>  (ends)

                WIFE  answer
                    (any of the pool town:sigh)
                    - More
                            - Buy a nail  [if rich; needs strong; costs 5; once]  -> sold
                                "One nail, please."
                                does: give coin
                    - <leave>  (ends)

                SMITH  lost
                    (ends)""",
                write(
                        """
                        cast: { smith: smith, wife: { who: wife, optional: true } }
                        start: [{ if: at night, go: closed }, { go: hello }]
                        lines:
                          closed: {}
                          hello: { replies: [buy, ask, haggle, news, leave] }
                          sold: { do: [{ give: nail }, { give: receipt }], go: hello, todo: Wrap it }
                          answer: { by: wife, pool: sigh, replies: [more, leave] }
                          lost: {}
                        replies:
                          buy:
                            { if: rich, needs: [{ test: strong, say: weak }], price: 5, once: true, do: { give: coin }, go: sold }
                          ask: { with: [wife], go: [{ if: late, go: hello }, { go: answer }] }
                          haggle:
                            check: talking
                            difficulty: 12
                            helps: [{ test: rich, say: looks_rich }]
                            retry: true
                            then: { good: sold, bad: [] }
                          news: { use: news, go: hello }
                          more: { menu: [buy] }
                          leave: {}
                        """,
                        """
                        hello: { lines: [Hello., { when: again, text: "What is it?" }] }
                        buy: { pick: Buy a nail, lines: ["One nail, please."] }
                        news: { pick: Ask about }
                        more: { pick: More }
                        ask: { pick: Ask his wife, lines: [{ script: [{ actor: Hey. }, { wife: Hey. }] }] }
                        """));
    }

    /** A long way down starts at the edge again, so that it stays readable. */
    @Test
    void deepLinesGoBackToTheEdge() {
        final StringBuilder lines =
                new StringBuilder("cast: { x: x }\nstart: [{ go: a0 }]\nlines:\n");
        final StringBuilder replies = new StringBuilder("replies:\n");
        for (int i = 0; i < 12; ++i) {
            lines.append("  a").append(i).append(": { replies: [r").append(i).append("] }\n");
            replies.append("  r").append(i).append(": { go: a").append((i + 1) % 12).append(" }\n");
        }
        final String text = write(lines.toString() + replies, "a0: Hm.");
        assertEquals(12, text.lines().filter(line -> line.contains("X  a")).count(), text);
        assertEquals(3, text.lines().filter(line -> line.startsWith("X  a")).count(), text);
    }
}
