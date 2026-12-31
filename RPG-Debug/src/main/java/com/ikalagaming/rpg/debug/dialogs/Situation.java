package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.editor.play.Setting;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.talk.Owner;
import com.ikalagaming.rpg.talk.Quest;

import lombok.NonNull;
import lombok.Setter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How things are while a conversation is tried out. There is a {@link Setting} for everything that
 * was asked so far, and people are known by what blueprint they are of.
 */
final class Situation {

    private static final String PEOPLE = "People";
    private static final String QUESTS = "Quests";
    private static final String MEMORIES = "Remembered";
    private static final String BELONGINGS = "What they have";
    private static final String NUMBERS = "Numbers";
    private static final String OPINIONS = "What they think";
    private static final String STATES = "How they are";

    /** The most money there can be. */
    private static final int RICHEST = 1_000_000;

    /** The least a number can be, unless it is lower at first. */
    private static final int LEAST = -10;

    /** The most a number can be, unless it is close to that at first. */
    private static final int MOST = 30;

    private final LoadedPacks packs;
    private final Wordings wordings;
    private final Map<String, Setting> settings = new LinkedHashMap<>();

    /** Whom each setting is about, if it is about one person. */
    private final Map<String, String> about = new HashMap<>();

    /** Those a conversation can be with, who are always shown. */
    private final Set<String> others = new HashSet<>();

    /** Those who can start conversations. */
    private final List<String> talkers;

    /** The quests whose end is being looked for, since that can depend on quests again. */
    private final Set<String> looking = new HashSet<>();

    /** Gets the IDs of all settings that are asked for, or null if nobody wants to know. */
    @Setter private Set<String> asked;

    /**
     * Begin with things as they are at the start of a game.
     *
     * @param packs The packs.
     * @param wordings Says things.
     */
    Situation(@NonNull LoadedPacks packs, @NonNull Wordings wordings) {
        this.packs = packs;
        this.wordings = wordings;
        final PackManifest campaign = packs.packs().campaign().orElse(null);
        talkers =
                campaign == null || campaign.start() == null ? List.of() : campaign.start().party();
        if (!talkers.isEmpty()) {
            talking();
        }
    }

    /**
     * What there is to change.
     *
     * @return The settings of those who are there.
     */
    List<Setting> settings() {
        final String talker = talker();
        final List<Setting> out = new ArrayList<>();
        settings.values()
                .forEach(
                        one -> {
                            final String who = about.get(one.getId());
                            if (who == null
                                    || who.equals(talker)
                                    || others.contains(who)
                                    || !talkers.contains(who)) {
                                out.add(one);
                            }
                        });
        return out;
    }

    /**
     * Who talks.
     *
     * @return Their blueprint, or null if nobody can.
     */
    String talker() {
        return talkers.isEmpty() ? null : talking().getValue();
    }

    private Setting talking() {
        return setting(
                null,
                "talker",
                id -> Setting.choice(id, PEOPLE, "Who talks", talkers, talkers.getFirst()));
    }

    /**
     * Note that a conversation is with someone.
     *
     * @param who Their blueprint.
     */
    void with(@NonNull String who) {
        others.add(who);
    }

    /** Makes a setting. */
    @FunctionalInterface
    private interface Made {
        Setting of(String id);
    }

    private Setting setting(String who, String id, Made made) {
        if (who != null) {
            about.putIfAbsent(id, who);
        }
        if (asked != null) {
            asked.add(id);
        }
        return settings.computeIfAbsent(id, made::of);
    }

    /**
     * What someone is called here.
     *
     * @param who Their blueprint.
     * @return The end of its ID, like a name.
     */
    static String name(String who) {
        if (who == null) {
            return "Somebody";
        }
        final String plain = Wordings.plain(who);
        return Character.toUpperCase(plain.charAt(0)) + plain.substring(1);
    }

    private Blueprint kind(String who) {
        return who == null ? null : packs.definitions().blueprints().get(who);
    }

    // What there is to know

    /**
     * Whether someone is close enough to take part.
     *
     * @param who Their blueprint.
     * @return The setting.
     */
    Setting there(@NonNull String who) {
        return setting(
                who, "there " + who, id -> Setting.flag(id, PEOPLE, name(who) + " is here", true));
    }

    /**
     * Whether those who talk met someone before.
     *
     * @param who Their blueprint.
     * @return The setting.
     */
    Setting met(@NonNull String who) {
        return setting(
                who,
                "met " + talker() + " " + who,
                id -> Setting.flag(id, PEOPLE, "They have met " + name(who) + " before", false));
    }

    /**
     * Whether the party knows what someone is called.
     *
     * @param who Their blueprint.
     * @return The setting.
     */
    Setting introduced(@NonNull String who) {
        return setting(
                who,
                "introduced " + who,
                id -> Setting.flag(id, PEOPLE, "They know the name of " + name(who), false));
    }

    /**
     * Whether something is remembered.
     *
     * @param who Who would, if it is something each character remembers.
     * @param memory The ID of what.
     * @return The setting.
     */
    Setting memory(String who, @NonNull String memory) {
        final Owner owner = packs.talks().memories().get(memory);
        final String whose = owner == Owner.CHARACTER ? who : null;
        final String subject =
                whose != null
                        ? name(whose) + " remembers "
                        : owner == Owner.WORLD ? "Everyone remembers " : "The party remembers ";
        return setting(
                whose,
                "memory " + whose + " " + memory,
                id ->
                        Setting.flag(
                                id,
                                MEMORIES,
                                subject + "\"" + Wordings.plain(memory) + "\"",
                                false));
    }

    /**
     * How far a quest is, without looking whether it is achieved.
     *
     * @param quest Its ID.
     * @return The setting.
     */
    Setting quest(@NonNull String quest) {
        final Quest about = packs.talks().quests().get(quest);
        return setting(
                null,
                "quest " + quest,
                id ->
                        Setting.choice(
                                id, QUESTS, Wordings.plain(quest), about.states(), Quest.UNKNOWN));
    }

    /**
     * How far a quest seems to be, which is achieved while what it is about is true.
     *
     * @param quest Its ID.
     * @return Its state.
     */
    private String state(String quest) {
        final Setting setting = quest(quest);
        final Quest about = packs.talks().quests().get(quest);
        setting.setNote("");
        if (!isActive(about, setting.getValue())
                || about.achieved() == null
                || !looking.add(quest)) {
            return setting.getValue();
        }
        try {
            if (!about.achieved().isTrue(scope(giver(about)))) {
                return setting.getValue();
            }
        } finally {
            looking.remove(quest);
        }
        setting.setNote("Achieved, since " + wordings.describe(about.achieved()));
        return Quest.ACHIEVED;
    }

    private static Map<String, String> giver(Quest quest) {
        return quest.giver() == null ? Map.of() : Map.of(Quest.GIVER, quest.giver());
    }

    private static boolean isActive(Quest quest, String now) {
        final int at = quest.states().indexOf(now);
        return at >= quest.states().indexOf(Quest.ACCEPTED)
                && at <= quest.states().indexOf(Quest.ACHIEVED);
    }

    /** Find out again which quests are achieved. */
    void look() {
        packs.talks().quests().keySet().stream()
                .filter(quest -> settings.containsKey("quest " + quest))
                .forEach(this::state);
    }

    /**
     * Get a quest further. One that is further already stays there.
     *
     * @param quest Its ID.
     * @param state The state.
     */
    void advance(@NonNull String quest, @NonNull String state) {
        final Quest about = packs.talks().quests().get(quest);
        final Setting now = quest(quest);
        if (about.states().indexOf(state) > about.states().indexOf(now.getValue())) {
            now.set(state);
        }
        // Whoever hears of it knows whom it is about
        about.introduces().forEach(who -> introduced(who).set(true));
    }

    /**
     * What someone thinks of someone else.
     *
     * @param who Who.
     * @param whom Of whom.
     * @return The setting.
     */
    Setting attitude(@NonNull String who, @NonNull String whom) {
        final Setting out =
                setting(
                        talkers.contains(who) ? who : whom,
                        "attitude " + who + " " + whom,
                        id ->
                                Setting.number(
                                        id,
                                        OPINIONS,
                                        name(who) + " of " + name(whom),
                                        Manners.WORST,
                                        Manners.BEST,
                                        0));
        final String called = packs.rules().manners().attitude(out.number());
        out.setNote(called == null ? "" : called);
        return out;
    }

    /**
     * How much money someone has.
     *
     * @param who Who.
     * @return The setting, in the smallest coin.
     */
    Setting money(@NonNull String who) {
        final Info.Number money = packs.rules().info().money();
        final Setting out =
                setting(
                        who,
                        "money " + who,
                        id ->
                                Setting.number(
                                        id,
                                        BELONGINGS,
                                        name(who) + "'s money",
                                        0,
                                        RICHEST,
                                        money == null ? 0 : usual(who, money.name())));
        out.setNote(wordings.money(out.getValue()));
        return out;
    }

    private int usual(String who, String number) {
        final Blueprint kind = kind(who);
        return kind == null
                ? 0
                : (int)
                        Math.clamp(
                                Math.floorDiv(
                                        packs.rules().number(kind, number, Dice.MOST),
                                        (long) Formula.ONE),
                                -RICHEST,
                                RICHEST);
    }

    /**
     * A number that is somebody's, such as how good they are at something.
     *
     * @param who Whose.
     * @param number What the rules call it.
     * @return The setting, in whole numbers.
     */
    Setting number(@NonNull String who, @NonNull String number) {
        final int usual = number.startsWith(Rules.CARRIED) ? 0 : usual(who, number);
        return setting(
                who,
                "number " + who + " " + number,
                id ->
                        Setting.number(
                                id,
                                NUMBERS,
                                name(who) + "'s " + wordings.skill(number).replace('_', ' '),
                                Math.min(LEAST, 2 * usual),
                                Math.max(MOST, 2 * usual),
                                usual));
    }

    /**
     * Whether someone has a kind of thing.
     *
     * @param who Who.
     * @param kind The blueprint of the thing.
     * @param usual Whether they have one at first.
     * @return The setting.
     */
    Setting thing(@NonNull String who, @NonNull String kind, boolean usual) {
        return setting(
                who,
                thingId(who, kind),
                id ->
                        Setting.flag(
                                id,
                                BELONGINGS,
                                name(who) + " has \"" + Wordings.plain(kind) + "\"",
                                usual));
    }

    private static String thingId(String who, String kind) {
        return "thing " + who + " " + kind;
    }

    /**
     * Give something to someone, or take it from them. That is also so for the kinds of things it
     * is one of.
     *
     * @param who Who.
     * @param kind The blueprint of the thing.
     * @param isTheirs Whether they have it then.
     */
    void hand(@NonNull String who, @NonNull String kind, boolean isTheirs) {
        thing(who, kind, false).set(isTheirs);
        for (Blueprint other : packs.definitions().blueprints().values()) {
            final Setting same = settings.get(thingId(who, other.id()));
            if (same != null && (isA(kind, other.id()) || !isTheirs && isA(other.id(), kind))) {
                same.set(isTheirs);
            }
        }
    }

    private boolean isA(String kind, String other) {
        final Blueprint thing = kind(kind);
        return thing != null && packs.definitions().isA(thing, other);
    }

    /**
     * The state someone is in.
     *
     * @param who Who.
     * @param group What about them.
     * @return The setting.
     */
    Setting state(@NonNull String who, @NonNull String group) {
        final StateGroup about = packs.definitions().states().get(group);
        final Blueprint kind = kind(who);
        final String usual =
                kind == null
                        ? about.first().value()
                        : kind.states().stream()
                                .filter(state -> state.group().equals(group))
                                .map(State::value)
                                .findFirst()
                                .orElse(about.first().value());
        return setting(
                who,
                "state " + who + " " + group,
                id ->
                        Setting.choice(
                                id,
                                STATES,
                                name(who) + "'s " + Wordings.plain(group),
                                about.states(),
                                usual));
    }

    /**
     * Whether someone is something, such as big.
     *
     * @param who Who.
     * @param tag The tag for it.
     * @return The setting.
     */
    Setting tag(@NonNull String who, @NonNull String tag) {
        final Blueprint kind = kind(who);
        final boolean usual =
                kind != null && packs.definitions().withParents(kind.tags()).contains(tag);
        return setting(
                who,
                "tag " + who + " " + tag,
                id -> Setting.flag(id, STATES, name(who) + " is \"" + tag + "\"", usual));
    }

    /**
     * Whether someone holds or wears something of a kind.
     *
     * @param who Who.
     * @param fact The fact that words ask for.
     * @param what What it means.
     * @return The setting.
     */
    Setting seen(@NonNull String who, @NonNull String fact, @NonNull String what) {
        return setting(
                who,
                "seen " + who + " " + fact,
                id -> Setting.flag(id, BELONGINGS, name(who) + " " + what, false));
    }

    // Asking for it

    /**
     * Have everything a formula asks about be a setting.
     *
     * @param test The formula, or null for none.
     * @param scope What it is about.
     */
    void touch(Formula test, @NonNull Scope scope) {
        if (test == null) {
            return;
        }
        test.names().stream()
                .filter(name -> name.role() != null)
                .forEach(name -> scope.number(name, Dice.MOST));
        test.tags().forEach(use -> scope.has(use.role(), use.tag()));
        test.states().forEach(use -> scope.is(use.role(), use.state()));
        for (Formula.Question one : test.questions()) {
            switch (one.asked()) {
                case QUEST -> {
                    scope.quest(one.what(), one.state());
                    final Quest quest = packs.talks().quests().get(one.what());
                    if (looking.add(one.what())) {
                        touch(quest.achieved(), scope(giver(quest)));
                        looking.remove(one.what());
                    }
                }
                case REMEMBERS -> scope.remembers(one.who(), one.what());
                case CARRIES_KIND -> scope.carriesKind(one.who(), one.what());
                case CAN_PAY -> scope.canPay(one.who(), 0);
                case ATTITUDE -> scope.attitude(one.who(), one.what());
            }
        }
    }

    /**
     * What answers conditions about some people.
     *
     * @param cast The blueprints of who they are, by role. Whoever talks is always one of them.
     * @return The answers.
     */
    Scope scope(@NonNull Map<String, String> cast) {
        return new People(cast);
    }

    /** Some people. */
    private final class People implements Scope {

        private final Map<String, String> cast;

        private People(Map<String, String> cast) {
            this.cast = Map.copyOf(cast);
        }

        /** The party has what the one who talks has, since there is nobody else to ask for. */
        private String who(String role) {
            return Rules.ACTOR.equals(role) || Owner.PARTY.key().equals(role)
                    ? cast.getOrDefault(role, talker())
                    : cast.get(role);
        }

        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            final String who = name.role() == null ? null : who(name.role());
            return who == null
                    ? 0
                    : (long) Situation.this.number(who, name.name()).number() * Formula.ONE;
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            final String who = who(role);
            return who != null && tag(who, tag).isOn();
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            final String who = who(role);
            final State wanted = State.parse(state).orElse(null);
            return who != null
                    && wanted != null
                    && state(who, wanted.group()).getValue().equals(wanted.value());
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return false;
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            return false;
        }

        @Override
        public boolean carriesKind(@NonNull String holder, @NonNull String kind) {
            final String who = who(holder);
            return who != null && thing(who, kind, false).isOn();
        }

        @Override
        public long attitude(@NonNull String who, @NonNull String whom) {
            final String one = who(who);
            final String other = who(whom);
            return one == null || other == null
                    ? 0
                    : (long) Situation.this.attitude(one, other).number() * Formula.ONE;
        }

        @Override
        public boolean quest(@NonNull String quest, @NonNull String wanted) {
            final String now = state(quest);
            return Quest.ACTIVE.equals(wanted)
                    ? isActive(packs.talks().quests().get(quest), now)
                    : wanted.equals(now);
        }

        @Override
        public boolean remembers(@NonNull String who, @NonNull String memory) {
            return memory(who(who), memory).isOn();
        }

        @Override
        public boolean canPay(@NonNull String who, long amount) {
            final String one = who(who);
            return one != null && money(one).number() * (long) Formula.ONE >= amount;
        }
    }
}
