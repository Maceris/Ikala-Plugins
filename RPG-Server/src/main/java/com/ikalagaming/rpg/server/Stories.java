package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Owner;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.Talks;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ToLongFunction;

/** Keeps quests, and what characters and the party remember. */
@RequiredArgsConstructor
final class Stories {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** The party. */
    private final Party party;

    /** Answers what conversations and quests ask. */
    private final class Asked extends Names {

        /** Whose own quests and memories count, or {@link #NOBODY}. */
        private final long self;

        Asked(long self, @NonNull ToLongFunction<String> roles) {
            super(Stories.this.state, roles, Map.of());
            this.self = self;
        }

        @Override
        public boolean carriesKind(@NonNull String holder, @NonNull String kind) {
            if (Owner.PARTY.key().equals(holder)) {
                return party.members().stream().anyMatch(who -> hasOn(who, kind));
            }
            final long who = entity(holder);
            return who != NOBODY && hasOn(who, kind);
        }

        @Override
        public boolean quest(@NonNull String quest, @NonNull String wanted) {
            final Quest about = quests().get(quest);
            final Memory.Progress progress = memory(about.of(), self).quests().get(quest);
            final String now = progress == null ? Quest.UNKNOWN : progress.shown();
            return Quest.ACTIVE.equals(wanted) ? isActive(about, now) : wanted.equals(now);
        }

        @Override
        public boolean remembers(@NonNull String who, @NonNull String memory) {
            final Owner owner = state.getPacks().talks().memories().get(memory);
            return memory(owner, owner == Owner.CHARACTER ? entity(who) : NOBODY)
                    .facts()
                    .contains(memory);
        }

        @Override
        public boolean canPay(@NonNull String who, long amount) {
            final long one = entity(who);
            return one != NOBODY
                    && Purse.of(Stories.this.state, one).amount() * (long) Formula.ONE >= amount;
        }
    }

    /** Forget what nobody can know any more, now that people talk about something else. */
    void forget() {
        final Talks talks = state.getPacks().talks();
        final Memory shared = state.shared(Parts.STORY);
        if (shared != null) {
            state.share(Parts.STORY, shared.without(talks));
        }
        for (long who : surroundings.sorted(state.having(Parts.MEMORY))) {
            state.attach(Parts.MEMORY, who, state.get(Parts.MEMORY, who).without(talks));
        }
    }

    private Map<String, Quest> quests() {
        return state.getPacks().talks().quests();
    }

    /**
     * How things are for some people, as conversations and quests ask.
     *
     * @param self Whose own quests and memories count, or {@link Names#NOBODY}.
     * @param roles Finds who has a role, or {@link Names#NOBODY}.
     * @return What answers formulas.
     */
    Names names(long self, @NonNull ToLongFunction<String> roles) {
        return new Asked(self, roles);
    }

    /**
     * What is remembered.
     *
     * @param owner Whose it is.
     * @param who The character, if it is a character's.
     * @return What there is.
     */
    private Memory memory(@NonNull Owner owner, long who) {
        if (owner != Owner.CHARACTER) {
            final Memory out = state.shared(Parts.STORY);
            return out == null ? Memory.NONE : out;
        }
        return who == Names.NOBODY ? Memory.NONE : of(who);
    }

    /**
     * What a character remembers alone.
     *
     * @param who The character.
     * @return What there is.
     */
    Memory of(long who) {
        final Memory out = state.get(Parts.MEMORY, who);
        return out == null ? Memory.NONE : out;
    }

    /**
     * What someone thinks of someone else.
     *
     * @param who Who.
     * @param whom Of whom.
     * @return The number for it, see {@link Manners}.
     */
    int attitude(long who, long whom) {
        final Attitudes out = state.get(Parts.ATTITUDES, who);
        return out == null ? 0 : out.of(surroundings.id(whom));
    }

    /**
     * Have someone think better or worse of someone else, and tell their player.
     *
     * @param who Who.
     * @param whom Of whom.
     * @param change By how much.
     */
    void please(long who, long whom, int change) {
        final int before = attitude(who, whom);
        final int now = Manners.clamp(before + change);
        if (now == before) {
            return;
        }
        final Attitudes all = state.get(Parts.ATTITUDES, who);
        state.attach(
                Parts.ATTITUDES,
                who,
                (all == null ? Attitudes.NONE : all).with(surroundings.id(whom), now));
        party.tell(
                whom,
                now > before ? MessageIds.ATTITUDE_BETTER : MessageIds.ATTITUDE_WORSE,
                new ToClient.Value(MessageIds.THING, surroundings.id(who).toString()));
    }

    /**
     * What is true of someone who says something, as {@link TalkFacts} calls it.
     *
     * @param by Who says it.
     * @param to Whom they say it to, or {@link Names#NOBODY} if that is nobody.
     * @return The facts.
     */
    List<String> facts(long by, long to) {
        final Definitions definitions = state.getPacks().definitions();
        final List<String> out = new ArrayList<>();
        definitions
                .withParents(state.blueprint(by).tags())
                .forEach(tag -> out.add(TalkFacts.BY + tag));
        state.get(GameState.STATES, by).values().forEach(one -> out.add(one.toString()));
        if (to == Names.NOBODY) {
            return out;
        }
        definitions
                .withParents(state.blueprint(to).tags())
                .forEach(tag -> out.add(TalkFacts.TO + tag));
        final Set<String> has = new TreeSet<>();
        for (long thing : state.on(to)) {
            final Relation relation = state.get(GameState.HELD, thing).relation();
            final String before =
                    relation == Relation.HELD_BY
                            ? TalkFacts.HOLDS
                            : relation == Relation.WORN_BY ? TalkFacts.WEARS : null;
            if (before != null) {
                definitions
                        .withParents(state.blueprint(thing).tags())
                        .forEach(tag -> has.add(before + tag));
            }
        }
        out.addAll(has);
        final Manners manners = state.getPacks().rules().manners();
        final String attitude = manners.attitude(attitude(by, to));
        if (attitude != null) {
            out.add(TalkFacts.ATTITUDE + attitude);
        }
        final String manner =
                manners.manner(
                        names(
                                Names.NOBODY,
                                role ->
                                        switch (role) {
                                            case Manners.SPEAKER -> by;
                                            case Manners.LISTENER -> to;
                                            default -> Names.NOBODY;
                                        }));
        if (manner != null) {
            out.add(TalkFacts.MANNER + manner);
        }
        return out;
    }

    private void keep(@NonNull Owner owner, long who, @NonNull Memory memory) {
        if (owner == Owner.CHARACTER) {
            state.attach(Parts.MEMORY, who, memory);
        } else {
            state.share(Parts.STORY, memory);
        }
    }

    /**
     * Have something said be remembered.
     *
     * @param who Who heard or said it.
     * @param what What.
     */
    void hear(long who, @NonNull Memory.Heard what) {
        keep(Owner.CHARACTER, who, of(who).with(what));
    }

    /**
     * Have what was tried in a conversation be over for the whole party.
     *
     * @param what The reply that was picked for it.
     */
    void settle(@NonNull Memory.Heard what) {
        keep(Owner.PARTY, Names.NOBODY, memory(Owner.PARTY, Names.NOBODY).with(what));
    }

    /**
     * Whether there is no more trying something in a conversation, whoever of the party did.
     *
     * @param what The reply for it.
     * @return True if so.
     */
    boolean isSettled(@NonNull Memory.Heard what) {
        return memory(Owner.PARTY, Names.NOBODY).heard().contains(what);
    }

    /**
     * Have something be remembered.
     *
     * @param who The one who talks, for what is a character's.
     * @param fact The ID of what is remembered.
     */
    void remember(long who, @NonNull String fact) {
        final Owner owner = state.getPacks().talks().memories().get(fact);
        keep(owner, who, memory(owner, who).with(fact));
    }

    /**
     * Have the whole party know someone by name.
     *
     * @param whom Who.
     */
    void introduce(long whom) {
        keep(
                Owner.PARTY,
                Names.NOBODY,
                memory(Owner.PARTY, Names.NOBODY).introducedTo(surroundings.id(whom)));
    }

    /**
     * Those a player knows by name, besides their own characters. That is whoever the party was
     * introduced to, and whoever a quest names that they have heard of.
     *
     * @param player The player.
     * @param things What they know of.
     * @return Those of the things.
     */
    List<ThingId> introduced(@NonNull String player, @NonNull Collection<ThingView> things) {
        final Set<ThingId> all = memory(Owner.PARTY, Names.NOBODY).introduced();
        final Set<String> kinds = new HashSet<>();
        known(player).forEach(quest -> kinds.addAll(quests().get(quest.quest()).introduces()));
        if (all.isEmpty() && kinds.isEmpty()) {
            return List.of();
        }
        return things.stream()
                .filter(
                        view ->
                                all.contains(view.id())
                                        || kinds.stream()
                                                .anyMatch(kind -> isKind(view.blueprint(), kind)))
                .map(ThingView::id)
                .sorted(Comparator.comparing(ThingId::toString))
                .toList();
    }

    /**
     * Move a quest on. It never goes back, and once it is over it stays that way.
     *
     * @param who The one who talks, for what is a character's.
     * @param id The ID of the quest.
     * @param to The state.
     */
    void move(long who, @NonNull String id, @NonNull String to) {
        final Quest quest = quests().get(id);
        final Memory memory = memory(quest.of(), who);
        final Memory.Progress before = memory.quests().get(id);
        final List<String> states = quest.states();
        final String now = before == null ? Quest.UNKNOWN : before.state();
        if (isOver(now) || states.indexOf(to) <= states.indexOf(now)) {
            return;
        }
        keep(
                quest.of(),
                who,
                memory.with(
                        id,
                        before == null
                                ? new Memory.Progress(to, false, List.of())
                                : before.next(to, before.isAchieved())));
        refresh();
    }

    private static boolean isOver(@NonNull String now) {
        return Quest.COMPLETED.equals(now) || Quest.BOTCHED.equals(now);
    }

    private static boolean isActive(@NonNull Quest quest, @NonNull String now) {
        final List<String> states = quest.states();
        final int at = states.indexOf(now);
        return at >= states.indexOf(Quest.ACCEPTED) && at <= states.indexOf(Quest.ACHIEVED);
    }

    /** Notice which quests are done now, no longer are, or never can be. */
    void refresh() {
        refresh(Owner.PARTY, Names.NOBODY);
        for (long who : surroundings.sorted(state.having(Parts.MEMORY))) {
            refresh(Owner.CHARACTER, who);
        }
    }

    private void refresh(@NonNull Owner owner, long who) {
        final Memory memory = memory(owner, who);
        Memory out = memory;
        for (Map.Entry<String, Memory.Progress> one : memory.quests().entrySet()) {
            final Quest quest = quests().get(one.getKey());
            final Memory.Progress now = refreshed(quest, one.getValue(), who);
            if (!now.equals(one.getValue())) {
                out = out.with(quest.id(), now);
            }
        }
        if (out != memory) {
            keep(owner, who, out);
        }
    }

    private Memory.Progress refreshed(
            @NonNull Quest quest, @NonNull Memory.Progress before, long who) {
        if (isOver(before.state())) {
            return before.achieved(false);
        }
        final Names names = names(who, role -> giver(quest));
        if (quest.botched() != null && quest.botched().isTrue(names)) {
            return before.next(Quest.BOTCHED, false);
        }
        final Formula achieved = quest.achieved();
        return before.achieved(
                achieved != null && isActive(quest, before.state()) && achieved.isTrue(names));
    }

    /** Whoever a quest is for, or the first of several who are like them. */
    private long giver(@NonNull Quest quest) {
        if (quest.giver() == null) {
            return Names.NOBODY;
        }
        final List<Long> all = new ArrayList<>(state.things());
        all.removeIf(one -> !isKind(one, quest.giver()));
        return all.isEmpty() ? Names.NOBODY : surroundings.sorted(all).getFirst();
    }

    private boolean hasOn(long who, @NonNull String kind) {
        return state.on(who).stream().anyMatch(thing -> isKind(thing, kind) || hasOn(thing, kind));
    }

    /**
     * Whether something is of a kind.
     *
     * @param entity The thing.
     * @param kind The ID of the blueprint it has to be or build on.
     * @return True if it is.
     */
    boolean isKind(long entity, @NonNull String kind) {
        return isKind(state.blueprint(entity).id(), kind);
    }

    private boolean isKind(@NonNull String blueprint, @NonNull String kind) {
        Blueprint now = state.getPacks().blueprint(blueprint);
        while (now != null) {
            if (now.id().equals(kind)) {
                return true;
            }
            now = now.parent() == null ? null : state.getPacks().blueprint(now.parent());
        }
        return false;
    }

    /**
     * The quests a player knows of.
     *
     * @param player The player.
     * @return How far each is, those everyone has first.
     */
    List<ToClient.QuestState> known(@NonNull String player) {
        final List<ToClient.QuestState> out = new ArrayList<>();
        memory(Owner.PARTY, Names.NOBODY)
                .quests()
                .forEach(
                        (id, progress) ->
                                out.add(
                                        new ToClient.QuestState(
                                                id, progress.shown(), progress.past(), null)));
        for (long who : party.of(player)) {
            of(who).quests()
                    .forEach(
                            (id, progress) ->
                                    out.add(
                                            new ToClient.QuestState(
                                                    id,
                                                    progress.shown(),
                                                    progress.past(),
                                                    surroundings.id(who))));
        }
        return out;
    }
}
