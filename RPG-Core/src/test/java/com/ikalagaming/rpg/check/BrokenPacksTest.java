package com.ikalagaming.rpg.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.ProblemKind;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Breaks good packs in every way the check looks for, one at a time, and sees that it says so in
 * the right place.
 */
@Execution(ExecutionMode.CONCURRENT)
class BrokenPacksTest {

    /** Problems that packs can't show here, which other tests or none cover. */
    private static final Set<ProblemKind> ELSEWHERE =
            EnumSet.of(
                    // Needs a disk that fails
                    ProblemKind.FILE_UNREADABLE,
                    // Would be a mistake in the game
                    ProblemKind.SAVE_DIFFERS,
                    // Needs a second folder of packs, see aPackCanOnlyBeInOnePlace
                    ProblemKind.PACK_TWICE,
                    // About packs somewhere else, see PackPrintTest
                    ProblemKind.PACK_OTHER_VERSION,
                    ProblemKind.PACK_OTHER_CONTENTS,
                    // About saves, see SaveFileTest
                    ProblemKind.SAVE_UNREADABLE,
                    ProblemKind.SAVE_NEWER,
                    ProblemKind.SAVE_PACK_VERSION,
                    ProblemKind.SAVE_THING_GONE,
                    ProblemKind.SAVE_STATE_GONE,
                    ProblemKind.SAVE_HOLDER_GONE,
                    ProblemKind.SAVE_POOL_GONE,
                    ProblemKind.SAVE_MAP_GONE);

    private static final String HIDING_FILE = "rules/hiding.yml";

    private static final String HIDING =
            """
            state: mood!angry
            seen: mood!calm
            start: grab
            stop: kick
            check: luck
            unseen: good
            """;

    @TempDir private Path folder;

    /** A way to break the packs, and what the check should say. */
    private static final class Broken {
        private final ProblemKind kind;
        private final String field;
        private final List<Consumer<TestPacks>> steps = new ArrayList<>();

        private Broken(ProblemKind kind, String field) {
            this.kind = kind;
            this.field = field;
        }

        private Broken write(String file, String text) {
            steps.add(packs -> packs.write(file, text));
            return this;
        }

        private Broken remove(String file) {
            steps.add(packs -> packs.remove(file));
            return this;
        }

        private Broken change(String file, String from, String to) {
            steps.add(packs -> packs.change(file, from, to));
            return this;
        }

        @Override
        public String toString() {
            return kind + " " + field;
        }
    }

    private static Broken broken(ProblemKind kind, String field) {
        return new Broken(kind, field);
    }

    static Stream<Broken> brokenPacks() {
        return Stream.of(
                broken(ProblemKind.DIALOG_BAD, "start")
                        .change(TestPacks.DIALOG_FILE, "go: hello", "go: helo"),
                broken(ProblemKind.ATTITUDE_ORDER, "attitudes.warm")
                        .write("rules/manners.yml", "attitudes: { cold: -100, warm: -100 }"),
                broken(ProblemKind.ATTITUDE_ORDER, "attitudes.cold")
                        .write("rules/manners.yml", "attitudes: { cold: -90, warm: 1 }"),
                broken(ProblemKind.MANNER_HIDES, "manners[0]")
                        .write(
                                "rules/manners.yml",
                                "manners: [{ manner: plain }, { manner: rude, if: \"1 > 0\" }]"),
                broken(ProblemKind.FORMULA_NAME, "manners[0].if")
                        .write(
                                "rules/manners.yml",
                                "manners: [{ manner: rude, if: \"attitude(speaker, cook) > 0\" }]"),
                broken(ProblemKind.VOICE_NOBODY, "").write("inn/lang/en/voices/cok.yml", "{}"),
                broken(ProblemKind.TALK_POOL_UNKNOWN, "hi")
                        .write("inn/lang/en/voices/cook.yml", "hi: { note: Hi., lines: [Hi.] }"),
                broken(ProblemKind.TALK_POOL_UNKNOWN, "lines.thanks.pool")
                        .change(TestPacks.DIALOG_FILE, "thanks: {", "thanks: { pool: thanks,")
                        .change(TestPacks.DIALOG_WORDS_FILE, "thanks: Thanks.\n", ""),
                broken(ProblemKind.DIALOG_BAD, "hi")
                        .write(
                                "inn/lang/en/pools/talk.yml",
                                "hi: { note: Hi., lines: [{ when: again, text: Hi. }] }"),
                broken(ProblemKind.LINE_HOLE, "hi.lines[0]")
                        .write(
                                "inn/lang/en/pools/talk.yml",
                                "hi: { note: Hi., lines: [\"Hi {cook}.\"] }"),
                broken(ProblemKind.TOPIC_NAMELESS, "soup").write("inn/topics.yml", "soup: {}"),
                broken(ProblemKind.USE_UNKNOWN, "replies.look.use")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "do: { set_quest: cup!found }",
                                "use: rumors"),
                broken(ProblemKind.BARK_NOT_FIELDS, "hums").write("inn/barks/cook.yml", "hums: 3"),
                broken(ProblemKind.BARK_TRIGGER, "hums.on")
                        .write("inn/barks/cook.yml", "hums: { on: {}, by: {} }"),
                broken(ProblemKind.BARK_WORDLESS, "hums")
                        .write(
                                "inn/barks/cook.yml",
                                "hums: { on: { each_round: mood!calm }, by: { is: cook } }"),
                broken(ProblemKind.ID_UNKNOWN, "hums.with.guest")
                        .write(
                                "inn/barks/cook.yml",
                                "hums: { on: { each_round: mood!calm }, by: { is: cook },"
                                        + " with: { guest: gest } }"),
                broken(ProblemKind.TALK_UNUSED, "hums")
                        .write("inn/barks/cook.yml", "{}")
                        .write("inn/lang/en/barks/cook.yml", "hums: { note: Hm., lines: [Hm.] }"),
                broken(ProblemKind.FORMULA_NAME, "lines.thanks.do.attitude.actor")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "{ set_state: mood!calm, to: cook }",
                                "{ attitude: { actor: 3 } }"),
                broken(ProblemKind.DIALOG_BAD, "hello.lines")
                        .change(
                                TestPacks.DIALOG_WORDS_FILE,
                                "\"I need a cup, {actor}.\"",
                                "{ lines: [{ when: again, text: Hm. }] }"),
                broken(ProblemKind.DIALOG_ODD, "thanks")
                        .change(TestPacks.DIALOG_WORDS_FILE, "thanks: Thanks.\n", ""),
                broken(ProblemKind.DIALOG_ODD, "lines.hello.replies")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "agree, look, flatter, give, buy, sell, wait, insult, leave",
                                "look, give, flatter, buy, sell, insult"),
                broken(ProblemKind.DIALOG_TWICE, "cast.x")
                        .write(
                                "inn/dialogs/second.yml",
                                "{ cast: { x: cook }, start: [{ go: a }], lines: { a: {} } }"),
                broken(ProblemKind.TALK_NOBODY, "cast.cook")
                        .change(TestPacks.DIALOG_FILE, "cook: cook", "cook: rules:mug"),
                broken(ProblemKind.TALK_NOBODY, "giver")
                        .change(TestPacks.QUEST_FILE, "giver: cook", "giver: rules:mug"),
                broken(ProblemKind.ID_UNKNOWN, "cast.cook")
                        .change(TestPacks.DIALOG_FILE, "cook: cook", "cook: cok"),
                broken(ProblemKind.ID_UNKNOWN, "replies.agree.do[1].remember")
                        .change(TestPacks.DIALOG_FILE, "remember: asked", "remember: aksed"),
                broken(ProblemKind.ID_UNKNOWN, "start[0].if")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "quest(cup!completed)",
                                "quest(cap!completed)"),
                broken(ProblemKind.ID_UNKNOWN, "replies.give.needs[0].test")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "carries(actor, rules:mug)",
                                "carries(actor, rules:mgu)"),
                broken(ProblemKind.SKILL_UNKNOWN, "replies.flatter.check")
                        .change(TestPacks.DIALOG_FILE, "check: charm", "check: chram"),
                broken(ProblemKind.DIALOG_BAD, "replies.flatter.then.great")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "good: thanks,",
                                "good: thanks, great: hello,"),
                broken(ProblemKind.FORMULA_NAME, "replies.flatter.difficulty")
                        .change(TestPacks.DIALOG_FILE, "cook.passive_charm", "cook.passive_chram"),
                broken(ProblemKind.ID_UNKNOWN, "replies.flatter.helps[0].test")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "helps: [{ test: \"remembers(actor, asked)",
                                "helps: [{ test: \"remembers(actor, aksed)"),
                broken(ProblemKind.MESSAGE_MISSING, "say")
                        .change(TestPacks.DIALOG_FILE, "say: rules:missed", "say: rules:misst"),
                broken(ProblemKind.SKILL_IS_STAT, "skills.grit")
                        .change(
                                TestPacks.SKILLS_FILE,
                                "skills: {",
                                "skills: { grit: { uses: grit },"),
                broken(ProblemKind.STAT_UNKNOWN, "skills.wit.uses")
                        .change(
                                TestPacks.SKILLS_FILE,
                                "skills: {",
                                "skills: { wit: { uses: brain },"),
                broken(ProblemKind.SKILLS_LACK, "passive")
                        .change(TestPacks.SKILLS_FILE, "passive: 10 + bonus\n", ""),
                broken(ProblemKind.FORMULA_NAME, "bonus")
                        .change(TestPacks.SKILLS_FILE, "ability +", "abilty +"),
                broken(ProblemKind.ID_UNKNOWN, "check")
                        .change(TestPacks.SKILLS_FILE, "rules:skill", "rules:skil"),
                broken(ProblemKind.SKILLS_CHECK, "check")
                        .change(
                                TestPacks.SKILL_CHECK_FILE,
                                "against: difficulty",
                                "against: patient.grit"),
                broken(ProblemKind.ACTION_SKILL_CHECK, "check")
                        .change("rules/actions/kick.yml", "rules:luck", "rules:skill"),
                broken(ProblemKind.LABEL_UNUSED, "skills.chram")
                        .change(
                                TestPacks.ACTIONS_FILE,
                                "charm: Charm",
                                "charm: Charm, chram: Charm"),
                broken(ProblemKind.LABEL_MISSING, "")
                        .change(TestPacks.ACTIONS_FILE, "skills: { charm: Charm }", ""),
                broken(ProblemKind.MESSAGE_MISSING, "say")
                        .change(TestPacks.DIALOG_FILE, "say: rules:refused", "say: rules:refusd"),
                broken(ProblemKind.TALK_NAME, "Ask")
                        .write("inn/memory.yml", "{ asked: {}, Ask: {} }"),
                broken(ProblemKind.MEMORY_NOT_FIELDS, "other")
                        .write("inn/memory.yml", "{ asked: {}, other: party }"),
                broken(ProblemKind.MEMORY_WHOSE, "replies.look.if")
                        .change(TestPacks.DIALOG_FILE, "remembers(actor", "remembers(party"),
                broken(ProblemKind.MEMORY_WHOSE, "replies.look.if")
                        .change(TestPacks.DIALOG_FILE, "(actor, asked)", "(actor, told)"),
                broken(ProblemKind.FORMULA_NAME, "replies.look.if")
                        .change(TestPacks.DIALOG_FILE, "remembers(actor", "remembers(cok"),
                broken(ProblemKind.FORMULA_NAME, "lines.thanks.do.to")
                        .change(TestPacks.DIALOG_FILE, "to: cook", "to: cok"),
                broken(ProblemKind.FORMULA_NAME, "achieved")
                        .change(TestPacks.QUEST_FILE, "is(giver", "is(actor"),
                broken(ProblemKind.EFFECT_ONE, "lines.hello.do")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "{ set_quest: cup!mentioned }",
                                "{ set_quest: cup!mentioned, remember: asked }"),
                broken(ProblemKind.QUEST_STEP, "steps")
                        .change(TestPacks.QUEST_FILE, "[found]", "[found, accepted]"),
                broken(ProblemKind.QUEST_NOT_WRITTEN, "lines.hello.do.set_quest")
                        .change(TestPacks.DIALOG_FILE, "cup!mentioned", "cup"),
                broken(ProblemKind.QUEST_STATE, "replies.look.do.set_quest")
                        .change(TestPacks.DIALOG_FILE, "cup!found", "cup!fond"),
                broken(ProblemKind.QUEST_STATE, "start[0].if")
                        .change(TestPacks.DIALOG_FILE, "cup!completed)", "cup!complete)"),
                broken(ProblemKind.QUEST_BACK, "lines.hello.do.set_quest")
                        .change(TestPacks.DIALOG_FILE, "cup!mentioned", "cup!unknown"),
                broken(ProblemKind.GIVE_NOT_ITEM, "replies.buy.do.give.actor")
                        .change(TestPacks.DIALOG_FILE, "rules:mug: 2", "rules:table: 2"),
                broken(ProblemKind.ID_UNKNOWN, "replies.buy.do.give.actor")
                        .change(TestPacks.DIALOG_FILE, "rules:mug: 2", "rules:mugg: 2"),
                broken(ProblemKind.FORMULA_NAME, "replies.buy.do.give.actr")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "actor: { rules:mug: 2",
                                "actr: { rules:mug: 2"),
                broken(ProblemKind.MOVE_WHERE, "replies.sell.do[0].move.rules:mug")
                        .change(TestPacks.DIALOG_FILE, "held_by: cook", "on: cook"),
                broken(ProblemKind.MONEY_NONE, "replies.sell.do[1].pay")
                        .change(TestPacks.DIALOG_FILE, "if: \"can_pay(cook, 5)\"", "")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "price: \"if(is(cook, mood!angry), 24, 12)\",",
                                "")
                        .change(TestPacks.INFO_FILE, "money: {", "#"),
                broken(ProblemKind.MONEY_COINS, "money.units")
                        .change(TestPacks.DIALOG_FILE, "if: \"can_pay(cook, 5)\"", "")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "price: \"if(is(cook, mood!angry), 24, 12)\",",
                                "")
                        .change(
                                TestPacks.DIALOG_FILE,
                                ", { pay: { from: cook, to: actor, amount: 5 } }",
                                "")
                        .change(
                                TestPacks.INFO_FILE,
                                "dozen: 12, bit: 1 } }\nfacts",
                                "dozen: 12, bit: 2 } }\nfacts"),
                broken(ProblemKind.TRADE_NONE, "replies.insult.do.trade")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "do: { fight: [cook] }",
                                "do: { trade: cook }"),
                broken(ProblemKind.FORMULA_NAME, "gives")
                        .write(
                                "rules/trade.yml",
                                "{ with: \"1\", asks: \"1\", gives: actr.worth }"),
                broken(ProblemKind.FIGHT_NO_ATTACK, "replies.insult.do.fight")
                        .change("rules/turns.yml", ", attack: kick", ""),
                broken(ProblemKind.ID_UNKNOWN, "attack")
                        .change("rules/turns.yml", "attack: kick", "attack: kik"),
                broken(ProblemKind.SCRIPT_BAD, "Line 2, column 5")
                        .change(TestPacks.SCRIPT_FILE, "exit;\nstirs", "exit\nstirs"),
                broken(ProblemKind.MESSAGE_MISSING, "say")
                        .change(TestPacks.SCRIPT_FILE, "rules:missed", "rules:mist"),
                broken(ProblemKind.WATCH_LINE, "yard.go")
                        .write(
                                "inn/watches/cook.yml",
                                "yard: { by: cook, map: room, area: corner, go: bye }"),
                broken(ProblemKind.AREA_UNKNOWN, "yard.area")
                        .write(
                                "inn/watches/cook.yml",
                                "yard: { by: cook, map: room, area: cellar, go: hi }"),
                broken(ProblemKind.ID_UNKNOWN, "yard.map")
                        .write(
                                "inn/watches/cook.yml",
                                "yard: { by: cook, map: loft, area: corner, go: hi }"),
                broken(ProblemKind.FORMULA_NAME, "yard.if")
                        .write(
                                "inn/watches/cook.yml",
                                "yard: { by: cook, map: room, area: corner, go: hi, if: \"is(cook,"
                                        + " mood!calm)\" }"),
                broken(ProblemKind.ID_UNKNOWN, "stop")
                        .write(HIDING_FILE, HIDING.replace("stop: kick", "stop: kik")),
                broken(ProblemKind.DEGREE_UNKNOWN, "unseen")
                        .write(HIDING_FILE, HIDING.replace("unseen: good", "unseen: god")),
                broken(ProblemKind.STATE_UNKNOWN, "state")
                        .write(HIDING_FILE, HIDING.replace("mood!angry", "mood!hidden")),
                broken(ProblemKind.SCRIPT_NOT_WRITTEN, "replies.wait.do.run")
                        .change(TestPacks.DIALOG_FILE, "cook.iks#stirs", "cook"),
                broken(ProblemKind.SCRIPT_LABEL, "replies.wait.do.run")
                        .change(TestPacks.DIALOG_FILE, "cook.iks#stirs", "cook.iks#naps"),
                broken(ProblemKind.ID_UNKNOWN, "replies.wait.do.run")
                        .change(TestPacks.DIALOG_FILE, "cook.iks#stirs", "waiter.iks#stirs"),
                broken(ProblemKind.QUEST_UNSET, "")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "do: { set_quest: cup!found }",
                                "once: true"),
                broken(ProblemKind.FORMULA_NAME, "lines.hello.do[1].introduce")
                        .change(
                                TestPacks.DIALOG_FILE,
                                "{ set_quest: cup!mentioned }",
                                "[{ set_quest: cup!mentioned }, { introduce: cok }]"),
                broken(ProblemKind.INTRODUCED_NAMELESS, "introduces")
                        .change(TestPacks.QUEST_FILE, "steps:", "introduces: [cook]\nsteps:"),
                broken(ProblemKind.QUEST_WORDS_MISSING, "")
                        .change(TestPacks.QUEST_WORDS_FILE, "completed: Done.\n", ""),
                broken(ProblemKind.FIELD_UNKNOWN, "lost")
                        .change(
                                TestPacks.QUEST_WORDS_FILE,
                                "completed: Done.",
                                "completed: Done.\nlost: Hm."),
                broken(ProblemKind.LINE_BAD, "name")
                        .change(TestPacks.QUEST_WORDS_FILE, "name: The cup", "name: 3"),
                broken(ProblemKind.LINE_HOLE, "hello")
                        .change(TestPacks.DIALOG_WORDS_FILE, "{actor}", "{cok}"),
                broken(ProblemKind.TALK_UNUSED, "")
                        .write("inn/lang/en/dialogs/cok.yml", "hello: Hello."),
                broken(ProblemKind.TALK_UNUSED, "")
                        .write("inn/lang/en/quests/cap.yml", "name: The cap"),
                broken(ProblemKind.ACTION_SAID, "said")
                        .write(
                                "rules/actions/grab.yml",
                                "{ patient: {}, said: { patient: under } }"),
                broken(ProblemKind.ACTION_SAID, "said")
                        .write(
                                "rules/actions/grab.yml",
                                "{ patient: {}, instrument: {}, said: { instrument: object } }"),
                broken(ProblemKind.LANGUAGE_BAD, "sentences[0]")
                        .change(TestPacks.LANGUAGE_FILE, "{verb} {object}", "{verb} {what}"),
                broken(ProblemKind.LANGUAGE_BAD, "kick[0]")
                        .write(TestPacks.VERBS_FILE, "{ kick: [\"{object}\"], grab: [grab] }"),
                broken(ProblemKind.LANGUAGE_MISSING, "").remove(TestPacks.LANGUAGE_FILE),
                broken(ProblemKind.LANGUAGE_MISSING, "")
                        .write("inn/lang/de/names.yml", "pack: { name: Das Gasthaus }"),
                broken(ProblemKind.VERB_MISSING, "")
                        .change(TestPacks.COMMANDS_FILE, "help: [\"help\"]", ""),
                broken(ProblemKind.FIELD_UNKNOWN, "halp")
                        .write("inn/lang/en/commands.yml", "halp: [halp]"),
                broken(ProblemKind.VERB_MISSING, "").write(TestPacks.VERBS_FILE, "grab: [grab]"),
                broken(ProblemKind.ID_UNKNOWN, "kik")
                        .write(TestPacks.VERBS_FILE, "{ kick: [kick], grab: [grab], kik: [kik] }"),
                broken(ProblemKind.STATE_UNKNOWN, "states.fire!hot")
                        .write(TestPacks.WORDS_FILE, "states: { fire!hot: { words: [hot] } }"),
                broken(ProblemKind.MATERIAL_UNKNOWN, "materials.gold")
                        .write(TestPacks.WORDS_FILE, "materials: { gold: { words: [golden] } }"),
                broken(ProblemKind.TAG_UNKNOWN, "tags.sold")
                        .write(TestPacks.WORDS_FILE, "tags: { sold: { words: [sold] } }"),
                broken(ProblemKind.FILE_BAD_YAML, "")
                        .write("inn/maps/room.yml", "rooms: { room: [1, 2 }"),
                broken(ProblemKind.FILE_BAD_YAML, "").write("rules/tags.yml", "solid:\nsolid:\n"),
                broken(ProblemKind.FILE_NOT_FIELDS, "").write("rules/states.yml", "- fire\n"),
                broken(ProblemKind.LOOK_UNUSED, "")
                        .write("rules/looks/things/tabel.yml", "model: rules:table"),
                broken(ProblemKind.LOOK_UNUSED, "")
                        .write("rules/looks/materials/gold.yml", "paint: rules:boards"),
                broken(ProblemKind.LOOK_ONE_OF, "").write(TestPacks.LOOK_FILE, ""),
                broken(ProblemKind.LOOK_ONE_OF, "")
                        .change(TestPacks.LOOK_FILE, "model:", "drawing: inn:cook\nmodel:"),
                broken(ProblemKind.ID_UNKNOWN, "model").remove("rules/art/models/table.ika"),
                broken(ProblemKind.ID_UNKNOWN, "drawing").remove("inn/art/drawings/cook.png"),
                broken(ProblemKind.ID_UNKNOWN, "texture").remove("rules/art/textures/boards.ika"),
                broken(ProblemKind.ID_UNKNOWN, "states.fire!burning.paints.flame")
                        .change(TestPacks.LOOK_FILE, "flame: rules:flame", "flame: rules:flam"),
                broken(ProblemKind.ID_UNKNOWN, "beams")
                        .change(
                                "rules/looks/ceilings/beams.yml",
                                "beams: rules:b",
                                "beams: rules:x"),
                broken(ProblemKind.STATE_UNKNOWN, "states.fire!hot")
                        .change(TestPacks.LOOK_FILE, "fire!burning", "fire!hot"),
                broken(ProblemKind.STATE_NOT_WRITTEN, "states.burning")
                        .change(TestPacks.LOOK_FILE, "fire!burning", "burning"),
                broken(ProblemKind.STATE_NOT_FOR, "states.mood!angry")
                        .change(TestPacks.LOOK_FILE, "fire!burning", "mood!angry"),
                broken(ProblemKind.FIELD_UNKNOWN, "states.fire!burning.lihgt")
                        .change(TestPacks.LOOK_FILE, "light:", "lihgt:"),
                broken(ProblemKind.FILE_WRONG_KIND, "")
                        .write("rules/art/models/table.obj", "not built"),
                broken(ProblemKind.FILE_WRONG_KIND, "")
                        .write("rules/blueprints/notes.txt", "Remember the milk"),
                broken(ProblemKind.FILE_BAD_NAME, "")
                        .write("rules/blueprints/Big Table.yml", "{ round: 1, height: 1 }"),
                broken(ProblemKind.FIELD_BAD, "size")
                        .write("rules/blueprints/table.yml", "{ size: big }"),
                broken(ProblemKind.FIELD_BAD, "round")
                        .write("rules/blueprints/mug.yml", "{ round: 0.0501, height: 1 }"),
                broken(ProblemKind.FIELD_BAD, "things.goose.at")
                        .change(TestPacks.ROOM_FILE, "[6.35, 1.205]", "[6.35, 1.2051]"),
                broken(ProblemKind.FIELD_UNKNOWN, "heigth")
                        .write(
                                "rules/blueprints/goose.yml",
                                "{ round: 0.2, height: 0.8, heigth: 3 }"),
                broken(ProblemKind.FIELD_UNKNOWN, "things.goose.facing")
                        .change(
                                TestPacks.ROOM_FILE,
                                "at: [6.35, 1.205]",
                                "at: [6.35, 1.205], facing: 3"),
                broken(ProblemKind.PACK_MISSING, "needs.rules").write("rules/pack.yml", ""),
                broken(ProblemKind.PACK_BAD_ID, "id")
                        .write(
                                "Bad Pack/pack.yml",
                                "{ id: Bad Pack, kind: ruleset, version: 1.0.0 }"),
                broken(ProblemKind.PACK_NOT_FOLDER, "id")
                        .write("other/pack.yml", "{ id: rules, kind: ruleset, version: 1.0.0 }"),
                broken(ProblemKind.PACK_BAD_VERSION, "version")
                        .write("rules/pack.yml", "{ id: rules, kind: ruleset, version: new }"),
                broken(ProblemKind.PACK_BAD_RANGE, "needs.rules")
                        .change("inn/pack.yml", ">=1 <2", "any"),
                broken(ProblemKind.PACK_WRONG_VERSION, "needs.rules")
                        .change("inn/pack.yml", ">=1 <2", ">=2"),
                broken(ProblemKind.PACK_LOOP, "needs")
                        .write(
                                "rules/pack.yml",
                                "{ id: rules, kind: ruleset, version: 1.0.0, needs: { inn: \"0.1.0\" } }"),
                broken(ProblemKind.PACK_LOOP, "needs")
                        .write(
                                "rules/pack.yml",
                                "{ id: rules, kind: ruleset, version: 1.0.0, needs: { rules: \"1.0\" } }"),
                broken(ProblemKind.PACK_NO_START, "start")
                        .change("inn/pack.yml", "start: { map: inn:room, area: corner }", ""),
                broken(ProblemKind.TURNS_MISSING, "needs").remove("rules/turns.yml"),
                broken(ProblemKind.FIELD_BAD, "climb")
                        .write("rules/turns.yml", "{ round: 6, move: 9, near: 4 }"),
                broken(ProblemKind.SIZES_BAD, "")
                        .write("rules/sizes.yml", "{ small: { up_to: 0.5, grit: 2 } }"),
                broken(ProblemKind.STAT_BAD_NAME, "height")
                        .write(
                                "rules/stats.yml",
                                "{ height: 2, toughness: 1, purse: 0, grit: { pool: true, usual: 1 } }"),
                broken(ProblemKind.STAT_BAD_NAME, "carried_toughness")
                        .change(
                                "rules/stats.yml",
                                "toughness: 1",
                                "toughness: 1\ncarried_toughness: 1"),
                broken(ProblemKind.FORMULA_NAME, "toughness")
                        .change(
                                "rules/stats.yml",
                                "toughness: 1",
                                "toughness: is(self, fire!burning)"),
                broken(ProblemKind.FORMULA_NAME, "needs[1].test")
                        .change("rules/actions/grab.yml", "carries(actor", "carries(acter"),
                broken(ProblemKind.STATE_UNKNOWN, "needs[0].test")
                        .change("rules/actions/grab.yml", "fire!burning", "fire!freezing"),
                broken(ProblemKind.MOVE_BAD, "do.move")
                        .change("rules/actions/grab.yml", "on: patient", "under: patient"),
                broken(ProblemKind.MOVE_BAD, "do.move")
                        .change("rules/actions/grab.yml", "on: patient", "on: instrument"),
                broken(ProblemKind.MOVE_NO_INSTRUMENT, "move")
                        .change("rules/actions/grab.yml", "instrument: {}\n", ""),
                broken(ProblemKind.STAT_LOOP, "grit")
                        .change("rules/stats.yml", "toughness: 1", "toughness: self.full_grit"),
                broken(ProblemKind.STAT_UNKNOWN, "properties.toughnes")
                        .change("rules/materials/stone.yml", "toughness", "toughnes"),
                broken(ProblemKind.STAT_UNKNOWN, "properties.gritt")
                        .write(
                                "rules/blueprints/ash.yml",
                                "{ round: 0.2, height: 0.02, properties: { gritt: 3 } }"),
                broken(ProblemKind.POOL_UNKNOWN, "crumbles.on.lowered")
                        .change(TestPacks.RULES_FILE, "lowered: grit", "lowered: toughness"),
                broken(ProblemKind.FORMULA_BAD, "total")
                        .change("rules/checks/luck.yml", "2d6", "2d6 +"),
                broken(ProblemKind.FORMULA_NAME, "shrugs_off.when.test")
                        .change(TestPacks.RULES_FILE, "patient.toughness", "patient.tuffness"),
                broken(ProblemKind.FORMULA_NAME, "crumbles.when.test")
                        .change(TestPacks.RULES_FILE, "patient.grit <= 0", "kick <= 0"),
                broken(ProblemKind.CHECK_NO_DEFAULT, "degrees")
                        .change("rules/checks/luck.yml", "otherwise", "total < against"),
                broken(ProblemKind.DEGREE_UNKNOWN, "then.god")
                        .change("rules/actions/kick.yml", "good:", "god:"),
                broken(ProblemKind.ACTION_OUTCOMES, "check")
                        .change("rules/actions/kick.yml", "check: rules:luck", ""),
                broken(ProblemKind.ACTION_MENU, "menu")
                        .write(
                                "rules/actions/toss.yml",
                                "{ patient: {}, menu: sometimes, do: { set_state: fire!lit } }"),
                broken(ProblemKind.ACTION_TOO_DEAR, "cost")
                        .change("rules/actions/kick.yml", "check:", "cost: 2\ncheck:"),
                broken(ProblemKind.ID_UNKNOWN, "check")
                        .change("rules/actions/kick.yml", "rules:luck", "rules:lick"),
                broken(ProblemKind.RULE_NOT_FIELDS, "hurts")
                        .write(TestPacks.RULES_FILE, "hurts: a lot"),
                broken(ProblemKind.TRIGGER_BAD, "crumbles.on")
                        .change(TestPacks.RULES_FILE, "{ lowered: grit }", "{}"),
                broken(ProblemKind.RULE_THING, "hurts.when.patient.thing")
                        .change(
                                TestPacks.RULES_FILE,
                                "{ tag: solid } }\n",
                                "{ thing: inn:room/x } }\n"),
                broken(ProblemKind.EFFECT_ONE, "crumbles.do")
                        .change(
                                TestPacks.RULES_FILE,
                                "keep: fire } }",
                                "keep: fire }, destroy: true }"),
                broken(ProblemKind.EFFECT_TO, "then.good.do.to")
                        .change("rules/actions/kick.yml", "kick: 2 }", "kick: 2 }, to: neighbor"),
                broken(ProblemKind.EFFECT_ONE, "then.good.do")
                        .change("rules/actions/kick.yml", "apply: { kick: 2 }", "to: holder"),
                broken(ProblemKind.ACTION_SELF, "self")
                        .change("rules/actions/kick.yml", "check:", "self: maybe\ncheck:"),
                broken(ProblemKind.FORMULA_NAME, "takes.rounds")
                        .change(
                                "rules/actions/kick.yml",
                                "check:",
                                "takes: { rounds: rounds }\ncheck:"),
                broken(ProblemKind.FORMULA_NAME, "crumbles.when.test")
                        .change(TestPacks.RULES_FILE, "patient.grit <= 0", "rounds > 2"),
                broken(ProblemKind.STATE_UNKNOWN, "crumbles.on.each_round")
                        .change(
                                TestPacks.RULES_FILE,
                                "{ lowered: grit }",
                                "{ each_round: fire!hot }"),
                broken(ProblemKind.STATE_UNKNOWN, "slowed")
                        .change("rules/turns.yml", "near: 4", "near: 4, slowed: { mood!sad: 0.5 }"),
                broken(ProblemKind.STATE_UNKNOWN, "helpless")
                        .change("rules/turns.yml", "near: 4", "near: 4, helpless: [mood!sad]"),
                broken(ProblemKind.STATES_UNKNOWN, "crumbles.do.replace.keep")
                        .change(TestPacks.RULES_FILE, "keep: fire", "keep: water"),
                broken(ProblemKind.PRODUCT_UNKNOWN, "crumbles.do.replace.with")
                        .change(TestPacks.RULES_FILE, "with: burnt", "with: burned"),
                broken(ProblemKind.PRODUCT_NOT_MADE, "products.burnt")
                        .change("rules/materials/wood.yml", "rules:ash", "rules:door"),
                broken(ProblemKind.PRODUCT_NOT_MADE, "crumbles.do.replace.with")
                        .change(TestPacks.RULES_FILE, "with: burnt", "with: rules:furniture"),
                broken(ProblemKind.RULES_CLASH, "shrugs_off")
                        .change(
                                TestPacks.RULES_FILE,
                                "{ tag: solid }, test",
                                "{ tag: flammable }, test"),
                broken(ProblemKind.RULE_NEVER, "hurts")
                        .change("rules/actions/kick.yml", "kick: 2", "kik: 2"),
                broken(ProblemKind.APPLY_UNANSWERED, "")
                        .change("rules/actions/kick.yml", "kick: 2", "kik: 2"),
                broken(ProblemKind.MESSAGE_MISSING, "say")
                        .change("rules/actions/kick.yml", "say: missed", "say: mised"),
                broken(ProblemKind.MESSAGE_UNUSED, "missed")
                        .change("rules/actions/kick.yml", "say: missed", "say: mised"),
                broken(ProblemKind.PACK_START_NOWHERE, "start")
                        .change("inn/pack.yml", "area: corner", "area: attic"),
                broken(ProblemKind.PACK_START_NOBODY, "start.party")
                        .change("inn/pack.yml", "area: corner", "area: corner, party: [rules:mug]"),
                broken(ProblemKind.PACK_RULESET_NEEDS, "needs")
                        .write(
                                "more/pack.yml",
                                "{ id: more, kind: expansion, version: 1.0.0, needs: { base: \"1\" } }")
                        .write("base/pack.yml", "{ id: base, kind: ruleset, version: 1.0.0 }")
                        .write(
                                "rules/pack.yml",
                                "{ id: rules, kind: ruleset, version: 1.0.0, needs: { more: \"1\" } }"),
                broken(ProblemKind.PACK_CAMPAIGN_NEEDS, "needs")
                        .change("inn/pack.yml", "needs: { rules: \">=1 <2\" }", ""),
                broken(ProblemKind.PACK_EXPANSION_NEEDS, "needs")
                        .write("road/pack.yml", "{ id: road, kind: expansion, version: 0.1.0 }"),
                broken(ProblemKind.PACK_TWO_CAMPAIGNS, "")
                        .write(
                                "two/pack.yml",
                                "{ id: two, kind: campaign, version: 1.0.0, needs: { rules: \">=1\" }, start: { map: two:x, area: y } }")
                        .write(
                                "road/pack.yml",
                                "{ id: road, kind: expansion, version: 0.1.0, needs: { inn: \">=0\", two: \">=0\" } }"),
                broken(ProblemKind.ID_UNKNOWN, "parent")
                        .write("rules/blueprints/table.yml", "parent: rules:furnitur"),
                broken(ProblemKind.ID_UNKNOWN, "products.burnt")
                        .write(
                                "rules/materials/wood.yml",
                                "{ tags: [solid, flammable], products: { burnt: rules:soot } }"),
                broken(ProblemKind.ID_UNKNOWN, "rooms.room.walls")
                        .change(TestPacks.ROOM_FILE, "rules:planks", "planks"),
                broken(ProblemKind.ID_UNKNOWN, "things.goose.is")
                        .change(TestPacks.ROOM_FILE, "rules:goose", "rules:gander"),
                broken(ProblemKind.ID_UNKNOWN, "inn:room.way_out.to")
                        .change("road/links.yml", "to: road:lane", "to: road:line"),
                broken(ProblemKind.ID_NOT_NEEDED, "things.goose.is")
                        .write("extra/pack.yml", "{ id: extra, kind: ruleset, version: 1.0.0 }")
                        .write("extra/blueprints/swan.yml", "{ round: 0.2, height: 1 }")
                        .write(
                                "road/pack.yml",
                                "{ id: road, kind: expansion, version: 0.1.0, needs: { inn: \">=0\", extra: \"1\" } }")
                        .change(TestPacks.ROOM_FILE, "rules:goose", "extra:swan"),
                broken(ProblemKind.OVERRIDE_NOT_NEEDED, "")
                        .write("rules/overrides/inn/people/cook.yml", "{ round: 0.3, height: 1 }"),
                broken(ProblemKind.OVERRIDE_NOTHING, "")
                        .write(
                                "inn/overrides/rules/blueprints/swan.yml",
                                "{ round: 0.3, height: 1 }"),
                broken(ProblemKind.OVERRIDE_TWICE, "")
                        .write(
                                "inn/overrides/rules/blueprints/ash.yml",
                                "{ round: 0.3, height: 1 }")
                        .write(
                                "road/overrides/rules/blueprints/ash.yml",
                                "{ round: 0.3, height: 1 }"),
                broken(ProblemKind.TAG_BAD, "").write("inn/tags.yml", "Big Tag:\n"),
                broken(ProblemKind.TAG_PARENT_DIFFERS, "brittle")
                        .write("inn/tags.yml", "creature:\n  brittle:\n"),
                broken(ProblemKind.TAG_UNKNOWN, "tags")
                        .write(
                                "rules/blueprints/goose.yml",
                                "{ tags: [creatur], round: 0.2, height: 0.8 }"),
                broken(ProblemKind.MATERIAL_UNKNOWN, "material")
                        .write("rules/terrain/boards.yml", "material: rules:wood"),
                broken(ProblemKind.MATERIAL_UNKNOWN, "parent")
                        .write("rules/materials/stone.yml", "parent: rock"),
                broken(ProblemKind.MATERIAL_TWICE, "")
                        .write("inn/materials/wood.yml", "tags: [solid]"),
                broken(ProblemKind.STATES_NOT_FIELDS, "fire")
                        .write("rules/states.yml", "fire: [unlit, burning]"),
                broken(ProblemKind.STATES_TWICE, "mood")
                        .write("inn/states.yml", "mood: { for: creature, states: [good, bad] }"),
                broken(ProblemKind.STATES_BAD, "mood.states")
                        .write("rules/states.yml", "mood: { for: creature, states: [calm] }"),
                broken(ProblemKind.STATE_NOT_WRITTEN, "things.mug.state")
                        .change(TestPacks.ROOM_FILE, "fire!burning", "burning"),
                broken(ProblemKind.STATE_NOT_WRITTEN, "state")
                        .write(
                                "rules/blueprints/mug.yml",
                                "{ material: wood, round: 1, height: 1, state: [burning] }"),
                broken(ProblemKind.STATE_UNKNOWN, "things.mug.state")
                        .change(TestPacks.ROOM_FILE, "fire!burning", "fire!burnin"),
                broken(ProblemKind.STATE_NOT_FOR, "things.mug.state")
                        .change(TestPacks.ROOM_FILE, "fire!burning", "mood!angry"),
                broken(ProblemKind.STATE_NOT_FOR, "state")
                        .write(
                                "rules/blueprints/goose.yml",
                                "{ tags: [creature], round: 0.2, height: 0.8, state: [fire!burning] }"),
                broken(ProblemKind.STATE_TWICE, "things.mug.state")
                        .change(TestPacks.ROOM_FILE, "fire!burning", "fire!burning, fire!unlit"),
                broken(ProblemKind.BLUEPRINT_TWICE, "")
                        .write("inn/blueprints/cook.yml", "{ round: 0.2, height: 0.8 }"),
                broken(ProblemKind.BLUEPRINT_LOOP, "parent")
                        .write(
                                "rules/blueprints/furniture.yml",
                                "{ parent: rules:table, abstract: true }"),
                broken(ProblemKind.SIZE_TWICE, "")
                        .write(
                                "rules/blueprints/mug.yml",
                                "{ round: 0.05, size: [1, 1, 1], height: 0.1 }"),
                broken(ProblemKind.SIZE_MISSING, "")
                        .write("rules/blueprints/mug.yml", "round: 0.05"),
                broken(ProblemKind.LENGTH_NOTHING, "height")
                        .write("rules/walls/planks.yml", "{ height: 0, thick: 0.2 }"),
                broken(ProblemKind.MAP_EMPTY, "").write("inn/maps/void.yml", ""),
                broken(ProblemKind.SHAPE_BOX_OR_OUTLINE, "areas.corner")
                        .change(TestPacks.ROOM_FILE, "corner: { box: [0, 0, 2, 2] }", "corner: {}"),
                broken(ProblemKind.SHAPE_FLAT, "areas.corner.box")
                        .change(TestPacks.ROOM_FILE, "[0, 0, 2, 2]", "[0, 0, 0, 2]"),
                broken(ProblemKind.SHAPE_CROSSES, "areas.corner.outline")
                        .change(
                                TestPacks.ROOM_FILE,
                                "box: [0, 0, 2, 2]",
                                "outline: [[0, 0], [2, 2], [2, 0], [0, 2]]"),
                broken(ProblemKind.LOCAL_ID_BAD, "things.The Goose")
                        .change(TestPacks.ROOM_FILE, "goose: { is", "The Goose: { is"),
                broken(ProblemKind.AREA_TWICE, "areas.room")
                        .change(TestPacks.ROOM_FILE, "corner: {", "room: {"),
                broken(ProblemKind.AREA_UNKNOWN, "anchors.street.area")
                        .change(TestPacks.ROOM_FILE, "area: room", "area: rom"),
                broken(ProblemKind.AREA_UNKNOWN, "inn:room.way_out.arrive")
                        .change("road/links.yml", "arrive: verge", "arrive: ditch"),
                broken(ProblemKind.FENCE_SHORT, "fences.short.line")
                        .change(
                                TestPacks.ROOM_FILE,
                                "things:",
                                "fences: { short: { line: [[1, 1]], walls: rules:planks } }\nthings:"),
                broken(ProblemKind.GROUND_NOT_WHOLE, "ground.from")
                        .change("road/maps/lane.yml", "[-2, 0]\n", "[-2.5, 0]\n"),
                broken(ProblemKind.GROUND_UNKNOWN, "ground.rows")
                        .change("road/maps/lane.yml", ",.^^", ",.~~"),
                broken(ProblemKind.GROUND_HEIGHT, "ground.legend.^.height")
                        .change("road/maps/lane.yml", "0.5", "0.4"),
                broken(ProblemKind.LEGEND_ONE_CHARACTER, "ground.legend.up")
                        .change("road/maps/lane.yml", "\"^\"", "up"),
                broken(ProblemKind.THING_TWICE, "things.front")
                        .change(TestPacks.ROOM_FILE, "goose: { is", "front: { is"),
                broken(ProblemKind.THING_UNKNOWN, "things.mug.on")
                        .change(TestPacks.ROOM_FILE, "on: table", "on: tabel"),
                broken(ProblemKind.THING_ABSTRACT, "things.goose.is")
                        .change(TestPacks.ROOM_FILE, "rules:goose", "rules:furniture"),
                broken(ProblemKind.OPENING_NEEDS_WIDTH, "in_walls.pane")
                        .change(TestPacks.ROOM_FILE, "rules:window", "rules:goose"),
                broken(ProblemKind.OPENING_NOT_IN_WALL, "things.goose")
                        .change(TestPacks.ROOM_FILE, "rules:goose", "rules:door"),
                broken(ProblemKind.OPENING_UNKNOWN, "anchors.street.through")
                        .change(TestPacks.ROOM_FILE, "through: front", "through: goose"),
                broken(ProblemKind.PLACE_ONE_WAY, "things.goose")
                        .change(TestPacks.ROOM_FILE, ", at: [6.35, 1.205]", ""),
                broken(ProblemKind.PLACE_ONE_WAY, "things.mug")
                        .change(TestPacks.ROOM_FILE, "on: table", "on: table, in: table"),
                broken(ProblemKind.PLACE_BELOW, "things.goose.up")
                        .change(
                                TestPacks.ROOM_FILE,
                                "at: [6.35, 1.205]",
                                "at: [6.35, 1.205], up: -1"),
                broken(ProblemKind.PLACE_OFFSET, "things.goose.offset")
                        .change(
                                TestPacks.ROOM_FILE,
                                "at: [6.35, 1.205]",
                                "at: [6.35, 1.205], offset: [1, 1]"),
                broken(ProblemKind.PLACE_UP, "things.mug.up")
                        .change(TestPacks.ROOM_FILE, "on: table", "on: table, up: 1"),
                broken(ProblemKind.HOLDER_CANNOT, "things.mug.on")
                        .change(TestPacks.ROOM_FILE, "on: table", "on: goose"),
                broken(ProblemKind.HOLDER_LOOP, "things.mug.in")
                        .change(TestPacks.ROOM_FILE, "on: table", "in: small_mug"),
                broken(ProblemKind.LINKS_NOT_FIELDS, "inn:room")
                        .write("road/links.yml", "inn:room: [street]"),
                broken(ProblemKind.LINK_AREA_OR_ANCHOR, "inn:room.way_out")
                        .change("road/links.yml", "anchor: street", "anchor: street, area: room"),
                broken(ProblemKind.ANCHOR_UNKNOWN, "inn:room.way_out.anchor")
                        .change("road/links.yml", "anchor: street", "anchor: stret"),
                broken(ProblemKind.MAP_UNREACHABLE, "").write("road/links.yml", ""),
                broken(ProblemKind.AREA_NO_FLOOR, "areas.corner")
                        .change(TestPacks.ROOM_FILE, "[0, 0, 2, 2]", "[20, 20, 22, 22]"),
                broken(ProblemKind.AREA_PAST_FLOOR, "areas.corner")
                        .change(TestPacks.ROOM_FILE, "[0, 0, 2, 2]", "[-2, 0, 2, 2]"),
                broken(ProblemKind.WALLS_DIFFER, "rooms.second")
                        .change(
                                TestPacks.ROOM_FILE,
                                "in_walls:",
                                "  second: { box: [0, 6, 8, 9], floor: rules:boards, walls: rules:bricks }\nin_walls:"),
                broken(ProblemKind.OPENING_OFF_WALL, "in_walls.front")
                        .change(TestPacks.ROOM_FILE, "at: [8, 3]", "at: [7.9, 3]"),
                broken(ProblemKind.OPENING_TOO_WIDE, "in_walls.front")
                        .change(TestPacks.ROOM_FILE, "at: [8, 3]", "at: [8, 0.4]"),
                broken(ProblemKind.OPENING_TOO_HIGH, "in_walls.pane")
                        .write("rules/blueprints/window.yml", "{ width: 1, height: 1, up: 2 }"),
                broken(ProblemKind.OPENINGS_OVERLAP, "in_walls.pane")
                        .change(TestPacks.ROOM_FILE, "at: [2, 0]", "at: [8, 3.9]"),
                broken(ProblemKind.THING_NO_FLOOR, "things.goose")
                        .change(TestPacks.ROOM_FILE, "[6.35, 1.205]", "[20, 20]"),
                broken(ProblemKind.THING_IN_WALL, "things.goose")
                        .change(TestPacks.ROOM_FILE, "[6.35, 1.205]", "[7.75, 1]"),
                broken(ProblemKind.THING_IN_WALL, "things.goose")
                        .change(TestPacks.ROOM_FILE, "[6.35, 1.205]", "[2, 0.2]"),
                broken(ProblemKind.THINGS_OVERLAP, "things.goose")
                        .change(TestPacks.ROOM_FILE, "[6.35, 1.205]", "[4.6, 2.9]"),
                broken(ProblemKind.THING_IN_CEILING, "things.goose")
                        .change(
                                TestPacks.ROOM_FILE,
                                "at: [6.35, 1.205]",
                                "at: [6.35, 1.205], up: 2"),
                broken(ProblemKind.THING_HANGS_OFF, "things.mug")
                        .change(TestPacks.ROOM_FILE, "[0.5, 0.25]", "[0.5, 0.6]"),
                broken(ProblemKind.RULESET_SETTING, "")
                        .write("rules/people/king.yml", "{ round: 0.3, height: 1.7 }"),
                broken(ProblemKind.NAME_MISSING, "things.cook")
                        .change("inn/lang/en/names.yml", "things: { cook: { name: cook } }", ""),
                broken(ProblemKind.NAME_MISSING, "areas.room.corner")
                        .change("inn/lang/en/names.yml", ", corner: { name: corner }", ""),
                broken(ProblemKind.NAME_MISSING, "pack")
                        .change("road/lang/en/names.yml", "pack: { name: The Road }", ""),
                broken(ProblemKind.NAME_UNUSED, "things.cok")
                        .change(
                                "inn/lang/en/names.yml",
                                "{ cook: {",
                                "{ cok: { name: x }, cook: {"),
                broken(ProblemKind.NAME_UNUSED, "on_maps.room.back")
                        .change("inn/lang/en/names.yml", "front: {", "back: {"),
                broken(ProblemKind.FACT_UNKNOWN, "things.goose.description.lines[1].when")
                        .change(TestPacks.DESCRIPTIONS_FILE, "mood!angry", "mood!cross"),
                broken(ProblemKind.FACT_UNKNOWN, "things.goose.description.lines[1].when")
                        .change(TestPacks.DESCRIPTIONS_FILE, "new:wears", "new:wears:crown"),
                broken(ProblemKind.FACT_UNKNOWN, "mood!cross")
                        .change("rules/lang/en/remarks.yml", "mood!angry", "mood!cross"),
                broken(ProblemKind.LINE_NEVER, "things.goose.description.lines[1]")
                        .change(TestPacks.DESCRIPTIONS_FILE, "mood!angry", "mood!angry, mood!calm"),
                broken(ProblemKind.LINE_NEVER, "things.goose.description.lines[1]")
                        .change(
                                TestPacks.DESCRIPTIONS_FILE,
                                "\"new:wears\"",
                                "\"new:wears\", \"gone:wears\""),
                broken(ProblemKind.LINE_NOT_FOR, "things.goose.description.lines[1]")
                        .change(TestPacks.DESCRIPTIONS_FILE, "mood!angry", "fire!burning"),
                broken(ProblemKind.POOL_NO_DEFAULT, "things.goose.description")
                        .change(TestPacks.DESCRIPTIONS_FILE, "        - \"A goose.\"\n", ""),
                broken(ProblemKind.POOL_UNUSED, "things.gose")
                        .change(TestPacks.DESCRIPTIONS_FILE, "goose:", "gose:"),
                broken(ProblemKind.POOL_NO_NOTE, "things.goose.description")
                        .change(
                                TestPacks.DESCRIPTIONS_FILE,
                                "      note: Looking at the goose.\n",
                                ""),
                broken(ProblemKind.LINE_BAD, "things.goose.description.lines[0]")
                        .change(TestPacks.DESCRIPTIONS_FILE, "\"A goose.\"", "[A goose]"),
                broken(ProblemKind.LINE_HOLE, "things.goose.description.lines[0]")
                        .change(TestPacks.DESCRIPTIONS_FILE, "A goose.", "A {gose}."),
                broken(ProblemKind.LINE_HOLE, "missed.lines[0]")
                        .change("rules/lang/en/messages.yml", "{Who}", "{the_whom}"),
                broken(ProblemKind.LINE_HOLE, "mood!angry")
                        .change("rules/lang/en/remarks.yml", "{is} angry", "{is:who} angry"),
                broken(ProblemKind.LINE_HOLE, "facts.grit")
                        .change(TestPacks.INFO_WORDS_FILE, "\"{grit}\"", "\"{the_grid}\""),
                broken(ProblemKind.GAME_MESSAGE_MISSING, "").remove(TestPacks.GAME_FILE),
                broken(ProblemKind.MESSAGE_UNUSED, "look.plane")
                        .change(TestPacks.GAME_FILE, "look.plain", "look.plane"),
                broken(ProblemKind.TEXT_UNKNOWN, "things.mug.taste")
                        .change(TestPacks.TEXTS_FILE, "flavor_text:", "taste:"),
                broken(ProblemKind.TEXT_UNKNOWN, "things.mug.initial")
                        .change(TestPacks.TEXTS_FILE, "flavor_text:", "initial:"),
                broken(ProblemKind.TEXT_MISSING, "things.mug.description")
                        .remove(TestPacks.TEXTS_FILE),
                broken(ProblemKind.INFO_MISSING, "")
                        .change(TestPacks.INFO_WORDS_FILE, "fancy: { name: fancy }, ", ""),
                broken(ProblemKind.INFO_MISSING, "").remove(TestPacks.INFO_WORDS_FILE),
                broken(ProblemKind.INFO_UNUSED, "facts.grid")
                        .change(TestPacks.INFO_WORDS_FILE, "grit: { name", "grid: { name"),
                broken(ProblemKind.LABEL_MISSING, "")
                        .change(
                                TestPacks.ACTIONS_FILE,
                                "  grab: { name: Grab, text: Grab it. }\n",
                                ""),
                broken(ProblemKind.LABEL_MISSING, "").remove(TestPacks.ACTIONS_FILE),
                broken(ProblemKind.LABEL_UNUSED, "actions.kiss")
                        .change(TestPacks.ACTIONS_FILE, "kick: {", "kiss: {"),
                broken(ProblemKind.LABEL_UNUSED, "commands.jump")
                        .change(TestPacks.ACTIONS_FILE, "follow: {", "jump: {"),
                broken(ProblemKind.LABEL_UNUSED, "degrees.awful")
                        .change(TestPacks.ACTIONS_FILE, "bad: Missed", "awful: Missed"),
                broken(ProblemKind.LABEL_UNUSED, "adds.fortune")
                        .change(TestPacks.ACTIONS_FILE, "luck: Good luck", "fortune: Good luck"),
                broken(ProblemKind.LABEL_MISSING, "")
                        .change(TestPacks.ACTIONS_FILE, ", luck: Good luck", ""),
                broken(ProblemKind.FORMULA_NAME, "adds.luck")
                        .change("rules/checks/effort.yml", "luck: 2", "luck: patient.fortune"),
                broken(ProblemKind.FORMULA_NAME, "health.pool")
                        .change(
                                TestPacks.INFO_FILE,
                                "items:",
                                "health: { pool: gut, say: missed }\nitems:"),
                broken(ProblemKind.STATE_UNKNOWN, "dangers")
                        .change(TestPacks.INFO_FILE, "items:", "dangers: [fire!warm]\nitems:"),
                broken(ProblemKind.FORMULA_NAME, "facts.grit.numbers.grit")
                        .change(TestPacks.INFO_FILE, "number: grit", "number: grid"),
                broken(ProblemKind.TAG_UNKNOWN, "facts.sort.otherwise")
                        .change(TestPacks.INFO_FILE, "otherwise: plain", "otherwise: plane"),
                broken(ProblemKind.REMARK_MISSING, "mood!angry")
                        .change(
                                "rules/lang/en/remarks.yml",
                                "mood!angry: { lines: [\"{It} {is} angry.\"] }",
                                ""));
    }

    private static List<Problem> check(TestPacks packs) {
        final PackLibrary library = packs.library();
        return PackChecker.check(library, library.packs().keySet()).all();
    }

    /** The packs the others are made from have nothing wrong with them. */
    @Test
    void goodPacksHaveNoProblems() {
        assertEquals(List.of(), check(new TestPacks(folder)));
    }

    /**
     * Each problem is found, where it is, and with a message that has all of its values.
     *
     * @param broken How to break the packs.
     */
    @ParameterizedTest
    @MethodSource("brokenPacks")
    void problemsAreFound(Broken broken) {
        final TestPacks packs = new TestPacks(folder);
        broken.steps.forEach(step -> step.accept(packs));
        final List<Problem> found = check(packs);
        assertTrue(
                found.stream()
                        .anyMatch(
                                problem ->
                                        problem.kind() == broken.kind
                                                && problem.field().equals(broken.field)),
                () -> "Only found " + found);
        for (Problem problem : found) {
            assertFalse(problem.toString().contains("{}"), problem::toString);
        }
    }

    /**
     * One mistake doesn't lead to a flood of messages about whatever uses the broken thing.
     *
     * @param broken How to break the packs.
     */
    @ParameterizedTest
    @MethodSource("brokenPacks")
    void oneMistakeGivesFewMessages(Broken broken) {
        final TestPacks packs = new TestPacks(folder);
        broken.steps.forEach(step -> step.accept(packs));
        final List<Problem> found = check(packs);
        assertTrue(found.size() <= 4, () -> found.size() + " problems: " + found);
    }

    /** Every kind of problem is in the list above, or says why not. */
    @Test
    void everyKindOfProblemIsTested() {
        final Set<ProblemKind> left = EnumSet.allOf(ProblemKind.class);
        left.removeAll(ELSEWHERE);
        brokenPacks().forEach(broken -> left.remove(broken.kind));
        assertEquals(Set.of(), left);
    }

    /** Messages about names that don't exist list the ones that would do there. */
    @Test
    void messagesListWhatWouldDo() {
        final TestPacks packs =
                new TestPacks(folder)
                        .change(TestPacks.ROOM_FILE, "turn: 90", "trun: 90")
                        .change(TestPacks.ROOM_FILE, "fire!burning", "fire!burnin")
                        .change("road/maps/lane.yml", "height: 0.5", "heigth: 0.5");
        final List<String> messages = check(packs).stream().map(Problem::toString).toList();
        assertEquals(3, messages.size(), messages::toString);
        assertTrue(messages.stream().anyMatch(message -> message.contains("fire!burning, ")));
        assertTrue(messages.stream().anyMatch(message -> message.contains(", turn,")));
        assertTrue(messages.stream().anyMatch(message -> message.contains(": terrain, height")));
    }

    /** If two folders have the same pack, the first is used. */
    @Test
    void aPackCanOnlyBeInOnePlace() {
        new TestPacks(folder.resolve("shipped"));
        new TestPacks(folder.resolve("own"));
        final PackLibrary library =
                PackLibrary.find(
                        List.of(
                                folder.resolve("shipped"),
                                folder.resolve("own"),
                                folder.resolve("none")));
        assertEquals(3, library.packs().size());
        assertTrue(
                library.pack("inn").orElseThrow().folder().startsWith(folder.resolve("shipped")));
        assertEquals(
                List.of(ProblemKind.PACK_TWICE, ProblemKind.PACK_TWICE, ProblemKind.PACK_TWICE),
                library.problems().all().stream().map(Problem::kind).toList());
    }
}
