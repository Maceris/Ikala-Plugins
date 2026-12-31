package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.editor.edit.Editor;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.talk.Consequence;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** A pack with a baker to talk to about bread, for tests. */
final class TalkPack {

    /** The campaign. */
    static final String ID = "town";

    /** The conversation with the baker. */
    static final String BAKER = "town:baker";

    private final Path folder;

    /**
     * Write the packs.
     *
     * @param folder An empty folder.
     */
    TalkPack(@NonNull Path folder) {
        this.folder = folder;
        write("craft/pack.yml", "{ id: craft, kind: ruleset, version: 1.0.0 }");
        write("craft/tags.yml", "{ creature: , big: , item: }");
        write("craft/materials/crumb.yml", "{ tags: [] }");
        write("craft/terrain/boards.yml", "material: crumb");
        write("craft/walls/planks.yml", "{ material: crumb, height: 2.5, thick: 0.2 }");
        write("craft/turns.yml", "{ round: 6, move: 9, climb: 0.25, near: 4 }");
        write("craft/states.yml", "mood: { for: creature, states: [calm, angry] }");
        write("craft/stats.yml", "{ wits: 1, purse: 0 }");
        write(
                "craft/info.yml",
                "{ items: \"has(self, item)\", money: { number: purse, units: { bit: 1 } } }");
        write(
                "craft/skills.yml",
                """
                check: craft:skill
                bonus: ability + trained
                passive: 10 + bonus
                skills: { charm: { uses: wits } }
                """);
        write(
                "craft/checks/skill.yml",
                """
                total: "if(helped, max(1d20, 1d20), 1d20)"
                adds: { skill: bonus }
                asked: true
                against: difficulty
                degrees: { won: total >= against, lost: otherwise }
                """);
        write(
                "craft/manners.yml",
                """
                attitudes: { cold: -100, plain: 0, warm: 20 }
                manners: [{ manner: kind, if: "attitude(speaker, listener) >= 20" }, { manner: dry }]
                """);
        write(
                "craft/blueprints/person.yml",
                "{ tags: [creature], round: 0.3, height: 1.7, properties: { purse: 5 } }");
        write(
                "craft/blueprints/bread.yml",
                "{ tags: [item], material: crumb, size: [0.2, 0.1, 0.1] }");
        write(
                "craft/lang/en/names.yml",
                "things: { person: { name: person }, bread: { name: bread } }");
        write(
                "craft/lang/en/language.yml",
                """
                spaces: required
                then: [then]
                sentences: ["{verb} {object} {end} {others}"]
                parts: { object: "…" }
                names: ["{article}? {adjective}* {noun}"]
                places: { on: ["{name} on {place}"] }
                article: [the, a]
                it: [it]
                me: [me]
                """);
        write(
                "town/pack.yml",
                """
                id: town
                kind: campaign
                version: 1.0.0
                needs: { craft: ">=1" }
                start: { map: town:square, area: middle, party: [town:ann, town:bo] }
                """);
        write(
                "town/maps/square.yml",
                """
                rooms: { all: { box: [0, 0, 8, 6], floor: craft:boards, walls: craft:planks } }
                areas: { middle: { box: [3, 2, 5, 4] } }
                things: { baker: { is: town:baker, at: [2, 2] } }
                """);
        for (String who : List.of("ann", "bo", "baker")) {
            write("town/people/" + who + ".yml", "parent: craft:person");
        }
        write("town/people/bo.yml", "{ parent: craft:person, properties: { purse: 50, wits: 6 } }");
        write(
                "town/quests/bread.yml",
                "{ of: party, giver: town:baker, achieved: \"carries(party, craft:bread)\" }");
        write("town/memory.yml", "{ likes_bread: { of: character } }");
        write(
                "town/dialogs/baker.yml",
                """
                cast: { baker: baker }
                start: [{ go: hello }]
                lines:
                  hello: { replies: [ask, buy, charm, show, bye] }
                  wants: { do: [{ set_quest: bread!accepted }, { remember: likes_bread }], go: hello }
                  sold: { do: { give: { actor: craft:bread } }, go: hello }
                  charmed: { do: { attitude: { baker: 25 } }, go: hello }
                  cross: { do: { set_state: mood!angry, to: baker }, go: hello }
                  thanks:
                    do: [{ set_quest: bread!completed }, { move: { craft:bread: { held_by: baker } } }]
                    go: hello
                replies:
                  ask: { once: true, go: wants }
                  buy: { price: 10, go: sold }
                  charm:
                    check: charm
                    difficulty: 11
                    helps: [{ test: "remembers(actor, likes_bread)", say: knows }]
                    then: { won: charmed, lost: cross }
                  show: { if: "quest(bread!active)", go: thanks }
                  bye: {}
                """);
        write(
                "town/lang/en/dialogs/baker.yml",
                """
                hello:
                  lines:
                    - "Bread?"
                    - { when: again, text: "More bread?" }
                    - { when: [again, manner:kind], text: "Bread, my friend?" }
                wants: "I need some myself."
                sold: "There."
                charmed: "How nice."
                cross: "Hm."
                thanks: "Good."
                ask: { pick: Ask, lines: ["What is it?"] }
                buy: { pick: Buy }
                charm: { pick: Charm }
                show: { pick: Show }
                bye: { pick: Leave }
                """);
        write(
                "town/lang/en/quests/bread.yml",
                "{ name: Bread, mentioned: M, accepted: A, achieved: G, completed: C }");
        write("town/lang/en/messages.yml", "knows: { lines: [\"You know what they like.\"] }");
        write(
                "town/lang/en/names.yml",
                """
                things:
                  baker: { name: baker }
                  ann: { name: Ann }
                  bo: { name: Bo }
                """);
    }

    /**
     * Write a file.
     *
     * @param file What it is called.
     * @param text What it says.
     */
    void write(@NonNull String file, @NonNull String text) {
        final Path path = folder.resolve(file);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Read a file.
     *
     * @param file What it is called.
     * @return What it says.
     */
    String read(@NonNull String file) {
        try {
            return Files.readString(folder.resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Read the packs.
     *
     * @return What is in them.
     */
    PackDialogs game() {
        return new PackDialogs(List.of(folder), ID);
    }

    /**
     * Begin to change the packs.
     *
     * @return What does.
     */
    Editor<Formula, Consequence> editor() {
        return new Editor<>(game());
    }
}
