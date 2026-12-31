package com.ikalagaming.rpg.server;

import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.Talks;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a save holds beside the state of the maps, as {@link RecordTrees} writes it.
 *
 * @param session What there is one of.
 * @param encounters The encounters.
 * @param rolls Where the dice are.
 * @param characters The characters that are in the party or have something to do.
 * @param clocks How long things have been in their states.
 * @param accounts Who has ever joined over a network.
 * @param story What everyone remembers together, or null if that is nothing.
 * @param memories What characters remember alone.
 * @param money What those have who have more or less money than they started with.
 * @param attitudes What people think of each other.
 * @param remarks What people said without being spoken to.
 * @param guards What those have noticed who mind the party being somewhere.
 * @param scripts The scripts that run, or null if none ever did.
 */
record SavedGame(
        @NonNull Session session,
        @NonNull Encounters encounters,
        @NonNull Rolls rolls,
        @NonNull List<SavedCharacter> characters,
        @NonNull List<SavedClocks> clocks,
        @NonNull List<Accounts.Account> accounts,
        SavedMemory story,
        @NonNull List<SavedMemory> memories,
        @NonNull List<SavedMoney> money,
        @NonNull List<SavedAttitude> attitudes,
        @NonNull List<SavedRemarks> remarks,
        @NonNull List<SavedGuard> guards,
        Running.All scripts) {

    /** Makes the lists unchangeable. */
    SavedGame {
        characters = List.copyOf(characters);
        clocks = List.copyOf(clocks);
        accounts = List.copyOf(accounts);
        memories = List.copyOf(memories);
        money = List.copyOf(money);
        attitudes = List.copyOf(attitudes);
        remarks = List.copyOf(remarks);
        guards = List.copyOf(guards);
    }

    /**
     * What someone thinks of someone else.
     *
     * @param who Who.
     * @param whom Of whom.
     * @param attitude The number for it.
     */
    record SavedAttitude(@NonNull ThingId who, @NonNull ThingId whom, int attitude) {}

    /**
     * What someone said without being spoken to.
     *
     * @param who Who.
     * @param remarks What.
     */
    record SavedRemarks(@NonNull ThingId who, @NonNull Remarks remarks) {}

    /**
     * What someone has noticed who minds the party being somewhere.
     *
     * @param who Who.
     * @param guard What.
     */
    record SavedGuard(@NonNull ThingId who, @NonNull Guard guard) {}

    /**
     * How much money someone has.
     *
     * @param who What they are called.
     * @param amount The amount, in the smallest coin.
     */
    record SavedMoney(@NonNull ThingId who, int amount) {}

    /**
     * What is remembered.
     *
     * @param who The character, or null for everyone together.
     * @param quests The quests.
     * @param facts The IDs of what packs have them remember.
     * @param heard What was said in their conversations.
     * @param introduced Whom they know by name.
     */
    record SavedMemory(
            ThingId who,
            @NonNull List<SavedQuest> quests,
            @NonNull List<String> facts,
            @NonNull List<Memory.Heard> heard,
            @NonNull List<ThingId> introduced) {
        /** Makes the lists unchangeable. */
        SavedMemory {
            quests = List.copyOf(quests);
            facts = List.copyOf(facts);
            heard = List.copyOf(heard);
            introduced = List.copyOf(introduced);
        }

        private static SavedMemory of(ThingId who, @NonNull Memory memory) {
            return new SavedMemory(
                    who,
                    memory.quests().entrySet().stream()
                            .map(one -> new SavedQuest(one.getKey(), one.getValue()))
                            .toList(),
                    List.copyOf(memory.facts()),
                    List.copyOf(memory.heard()),
                    List.copyOf(memory.introduced()));
        }

        /** This without what the packs no longer have. */
        private Memory restore(@NonNull Talks talks) {
            final Map<String, Memory.Progress> known = new LinkedHashMap<>();
            for (SavedQuest one : quests) {
                final Quest quest = talks.quests().get(one.quest());
                if (quest != null && quest.states().contains(one.progress().state())) {
                    final List<String> past = new ArrayList<>(one.progress().past());
                    past.retainAll(quest.states());
                    known.put(
                            one.quest(),
                            new Memory.Progress(
                                    one.progress().state(), one.progress().isAchieved(), past));
                }
            }
            final Set<String> remembered = new LinkedHashSet<>(facts);
            remembered.retainAll(talks.memories().keySet());
            return new Memory(
                    known, remembered, new LinkedHashSet<>(heard), new LinkedHashSet<>(introduced));
        }
    }

    /**
     * How far a quest is.
     *
     * @param quest The ID of the quest.
     * @param progress How far it is.
     */
    record SavedQuest(@NonNull String quest, @NonNull Memory.Progress progress) {}

    /**
     * How long a thing has been in its states.
     *
     * @param what What it is called.
     * @param states For each state that counts.
     */
    record SavedClocks(@NonNull ThingId what, @NonNull List<SavedClock> states) {
        /** Makes the list unchangeable. */
        SavedClocks {
            states = List.copyOf(states);
        }
    }

    /**
     * How long a thing has been in a state.
     *
     * @param state The state as written.
     * @param steps For how many steps of time.
     */
    record SavedClock(@NonNull String state, int steps) {}

    /**
     * A character.
     *
     * @param who What it is called.
     * @param control Who is in charge of it, or null.
     * @param orders What it has to do.
     * @param turns That it takes turns, or null.
     * @param rest For how many steps of time it can't do the next thing.
     * @param work What it has begun and not finished, or null.
     * @param known What it knows.
     * @param talk The conversation it has, or null.
     * @param foe Whom it attacks, or null.
     */
    record SavedCharacter(
            @NonNull ThingId who,
            Control control,
            @NonNull Orders orders,
            InTurns turns,
            int rest,
            Work work,
            @NonNull List<Knowledge.Known> known,
            Talk talk,
            Foe foe) {
        /** Makes the list unchangeable. */
        SavedCharacter {
            known = List.copyOf(known);
        }
    }

    /**
     * Gather what to save.
     *
     * @param state The playthrough.
     * @param surroundings Sorts things.
     * @return What to save.
     */
    static SavedGame of(@NonNull GameState state, @NonNull Surroundings surroundings) {
        final List<SavedCharacter> characters = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.ORDERS))) {
            final Rest rest = state.get(Parts.REST, who);
            characters.add(
                    new SavedCharacter(
                            surroundings.id(who),
                            state.get(Parts.CONTROL, who),
                            state.get(Parts.ORDERS, who),
                            state.get(Parts.IN_TURNS, who),
                            rest == null ? 0 : rest.steps(),
                            state.get(Parts.WORK, who),
                            List.copyOf(state.get(Parts.KNOWLEDGE, who).things().values()),
                            state.get(Parts.TALK, who),
                            state.get(Parts.FOE, who)));
        }
        final List<SavedClocks> clocks = new ArrayList<>();
        for (long thing : surroundings.sorted(state.having(Parts.CLOCKS))) {
            clocks.add(
                    new SavedClocks(
                            surroundings.id(thing),
                            state.get(Parts.CLOCKS, thing).steps().entrySet().stream()
                                    .map(one -> new SavedClock(one.getKey(), one.getValue()))
                                    .toList()));
        }
        final List<SavedMemory> memories = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.MEMORY))) {
            memories.add(SavedMemory.of(surroundings.id(who), state.get(Parts.MEMORY, who)));
        }
        final List<SavedMoney> money = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.MONEY))) {
            money.add(new SavedMoney(surroundings.id(who), state.get(Parts.MONEY, who).amount()));
        }
        final List<SavedAttitude> attitudes = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.ATTITUDES))) {
            state.get(Parts.ATTITUDES, who)
                    .of()
                    .forEach(
                            (whom, attitude) ->
                                    attitudes.add(
                                            new SavedAttitude(
                                                    surroundings.id(who), whom, attitude)));
        }
        final List<SavedRemarks> remarks = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.REMARKS))) {
            remarks.add(new SavedRemarks(surroundings.id(who), state.get(Parts.REMARKS, who)));
        }
        final List<SavedGuard> guards = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.GUARD))) {
            guards.add(new SavedGuard(surroundings.id(who), state.get(Parts.GUARD, who)));
        }
        final Memory story = state.shared(Parts.STORY);
        return new SavedGame(
                state.shared(Parts.SESSION),
                state.shared(Parts.ENCOUNTERS),
                state.shared(Parts.ROLLS),
                characters,
                clocks,
                state.shared(Parts.ACCOUNTS).all(),
                story == null ? null : SavedMemory.of(null, story),
                memories,
                money,
                attitudes,
                remarks,
                guards,
                state.shared(Parts.SCRIPTS));
    }

    /**
     * Put what was saved into a playthrough. Characters and things that later versions of the packs
     * no longer have are left out.
     *
     * @param state The playthrough.
     */
    void restore(@NonNull GameState state) {
        state.share(Parts.SESSION, session);
        state.share(Parts.ENCOUNTERS, encounters);
        state.share(Parts.ROLLS, rolls);
        state.share(Parts.ACCOUNTS, new Accounts(accounts));
        final Talks talks = state.getPacks().talks();
        if (story != null) {
            state.share(Parts.STORY, story.restore(talks));
        }
        for (SavedMemory one : memories) {
            state.find(one.who())
                    .ifPresent(who -> state.attach(Parts.MEMORY, who, one.restore(talks)));
        }
        for (SavedMoney one : money) {
            state.find(one.who())
                    .ifPresent(who -> state.attach(Parts.MONEY, who, new Purse(one.amount())));
        }
        for (SavedAttitude one : attitudes) {
            state.find(one.who())
                    .ifPresent(
                            who -> {
                                final Attitudes before = state.get(Parts.ATTITUDES, who);
                                state.attach(
                                        Parts.ATTITUDES,
                                        who,
                                        (before == null ? Attitudes.NONE : before)
                                                .with(one.whom(), one.attitude()));
                            });
        }
        for (SavedRemarks one : remarks) {
            state.find(one.who()).ifPresent(who -> state.attach(Parts.REMARKS, who, one.remarks()));
        }
        for (SavedGuard one : guards) {
            state.find(one.who()).ifPresent(who -> state.attach(Parts.GUARD, who, one.guard()));
        }
        if (scripts != null) {
            state.share(Parts.SCRIPTS, scripts);
        }
        for (SavedClocks one : clocks) {
            final SortedMap<String, Integer> steps = new TreeMap<>();
            one.states().forEach(clock -> steps.put(clock.state(), clock.steps()));
            state.find(one.what())
                    .ifPresent(thing -> state.attach(Parts.CLOCKS, thing, new Clocks(steps)));
        }
        for (SavedCharacter character : characters) {
            final OptionalLong found = state.find(character.who());
            if (found.isEmpty()) {
                continue;
            }
            final long who = found.getAsLong();
            state.attach(Parts.ORDERS, who, character.orders());
            final Map<ThingId, Knowledge.Known> known = new LinkedHashMap<>();
            for (Knowledge.Known one : character.known()) {
                final ThingView view = one.view();
                if (state.getPacks().maps().containsKey(view.at().map())
                        && state.getPacks()
                                .definitions()
                                .blueprints()
                                .containsKey(view.blueprint())) {
                    known.put(view.id(), one);
                }
            }
            state.attach(Parts.KNOWLEDGE, who, new Knowledge(known));
            if (character.rest() > 0) {
                state.attach(Parts.REST, who, new Rest(character.rest()));
            }
            if (character.work() != null) {
                state.attach(Parts.WORK, who, character.work());
            }
            if (character.talk() != null
                    && new DialogRunner<>(talks.dialogs()).has(character.talk().place())) {
                state.attach(Parts.TALK, who, character.talk());
            }
            if (character.foe() != null) {
                state.attach(Parts.FOE, who, character.foe());
            }
            if (character.control() != null) {
                state.attach(Parts.CONTROL, who, character.control());
            }
            if (character.turns() != null
                    && encounters.all().stream()
                            .anyMatch(one -> one.id() == character.turns().encounter())) {
                state.attach(Parts.IN_TURNS, who, character.turns());
            }
        }
    }
}
