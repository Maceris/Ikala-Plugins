package com.ikalagaming.rpg.client;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Quest;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Puts the conversations in earshot and the quests into words. */
@RequiredArgsConstructor
final class Conversations {
    private final LoadedPacks packs;
    private final Narration narration;

    /** The conversations by who talks. */
    private final Map<ThingId, Conversation> all = new LinkedHashMap<>();

    /** Those where the last word was the character's own, which leaves nothing to read. */
    private final Set<ThingId> answered = new HashSet<>();

    /** The quests, or null before the server said. */
    private List<Task> tasks;

    /**
     * Take in something that was said.
     *
     * @param said What.
     * @param known What the player knows.
     * @return How to write it, each with whoever says it.
     */
    List<Line> hear(@NonNull ToClient.Said said, @NonNull Known known) {
        final List<Line> out = new ArrayList<>();
        final List<Narration.Speech> aloud = narration.speak(said, known);
        if (DialogRunner.found(said.name()) != null) {
            // What is said is the answer, so without this nobody would know the question
            out.add(picked(said, known));
        }
        for (Narration.Speech one : aloud) {
            out.add(line(MessageIds.TALK_SAID, one.who(), one.text(), known));
        }
        final Dialog<?, ?> dialog = packs.talks().dialogs().get(said.dialog());
        if (aloud.isEmpty() && dialog.replies().containsKey(said.name())) {
            // Everyone who listens should know what the next line is the answer to
            out.add(picked(said, known));
            answered.add(said.who());
        } else {
            answered.remove(said.who());
        }
        final Conversation before = all.get(said.who());
        final Conversation now =
                before == null || before.isOver() || !before.with().equals(said.with())
                        ? Conversation.begin(said.who(), said.with())
                        : before;
        all.put(said.who(), now.with(out.stream().map(Line::text).toList()));
        return out;
    }

    private Line picked(@NonNull ToClient.Said said, @NonNull Known known) {
        return line(
                MessageIds.TALK_PICKED,
                said.who(),
                narration.pick(said.dialog(), said.name()),
                known);
    }

    /**
     * Take in how something went that was tried by answering.
     *
     * @param who The character who tried it.
     * @param text What to write about it.
     */
    void add(@NonNull ThingId who, @NonNull String text) {
        all.computeIfPresent(who, (id, one) -> one.with(List.of(text)));
        answered.remove(who);
    }

    private Line line(
            @NonNull String message, ThingId who, @NonNull String text, @NonNull Known known) {
        final ThingId speaker = who == null ? new ThingId("", "") : who;
        return new Line(
                narration.say(
                        message, known, Map.of(MessageIds.THING, speaker, MessageIds.WORDS, text)),
                Line.Kind.SPEECH,
                who == null ? List.of() : List.of(who),
                null);
    }

    /**
     * Take in which conversations there are.
     *
     * @param talks They, with what can be answered.
     * @param known What the player knows.
     * @param own The characters of the player.
     * @return Those of the player's own characters where there is something new to answer.
     */
    List<Conversation> update(
            @NonNull List<ToClient.Talk> talks, @NonNull Known known, @NonNull List<ThingId> own) {
        final List<Conversation> out = new ArrayList<>();
        final List<ThingId> going = talks.stream().map(ToClient.Talk::who).toList();
        all.keySet()
                .removeIf(
                        who ->
                                !going.contains(who)
                                        && (!own.contains(who) || answered.contains(who)));
        all.replaceAll((who, one) -> going.contains(who) || one.isOver() ? one : one.over());
        for (ToClient.Talk talk : talks) {
            final Conversation before = all.get(talk.who());
            final List<Conversation.Answer> answers =
                    talk.offers().stream().map(offer -> answer(talk, offer, known)).toList();
            final Conversation now =
                    (before == null || !before.with().equals(talk.with())
                                    ? Conversation.begin(talk.who(), talk.with())
                                    : before)
                            .answered(talk.number(), answers, menus(talk, known), talk.rolling());
            all.put(talk.who(), now);
            if (own.contains(talk.who())
                    && !answers.isEmpty()
                    && (before == null
                            || before.number() != now.number()
                            || !before.offered().equals(now.offered()))) {
                out.add(now);
            }
        }
        return out;
    }

    private Conversation.Answer answer(
            @NonNull ToClient.Talk talk, @NonNull ToClient.Offer offer, @NonNull Known known) {
        final String text = narration.pick(talk.dialog(), offer.reply());
        final String reason = offer.locked() == null ? null : reason(offer.locked(), talk, known);
        final Conversation.Check check =
                offer.attempt() == null ? null : check(talk, offer.attempt(), known);
        return new Conversation.Answer(
                offer.reply(),
                text,
                shown(text, offer.price(), reason, check, known),
                narration.alsoPicked(talk.dialog(), offer.reply()),
                reason,
                check,
                offer.menu() == null ? Conversation.NO_MENU : offer.menu(),
                false);
    }

    /** What opens the menus of a conversation, and what closes them. */
    private Map<String, Conversation.Answer> menus(
            @NonNull ToClient.Talk talk, @NonNull Known known) {
        final Map<String, Conversation.Answer> out = new HashMap<>();
        for (ToClient.Offer offer : talk.offers()) {
            if (offer.menu() != null) {
                out.computeIfAbsent(
                        offer.menu(),
                        name ->
                                menu(
                                        name,
                                        narration.pick(talk.dialog(), name),
                                        narration.alsoPicked(talk.dialog(), name)));
            }
        }
        out.put(
                Conversation.NO_MENU,
                menu(
                        Conversation.NO_MENU,
                        narration.say(MessageIds.TALK_BACK, known, Map.of()),
                        List.of()));
        return out;
    }

    private static Conversation.Answer menu(
            @NonNull String name, @NonNull String text, @NonNull List<String> also) {
        return new Conversation.Answer(
                name, text, text, also, null, null, Conversation.NO_MENU, true);
    }

    /**
     * Open a menu of a conversation, or close the one that is open.
     *
     * @param who The character who talks.
     * @param menu The name of the menu, or {@link Conversation#NO_MENU}.
     * @return The conversation then.
     */
    Conversation open(@NonNull ThingId who, @NonNull String menu) {
        return all.computeIfPresent(who, (id, one) -> one.open(menu));
    }

    /**
     * Take in what someone said without being spoken to.
     *
     * @param barked What.
     * @param known What the player knows.
     * @return How to write it, each with whoever says it.
     */
    List<Line> hear(@NonNull ToClient.Barked barked, @NonNull Known known) {
        return narration.remark(barked, known).stream()
                .map(one -> line(MessageIds.TALK_SAID, one.who(), one.text(), known))
                .toList();
    }

    private String shown(
            @NonNull String text,
            int price,
            String reason,
            Conversation.Check check,
            @NonNull Known known) {
        String out = text;
        if (price > 0) {
            out =
                    narration.say(
                            MessageIds.TALK_PRICE,
                            known,
                            Map.of(
                                    MessageIds.WORDS,
                                    out,
                                    MessageIds.MONEY,
                                    new Narration.Money(price)));
        }
        if (reason != null) {
            return narration.say(
                    MessageIds.TALK_LOCKED,
                    known,
                    Map.of(MessageIds.WORDS, out, MessageIds.REASON, reason));
        }
        if (check == null || check.trial() == null || check.trial().chance() == null) {
            return out;
        }
        return narration.say(
                MessageIds.TALK_CHECK,
                known,
                Map.of(
                        MessageIds.WORDS,
                        out,
                        MessageIds.SKILL,
                        check.skill(),
                        MessageIds.AGAINST,
                        (int) check.trial().chance().against(),
                        MessageIds.CHANCE,
                        check.trial().chance().percent()));
    }

    private String reason(
            @NonNull String message, @NonNull ToClient.Talk talk, @NonNull Known known) {
        return narration.say(
                message, known, Map.of(MessageIds.WHO, talk.who(), MessageIds.THING, talk.with()));
    }

    private Conversation.Check check(
            @NonNull ToClient.Talk talk, @NonNull ToClient.Attempt attempt, @NonNull Known known) {
        final List<String> notes = new ArrayList<>();
        attempt.helps().forEach(one -> notes.add(note(MessageIds.TALK_EASIER, one, talk, known)));
        attempt.hurts().forEach(one -> notes.add(note(MessageIds.TALK_HARDER, one, talk, known)));
        return new Conversation.Check(
                narration.skill(attempt.skill()), notes, KnownWorld.trial(packs, attempt));
    }

    private String note(
            @NonNull String message,
            @NonNull String why,
            @NonNull ToClient.Talk talk,
            @NonNull Known known) {
        return narration.say(message, known, Map.of(MessageIds.REASON, reason(why, talk, known)));
    }

    /**
     * The answers of a conversation as one text, with their numbers.
     *
     * @param about The conversation.
     * @param known What the player knows.
     * @return The text.
     */
    String written(@NonNull Conversation about, @NonNull Known known) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < about.answers().size(); ++i) {
            final Conversation.Answer answer = about.answers().get(i);
            out.append(i == 0 ? "  " : "\n  ").append(i + 1).append(". ").append(answer.shown());
            if (answer.reason() == null && answer.check() != null) {
                answer.check().notes().forEach(note -> out.append("\n     ").append(note));
            }
        }
        return out.toString();
    }

    /**
     * The conversation of a character, whether or not it is over.
     *
     * @param who The character.
     * @return It, or null if there is none.
     */
    Conversation of(@NonNull ThingId who) {
        return all.get(who);
    }

    /**
     * Forget a conversation.
     *
     * @param who The character who talked.
     */
    void forget(@NonNull ThingId who) {
        all.remove(who);
    }

    /**
     * Every conversation there is something to read of.
     *
     * @return They.
     */
    List<Conversation> all() {
        return List.copyOf(all.values());
    }

    /**
     * Take in how far the quests are.
     *
     * @param quests The quests.
     * @return Those with news. When the server tells them for the first time, that is none.
     */
    List<Task> update(@NonNull List<ToClient.QuestState> quests) {
        final List<Task> before = tasks;
        tasks =
                quests.stream()
                        .map(
                                one ->
                                        new Task(
                                                one.quest(),
                                                one.state(),
                                                narration.quest(one.quest(), Quest.NAME),
                                                narration.quest(one.quest(), one.state()),
                                                one.before().stream()
                                                        .map(
                                                                state ->
                                                                        narration.quest(
                                                                                one.quest(), state))
                                                        .toList(),
                                                one.of(),
                                                Quest.COMPLETED.equals(one.state())
                                                        || Quest.BOTCHED.equals(one.state())))
                        .toList();
        return before == null
                ? List.of()
                : tasks.stream().filter(task -> !before.contains(task)).toList();
    }

    /**
     * What there is to say about a quest.
     *
     * @param task The quest.
     * @param known What the player knows.
     * @return The text.
     */
    String written(@NonNull Task task, @NonNull Known known) {
        return narration.say(
                MessageIds.QUEST_NEWS,
                known,
                Map.of(MessageIds.TITLE, task.title(), MessageIds.WORDS, task.text()));
    }

    /**
     * Everything there is to say about a quest, from when it began.
     *
     * @param task The quest.
     * @param known What the player knows.
     * @return The text.
     */
    String told(@NonNull Task task, @NonNull Known known) {
        final List<String> all = new ArrayList<>(task.before());
        all.add(task.text());
        return narration.say(
                MessageIds.QUEST_NEWS,
                known,
                Map.of(MessageIds.TITLE, task.title(), MessageIds.WORDS, String.join("\n  ", all)));
    }

    /**
     * The quests.
     *
     * @return They, in the order they came up.
     */
    List<Task> tasks() {
        return tasks == null ? List.of() : tasks;
    }
}
