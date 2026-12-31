package com.ikalagaming.rpg.rules;

import static com.ikalagaming.rpg.rules.EffectReader.DO;
import static com.ikalagaming.rpg.rules.EffectReader.KEY_DO;
import static com.ikalagaming.rpg.rules.EffectReader.KEY_MOVE;
import static com.ikalagaming.rpg.rules.EffectReader.KEY_SAY;
import static com.ikalagaming.rpg.rules.EffectReader.SAY;
import static com.ikalagaming.rpg.rules.EffectReader.texts;
import static com.ikalagaming.rpg.rules.StatReader.formula;
import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.oneOrMore;
import static com.ikalagaming.util.schema.Nested.oneOrMoreTexts;

import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.textcommand.Language;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reads how things work from packs, after everything there is has been read. Whatever is wrong is
 * noted and left out.
 */
public final class RuleReader {

    /** The file with the numbers things have. */
    public static final String STATS_FILE = "stats.yml";

    /** The file with what people can be good at. */
    public static final String SKILLS_FILE = SkillReader.FILE;

    /** The file with how big things can be. */
    public static final String SIZES_FILE = "sizes.yml";

    /** The file with what there is to tell about things. */
    public static final String INFO_FILE = "info.yml";

    /** The file with how much creatures can hold. */
    public static final String HANDS_FILE = "hands.yml";

    /** Who buys and sells, and for how much. */
    public static final String TRADE_FILE = "trade.yml";

    /** What people think of each other, and how they speak. */
    public static final String MANNERS_FILE = "manners.yml";

    /** The folder with checks. */
    public static final String CHECKS_FOLDER = "checks";

    /** The folder with actions. */
    public static final String ACTIONS_FOLDER = "actions";

    /** The folder with rules. */
    public static final String RULES_FOLDER = "rules";

    private static final String KEY_TOTAL = "total";
    private static final String KEY_ADDS = "adds";
    private static final String KEY_ASKED = "asked";
    private static final String KEY_BAR = "bar";
    private static final String KEY_USE = "use";
    private static final String KEY_AGAINST = "against";
    private static final String KEY_DEGREES = "degrees";
    private static final String KEY_COST = "cost";
    private static final String KEY_UNTIL = "until";
    private static final String KEY_CHECK = "check";
    private static final String KEY_THEN = "then";
    private static final String KEY_ON = "on";
    private static final String KEY_BECOMES = "becomes";
    private static final String KEY_LOWERED = "lowered";
    private static final String KEY_WHEN = "when";
    private static final String KEY_TEST = "test";
    private static final String KEY_OVER = "over";
    private static final String KEY_THING = "thing";

    /** The kind of thing something has to be. */
    public static final String KEY_IS = "is";

    private static final String KEY_TAG = "tag";
    private static final String KEY_STATE = "state";
    private static final String KEY_HAS_PRODUCT = "has_product";
    private static final String KEY_OPENING = "opening";
    private static final String KEY_NEEDS = "needs";
    private static final String KEY_EACH_ROUND = "each_round";
    private static final String KEY_ENTERED = "entered";
    private static final String KEY_SELF = "self";
    private static final String KEY_TAKES = "takes";
    private static final String KEY_ROUNDS = "rounds";
    private static final String KEY_SAID = "said";
    private static final String KEY_AIM = "aim";
    private static final String KEY_NEAR = "near";
    private static final String KEY_FAR = "far";
    private static final String KEY_LANDS = "lands";
    private static final String KEY_PLACE = "place";
    private static final String KEY_CLICK = "click";
    private static final String KEY_HARMS = "harms";
    private static final String KEY_DRAG = "drag";
    private static final String KEY_BEST = "best";
    private static final String KEY_MENU = "menu";

    private static final String KEY_OFFERED = "offered";
    private static final String KEY_IN_HAND = "in_hand";
    private static final String KEY_WITH = "with";
    private static final String KEY_ASKS = "asks";
    private static final String KEY_GIVES = "gives";
    private static final String KEY_ATTITUDES = "attitudes";

    /** The file with how creatures hide. */
    public static final String HIDING_FILE = "hiding.yml";

    private static final String KEY_SEEN = "seen";
    private static final String KEY_START = "start";
    private static final String KEY_STOP = "stop";
    private static final String KEY_UNSEEN = "unseen";
    private static final String KEY_REACH = "reach";
    private static final String KEY_ANGLE = "angle";

    private static final String KEY_MANNERS = "manners";
    private static final String KEY_MANNER = "manner";
    private static final String KEY_IF = "if";
    private static final String KEY_ROOM = "room";
    private static final String KEY_KEEP = "keep";
    private static final String KEY_APPLY = "apply";
    private static final String KEY_WEIGHS = "weighs";
    private static final String KEY_MOST = "most";

    /** Where menus can offer an action. */
    private static final Map<String, ActionKind.Menu> MENUS =
            Map.of(
                    "never", ActionKind.Menu.NEVER,
                    "carried", ActionKind.Menu.CARRIED,
                    "always", ActionKind.Menu.ALWAYS);

    /** The only patient of an action is whoever does it. */
    private static final String SELF_ONLY = "only";

    /** Whoever does an action can be its patient too. */
    private static final String SELF_ALSO = "also";

    /** What the last degree of a check says instead of a formula. */
    private static final String OTHERWISE = "otherwise";

    /** The most actions something can take. */
    private static final int MOST_COST = 100;

    /** The last place on the bar there can be. */
    private static final int MOST_BAR = 1000;

    /** Who and what an action or a rule involves. */
    static final Set<String> ROLES = Set.of(Rules.ACTOR, Rules.INSTRUMENT, Rules.PATIENT);

    /** A check. */
    private static final Schema CHECK =
            Schema.of(
                    "a check",
                    formula(KEY_TOTAL, "What is rolled").asRequired(),
                    Field.map(
                            KEY_ADDS,
                            formula("bonus", "How much"),
                            "What is added to it, by what it is called"),
                    Field.flag(KEY_ASKED, false, "Whether the player says when to roll"),
                    formula(KEY_AGAINST, "What it is compared with").asRequired(),
                    Field.map(
                                    KEY_DEGREES,
                                    Field.text("degree", null, "When it goes this way"),
                                    "How it can go, the first that fits")
                            .asRequired());

    /** Which things something is about. */
    public static final Schema SELECTOR =
            Schema.of(
                    "what it is about",
                    Field.text(KEY_THING, null, "One thing on a map"),
                    Field.text(KEY_IS, null, "The blueprint it has to be or build on"),
                    texts(KEY_TAG, "The tags it needs"),
                    texts(KEY_STATE, "The states it has to be in"),
                    Field.text(KEY_HAS_PRODUCT, null, "What its material has a product for"),
                    Field.flag(KEY_OPENING, false, "Whether it has to be in a wall"));

    /** How much creatures can hold. */
    private static final Schema HANDS =
            Schema.of(
                    "hands",
                    formula(KEY_ROOM, "How many hands someone has").asRequired(),
                    formula(KEY_TAKES, "How many of them a thing takes").asRequired(),
                    formula(KEY_KEEP, "How much it should stay in hand"),
                    Field.text(KEY_APPLY, null, "What is done to what is put away"),
                    formula(KEY_WEIGHS, "How much a thing adds to what someone carries"),
                    formula(KEY_MOST, "How much of that someone can carry"));

    /** Who buys and sells. */
    private static final Schema TRADE =
            Schema.of(
                    "trade",
                    Field.text(KEY_WITH, null, "Whether someone trades").asRequired(),
                    formula(KEY_ASKS, "What a trader wants for a thing").asRequired(),
                    formula(KEY_GIVES, "What a trader gives for a thing").asRequired());

    /** What people think of each other, and how they speak. */
    private static final Schema MANNERS =
            Schema.of(
                    "manners",
                    Field.map(
                            KEY_ATTITUDES,
                            Field.integer("least", 0, Manners.WORST, Manners.BEST, "From where"),
                            "What it is called that people think of each other"),
                    Field.list(
                            KEY_MANNERS,
                            Field.object(
                                    "one",
                                    Schema.of(
                                            "a manner",
                                            Field.text(KEY_MANNER, null, "Its name").asRequired(),
                                            Field.text(KEY_IF, null, "When it fits")),
                                    "One"),
                            "How people speak to each other, the first that fits"));

    private static final Schema HIDING =
            Schema.of(
                    "hiding",
                    Field.text(KEY_STATE, null, "What those are like who hide").asRequired(),
                    Field.text(KEY_SEEN, null, "And once they are noticed").asRequired(),
                    Field.text(KEY_START, null, "The action to hide").asRequired(),
                    Field.text(KEY_STOP, null, "The action to stop that").asRequired(),
                    Field.text(KEY_CHECK, null, "What is rolled in front of someone").asRequired(),
                    Field.text(KEY_UNSEEN, null, "How that goes if they notice nothing")
                            .asRequired(),
                    Field.number(KEY_REACH, 9, 0, 1000, "How far away one is noticed, in meters"),
                    Field.number(
                            KEY_ANGLE, 120, 1, Hiding.AROUND, "How wide they see, in degrees"));

    /** An action. */
    private static final Schema ACTION =
            Schema.of(
                    "an action",
                    Field.object(Rules.PATIENT, SELECTOR, "What it can be done to").asRequired(),
                    Field.object(Rules.INSTRUMENT, SELECTOR, "What it takes to do it"),
                    Field.map(
                            KEY_SAID,
                            Field.text("part", null, "The part of a sentence"),
                            "What both are when someone says it"),
                    Field.list(
                            KEY_NEEDS,
                            Field.object(
                                    "need",
                                    Schema.of(
                                            "something it needs",
                                            Field.text(KEY_TEST, null, "What has to be true")
                                                    .asRequired(),
                                            Field.text(KEY_SAY, null, "What to say if it isn't")
                                                    .asRequired()),
                                    "One thing"),
                            "What has to be true"),
                    Field.integer(KEY_COST, 1, 0, MOST_COST, "How many actions it takes"),
                    Field.text(KEY_SELF, null, "Whether one can do it to oneself"),
                    Field.object(
                            KEY_TAKES,
                            Schema.of(
                                    KEY_TAKES,
                                    formula(KEY_ROUNDS, "For how many rounds").asRequired(),
                                    Field.text(KEY_SAY, null, "What to say at the start")),
                            "How long it goes on first"),
                    Field.number(KEY_MOVE, 0, 0, 1, "How much of a round's walking it takes"),
                    Field.text(KEY_UNTIL, null, "The state to go on until"),
                    Field.text(KEY_CHECK, null, "The check that says how it goes"),
                    Field.map(
                            KEY_THEN,
                            Field.object("outcome", Schema.of("an outcome", DO, SAY), "What comes"),
                            "What comes of each way it can go"),
                    Field.object(
                            KEY_AIM,
                            Schema.of(
                                    "how it is aimed",
                                    formula(KEY_NEAR, "How far it goes well").asRequired(),
                                    formula(KEY_FAR, "How far it goes at all").asRequired(),
                                    Field.flag(KEY_LANDS, false, "The instrument flies there"),
                                    Field.object(
                                            KEY_PLACE,
                                            Schema.of("an outcome", DO, SAY),
                                            "What comes of aiming at a place")),
                            "How it is done from further away"),
                    formula(KEY_CLICK, "How much a click means this"),
                    formula(KEY_DRAG, "How much dragging something onto a thing means this"),
                    formula(KEY_BEST, "How good something in hand is for it"),
                    Field.text(KEY_MENU, "carried", "Where menus offer it"),
                    formula(KEY_OFFERED, "Whether menus offer it for a thing"),
                    Field.flag(KEY_IN_HAND, false, "Whether the instrument has to be in hand"),
                    Field.flag(KEY_HARMS, false, "Whether it does harm"),
                    Field.integer(KEY_BAR, 0, 0, MOST_BAR, "Where it is on the bar"),
                    Field.flag(KEY_USE, false, "Whether it is what the instrument is for"),
                    DO,
                    SAY);

    /** A rule. */
    private static final Schema RULE =
            Schema.of(
                    "a rule",
                    Field.union(
                                    KEY_ON,
                                    "What sets it off",
                                    Field.text("applied", null, "What is done to a thing"),
                                    Field.object(
                                            "happening",
                                            Schema.of(
                                                    "what sets it off",
                                                    Field.text(
                                                            KEY_BECOMES, null, "A state it starts"),
                                                    Field.text(
                                                            KEY_LOWERED,
                                                            null,
                                                            "A pool that goes down"),
                                                    Field.text(
                                                            KEY_EACH_ROUND,
                                                            null,
                                                            "A state it stays in"),
                                                    Field.text(
                                                            KEY_ENTERED,
                                                            null,
                                                            "The state of what is walked into")),
                                            "Something else that happens to it"))
                            .asRequired(),
                    Field.object(
                            KEY_WHEN,
                            Schema.of(
                                    KEY_WHEN,
                                    Field.object(Rules.PATIENT, SELECTOR, "What it is about"),
                                    Field.object(Rules.ACTOR, SELECTOR, "Whose doing it is"),
                                    Field.object(
                                            Rules.INSTRUMENT, SELECTOR, "What it is done with"),
                                    Field.text(KEY_TEST, null, "What has to be true")),
                            "What has to fit"),
                    texts(KEY_OVER, "The rules it goes before"),
                    DO,
                    SAY);

    /** The packs. */
    private final PackSet packs;

    /** What there is. */
    private final Definitions definitions;

    /** The maps, for rules about one thing. */
    private final Map<String, GameMap> maps;

    /** What read the definitions. */
    private final DefinitionReader reader;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** The files of checks. */
    private final SortedMap<String, PackFile> checkFiles = new TreeMap<>();

    /** The IDs of every rule there is, even bad ones. */
    private final SortedSet<String> ruleIds = new TreeSet<>();

    /** Reads the stats and formulas. */
    private final StatReader stats;

    /** Reads what follows. */
    private final EffectReader effects;

    /** What people can be good at, or null. */
    private Skills skills;

    /** All of it, once it is read. */
    private Rules all;

    /**
     * Reads the rules of some packs.
     *
     * @param packs The packs.
     * @param definitions What there is.
     * @param maps The maps, for rules about one thing.
     * @param reader What read the definitions.
     * @param problems Told about whatever is wrong.
     */
    public RuleReader(
            PackSet packs,
            Definitions definitions,
            Map<String, GameMap> maps,
            DefinitionReader reader,
            Problems problems) {
        this.packs = packs;
        this.definitions = definitions;
        this.maps = maps;
        this.reader = reader;
        this.problems = problems;
        stats = new StatReader(packs, definitions, reader, problems);
        effects = new EffectReader(definitions, reader, problems, stats);
    }

    /**
     * Read all of it.
     *
     * @return What is good.
     */
    public Rules read() {
        final List<SizeClass> sizes = stats.readSizes();
        stats.readStats();
        final SortedMap<String, Map<String, Formula>> properties = stats.readProperties();
        final SortedMap<String, Check> checks = readChecks();
        skills = stats.getSkills().skills(checkFiles.keySet(), checks, reader);
        final SortedMap<String, ActionKind> actions = readActions(checks);
        final List<Rule> rules = readRules();
        checkAttack(actions.keySet());
        final Info info = new InfoReader(packs, reader, stats, problems).read();
        all =
                new Rules(
                        definitions,
                        stats.getStats(),
                        sizes,
                        properties,
                        checks,
                        actions,
                        rules,
                        info,
                        readHands(),
                        skills,
                        info.money() == null ? null : readTrade(),
                        readManners(),
                        readHiding(actions.keySet(), checks));
        return all;
    }

    /** Check that fighting is something one can do. */
    private void checkAttack(@NonNull Set<String> actions) {
        if (definitions.turns() == null || definitions.turns().attack() == null) {
            return;
        }
        reader.getReferences()
                .check(
                        packs.files(DefinitionReader.TURNS_FILE).getLast(),
                        DefinitionReader.KEY_ATTACK,
                        definitions.turns().attack(),
                        actions,
                        ACTIONS_FOLDER);
    }

    /**
     * What was read.
     *
     * @return The rules, once {@link #read} is done.
     */
    public Rules rules() {
        return all;
    }

    /**
     * What people can be good at, once {@link #read} is done.
     *
     * @return It, or null if the rules have no skills.
     */
    public Skills skills() {
        return skills;
    }

    /**
     * Read a formula of a conversation or a quest, once {@link #read} is done.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param text What the file says.
     * @param roles Whom it can be about.
     * @return The formula, or null if it is no good, which is noted. Whether there are the quests,
     *     memories and kinds of things it asks about isn't checked.
     */
    public Formula talkFormula(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String text,
            @NonNull Set<String> roles) {
        return stats.formula(file, field, text, roles, Set.of(), StatReader.Asking.STORIES);
    }

    /**
     * Read how much creatures can hold.
     *
     * @return It, or null if no pack says. The pack that loads last counts.
     */
    private Hands readHands() {
        Hands out = null;
        for (PackFile file : packs.files(HANDS_FILE)) {
            final Schema.Values values = PackYaml.read(file, HANDS, problems).orElse(null);
            if (values == null || !values.errors().isEmpty()) {
                continue;
            }
            final Formula room = ofSelf(file, KEY_ROOM, values);
            final Formula takes = ofSelf(file, KEY_TAKES, values);
            final Formula keep = ofSelf(file, KEY_KEEP, values);
            final Formula weighs = ofSelf(file, KEY_WEIGHS, values);
            final Formula most = ofSelf(file, KEY_MOST, values);
            final String apply = values.text(KEY_APPLY);
            if (apply != null && !apply.matches(StatReader.NAME_FORMAT)) {
                problems.add(file, KEY_APPLY, ProblemKind.TRIGGER_BAD);
            } else if (room != null && takes != null) {
                out = new Hands(room, takes, keep, apply, weighs, most);
            }
        }
        return out;
    }

    /**
     * Read who buys and sells, and for how much.
     *
     * @return It, or null if no pack says. The pack that loads last counts.
     */
    private Trade readTrade() {
        Trade out = null;
        for (PackFile file : packs.files(TRADE_FILE)) {
            final Schema.Values values = PackYaml.read(file, TRADE, problems).orElse(null);
            if (values == null || !values.errors().isEmpty()) {
                continue;
            }
            final Formula with =
                    stats.formula(file, KEY_WITH, values.get(KEY_WITH), Trade.PEOPLE, Set.of());
            final Formula asks = price(file, KEY_ASKS, values);
            final Formula gives = price(file, KEY_GIVES, values);
            if (with != null && asks != null && gives != null) {
                out = new Trade(with, asks, gives);
            }
        }
        return out;
    }

    private Formula price(
            @NonNull PackFile file, @NonNull String key, @NonNull Schema.Values values) {
        return stats.formula(
                file, key, values.get(key), Trade.PRICED, Set.of(), StatReader.Asking.ATTITUDES);
    }

    /**
     * Read what people think of each other and how they speak.
     *
     * @return It. The pack that loads last counts.
     */
    private Manners readManners() {
        Manners out = Manners.NONE;
        for (PackFile file : packs.files(MANNERS_FILE)) {
            final Schema.Values values = PackYaml.read(file, MANNERS, problems).orElse(null);
            if (values == null || !values.errors().isEmpty()) {
                continue;
            }
            final SequencedMap<String, Integer> attitudes = new LinkedHashMap<>();
            int before = Manners.WORST - 1;
            for (Map.Entry<String, Object> one : fields(values.get(KEY_ATTITUDES)).entrySet()) {
                final int least = ((Number) one.getValue()).intValue();
                final boolean isInOrder =
                        attitudes.isEmpty() ? least == Manners.WORST : least > before;
                if (!isInOrder || !one.getKey().matches(StatReader.NAME_FORMAT)) {
                    problems.add(
                            file,
                            KEY_ATTITUDES + "." + one.getKey(),
                            ProblemKind.ATTITUDE_ORDER,
                            Manners.WORST);
                }
                before = least;
                attitudes.put(one.getKey(), least);
            }
            final List<Manners.Manner> manners = new ArrayList<>();
            final List<?> given = oneOrMore(values.get(KEY_MANNERS));
            for (int i = 0; i < given.size(); ++i) {
                final Map<String, Object> manner = fields(given.get(i));
                final String field = KEY_MANNERS + "[" + i + "]";
                final Object test = manner.get(KEY_IF);
                if (test == null && i < given.size() - 1) {
                    problems.add(file, field, ProblemKind.MANNER_HIDES);
                }
                manners.add(
                        new Manners.Manner(
                                String.valueOf(manner.get(KEY_MANNER)),
                                test == null
                                        ? null
                                        : stats.formula(
                                                file,
                                                field + "." + KEY_IF,
                                                test,
                                                Manners.PEOPLE,
                                                Set.of(),
                                                StatReader.Asking.ATTITUDES)));
            }
            out = new Manners(attitudes, manners);
        }
        return out;
    }

    /**
     * Read how creatures hide.
     *
     * @return It, or null if no pack says. The pack that loads last counts.
     */
    private Hiding readHiding(
            @NonNull Set<String> actions, @NonNull SortedMap<String, Check> checks) {
        Hiding out = null;
        for (PackFile file : packs.files(HIDING_FILE)) {
            final Schema.Values values = PackYaml.read(file, HIDING, problems).orElse(null);
            if (values == null || !values.errors().isEmpty()) {
                continue;
            }
            final State state = reader.state(file, KEY_STATE, values.text(KEY_STATE));
            final State seen = reader.state(file, KEY_SEEN, values.text(KEY_SEEN));
            final String start = PackIds.within(file.pack(), values.text(KEY_START));
            final String stop = PackIds.within(file.pack(), values.text(KEY_STOP));
            final String check = PackIds.within(file.pack(), values.text(KEY_CHECK));
            final String unseen = values.text(KEY_UNSEEN);
            final References known = reader.getReferences();
            boolean isGood =
                    known.check(file, KEY_START, start, actions, ACTIONS_FOLDER)
                            & known.check(file, KEY_STOP, stop, actions, ACTIONS_FOLDER)
                            & known.check(
                                    file, KEY_CHECK, check, checkFiles.keySet(), CHECKS_FOLDER);
            final List<String> degrees =
                    checks.containsKey(check)
                            ? checks.get(check).degrees().stream().map(Check.Degree::name).toList()
                            : List.of(unseen);
            if (!degrees.contains(unseen)) {
                problems.add(
                        file,
                        KEY_UNSEEN,
                        ProblemKind.DEGREE_UNKNOWN,
                        check,
                        unseen,
                        String.join(", ", degrees));
                isGood = false;
            }
            if (isGood && state != null && seen != null) {
                out =
                        new Hiding(
                                state,
                                seen,
                                start,
                                stop,
                                check,
                                unseen,
                                (int) Math.rint(values.number(KEY_REACH) * Units.THOUSAND),
                                (int) Math.rint(values.number(KEY_ANGLE) * Units.THOUSAND));
            }
        }
        return out;
    }

    /**
     * The maps there are.
     *
     * @return Them, by ID.
     */
    public Map<String, GameMap> maps() {
        return maps;
    }

    private Formula ofSelf(
            @NonNull PackFile file, @NonNull String key, @NonNull Schema.Values values) {
        return values.get(key) == null
                ? null
                : stats.formula(file, key, values.get(key), Set.of(Rules.SELF), Set.of());
    }

    /**
     * Read the checks.
     *
     * @return The good ones by ID.
     */
    private SortedMap<String, Check> readChecks() {
        final SortedMap<String, Check> out = new TreeMap<>();
        checkFiles.putAll(PackFiles.list(packs, CHECKS_FOLDER, problems));
        checkFiles.forEach(
                (id, file) -> {
                    final Schema.Values values = PackYaml.read(file, CHECK, problems).orElse(null);
                    if (values == null || !values.errors().isEmpty()) {
                        return;
                    }
                    final Formula rolled =
                            stats.formula(
                                    file, KEY_TOTAL, values.get(KEY_TOTAL), ROLES, Check.LOCALS);
                    final SequencedMap<String, Formula> adds =
                            readAdds(file, fields(values.get(KEY_ADDS)));
                    final Formula against =
                            stats.formula(
                                    file,
                                    KEY_AGAINST,
                                    values.get(KEY_AGAINST),
                                    ROLES,
                                    Check.LOCALS);
                    final List<Check.Degree> degrees =
                            readDegrees(file, fields(values.get(KEY_DEGREES)));
                    if (rolled == null || adds == null || against == null || degrees == null) {
                        return;
                    }
                    final StringBuilder all = new StringBuilder("(" + rolled + ")");
                    adds.values().forEach(add -> all.append(" + (").append(add).append(')'));
                    final Formula total =
                            stats.formula(file, KEY_ADDS, all.toString(), ROLES, Check.LOCALS);
                    if (total != null) {
                        out.put(
                                id,
                                new Check(
                                        id,
                                        total,
                                        rolled,
                                        adds,
                                        against,
                                        degrees,
                                        values.flag(KEY_ASKED)));
                    }
                });
        return out;
    }

    /**
     * Read what is added to a roll.
     *
     * @param file The check's file.
     * @param given What it says.
     * @return The formulas in the order of the file, or null if they aren't good.
     */
    private SequencedMap<String, Formula> readAdds(
            @NonNull PackFile file, @NonNull Map<String, Object> given) {
        final SequencedMap<String, Formula> out = new LinkedHashMap<>();
        given.forEach(
                (name, add) ->
                        out.put(
                                name,
                                stats.formula(
                                        file, KEY_ADDS + "." + name, add, ROLES, Check.LOCALS)));
        return out.containsValue(null) ? null : out;
    }

    /**
     * Read how a check can go.
     *
     * @param file The check's file.
     * @param given What it says.
     * @return The degrees, or null if they aren't good.
     */
    private List<Check.Degree> readDegrees(
            @NonNull PackFile file, @NonNull Map<String, Object> given) {
        final List<Check.Degree> out = new ArrayList<>();
        boolean good = true;
        for (Map.Entry<String, Object> entry : given.entrySet()) {
            final boolean isLast = out.size() == given.size() - 1;
            final boolean isDefault = OTHERWISE.equals(entry.getValue());
            if (isDefault != isLast) {
                problems.add(file, KEY_DEGREES, ProblemKind.CHECK_NO_DEFAULT);
                return null;
            }
            final Formula when =
                    isDefault
                            ? null
                            : stats.formula(
                                    file,
                                    KEY_DEGREES + "." + entry.getKey(),
                                    entry.getValue(),
                                    ROLES,
                                    List.of(Check.TOTAL, Check.AGAINST));
            good &= isDefault || when != null;
            out.add(new Check.Degree(entry.getKey(), when));
        }
        if (out.isEmpty()) {
            problems.add(file, KEY_DEGREES, ProblemKind.CHECK_NO_DEFAULT);
        }
        return good && !out.isEmpty() ? out : null;
    }

    /**
     * Read the actions.
     *
     * @param checks The checks.
     * @return The good ones by ID.
     */
    private SortedMap<String, ActionKind> readActions(@NonNull SortedMap<String, Check> checks) {
        final SortedMap<String, ActionKind> out = new TreeMap<>();
        PackFiles.list(packs, ACTIONS_FOLDER, problems)
                .forEach(
                        (id, file) -> {
                            final Schema.Values values =
                                    PackYaml.read(file, ACTION, problems).orElse(null);
                            if (values != null && values.errors().isEmpty()) {
                                final ActionKind action = readAction(id, file, values, checks);
                                if (action != null) {
                                    out.put(id, action);
                                }
                            }
                        });
        return out;
    }

    private ActionKind readAction(
            @NonNull String id,
            @NonNull PackFile file,
            @NonNull Schema.Values values,
            @NonNull SortedMap<String, Check> checks) {
        final int before = problems.errors().size();
        final Selector patient = selector(file, Rules.PATIENT, values.get(Rules.PATIENT));
        final ActionKind.Self self = self(file, values.text(KEY_SELF));
        final Selector instrument =
                values.given().containsKey(Rules.INSTRUMENT)
                        ? selector(file, Rules.INSTRUMENT, values.get(Rules.INSTRUMENT))
                        : null;
        final List<ActionKind.Need> needs = new ArrayList<>();
        if (values.get(KEY_NEEDS) instanceof List<?> given) {
            for (int i = 0; i < given.size(); ++i) {
                final Map<String, Object> need = fields(given.get(i));
                final Formula test =
                        stats.formula(
                                file,
                                KEY_NEEDS + "[" + i + "]." + KEY_TEST,
                                need.get(KEY_TEST),
                                ROLES,
                                Set.of());
                if (test != null) {
                    needs.add(
                            new ActionKind.Need(
                                    test,
                                    PackIds.within(
                                            file.pack(), String.valueOf(need.get(KEY_SAY)))));
                }
            }
        }
        final int cost = (int) values.number(KEY_COST);
        if (definitions.turns() != null && cost > definitions.turns().actions()) {
            problems.add(
                    file,
                    KEY_COST,
                    ProblemKind.ACTION_TOO_DEAR,
                    cost,
                    definitions.turns().actions());
        }
        final ActionKind.Takes takes = takes(file, fields(values.get(KEY_TAKES)));
        final int move = (int) Math.rint(values.number(KEY_MOVE) * Units.THOUSAND);
        final String until = values.text(KEY_UNTIL);
        final State state = until == null ? null : reader.state(file, KEY_UNTIL, until);
        final String check = values.text(KEY_CHECK);
        final Map<String, Object> given = values.given();
        final SortedMap<String, Outcome> outcomes = new TreeMap<>();
        if (check == null
                ? given.containsKey(KEY_THEN)
                : given.containsKey(KEY_DO) || given.containsKey(KEY_SAY)) {
            problems.add(file, KEY_CHECK, ProblemKind.ACTION_OUTCOMES);
            return null;
        }
        if (check == null) {
            outcomes.put(ActionKind.ALWAYS, effects.outcome(file, "", given, Set.of()));
        } else if (reader.getReferences()
                .check(file, KEY_CHECK, check, checkFiles.keySet(), CHECKS_FOLDER)) {
            final Check found = checks.get(check);
            if (found != null && found.isForSkills()) {
                problems.add(file, KEY_CHECK, ProblemKind.ACTION_SKILL_CHECK, check);
            }
            fields(given.get(KEY_THEN))
                    .forEach(
                            (degree, what) -> {
                                final String field = KEY_THEN + "." + degree;
                                if (found != null) {
                                    checkDegree(file, field, degree, found);
                                }
                                outcomes.put(
                                        degree,
                                        effects.outcome(
                                                file,
                                                field + ".",
                                                fields(what),
                                                List.of(Check.TOTAL, Check.AGAINST)));
                            });
        }
        if (instrument == null
                && outcomes.values().stream().anyMatch(RuleReader::movesInstrument)) {
            problems.add(file, KEY_MOVE, ProblemKind.MOVE_NO_INSTRUMENT);
        }
        final SortedMap<String, String> said =
                said(file, fields(values.get(KEY_SAID)), self, instrument);
        final Formula click = optional(file, KEY_CLICK, values.get(KEY_CLICK));
        final Formula drag = optional(file, KEY_DRAG, values.get(KEY_DRAG));
        final Formula best = optional(file, KEY_BEST, values.get(KEY_BEST));
        if (drag != null && instrument == null) {
            problems.add(file, KEY_DRAG, ProblemKind.MOVE_NO_INSTRUMENT);
        }
        final Formula offered = optional(file, KEY_OFFERED, values.get(KEY_OFFERED));
        final ActionKind.Menu menu = MENUS.get(values.text(KEY_MENU));
        if (menu == null) {
            problems.add(
                    file,
                    KEY_MENU,
                    ProblemKind.ACTION_MENU,
                    values.text(KEY_MENU),
                    "never, carried, always");
        }
        final ActionKind.Aim aim = aim(file, fields(values.get(KEY_AIM)));
        if (aim != null && instrument == null && (aim.lands() || aim.place() != null)) {
            problems.add(file, KEY_AIM, ProblemKind.MOVE_NO_INSTRUMENT);
        }
        return problems.errors().size() == before
                ? new ActionKind(
                        id,
                        file,
                        said,
                        patient,
                        self,
                        instrument,
                        needs,
                        cost,
                        takes,
                        move,
                        state,
                        check,
                        outcomes,
                        aim,
                        click,
                        drag,
                        best,
                        menu,
                        offered,
                        values.flag(KEY_IN_HAND),
                        values.flag(KEY_HARMS),
                        (int) values.number(KEY_BAR),
                        values.flag(KEY_USE))
                : null;
    }

    private Formula optional(@NonNull PackFile file, @NonNull String key, Object given) {
        return given == null ? null : stats.formula(file, key, given, ROLES, Set.of());
    }

    private ActionKind.Aim aim(@NonNull PackFile file, @NonNull Map<String, Object> given) {
        if (given.isEmpty()) {
            return null;
        }
        final Formula near =
                stats.formula(file, KEY_AIM + "." + KEY_NEAR, given.get(KEY_NEAR), ROLES, Set.of());
        final Formula far =
                stats.formula(file, KEY_AIM + "." + KEY_FAR, given.get(KEY_FAR), ROLES, Set.of());
        final Outcome place =
                given.containsKey(KEY_PLACE)
                        ? effects.outcome(
                                file,
                                KEY_AIM + "." + KEY_PLACE + ".",
                                fields(given.get(KEY_PLACE)),
                                Set.of())
                        : null;
        return near == null || far == null
                ? null
                : new ActionKind.Aim(near, far, given.get(KEY_LANDS) == Boolean.TRUE, place);
    }

    /**
     * Read what the patient and the instrument are in a sentence. What characters do to themselves
     * has no patient unless the file says so, and what bare hands can do has no instrument.
     *
     * @param file The action's file.
     * @param given What it says about it.
     * @param self Whether characters can do it to themselves.
     * @param instrument What it takes, or null.
     * @return The part of each.
     */
    private SortedMap<String, String> said(
            @NonNull PackFile file,
            @NonNull Map<String, Object> given,
            @NonNull ActionKind.Self self,
            Selector instrument) {
        final SortedMap<String, String> out = new TreeMap<>();
        if (self != ActionKind.Self.ONLY) {
            out.put(Rules.PATIENT, Language.OBJECT);
        }
        if (instrument != null) {
            out.put(Rules.INSTRUMENT, Language.TOOL);
        }
        given.forEach((role, part) -> out.put(role, String.valueOf(part)));
        final boolean isGood =
                Set.of(Rules.PATIENT, Rules.INSTRUMENT).containsAll(out.keySet())
                        && ActionKind.PARTS.containsAll(out.values())
                        && Set.copyOf(out.values()).size() == out.size();
        if (!isGood) {
            problems.add(
                    file,
                    KEY_SAID,
                    ProblemKind.ACTION_SAID,
                    out,
                    String.join(", ", new TreeSet<>(ActionKind.PARTS)));
        }
        return out;
    }

    private ActionKind.Self self(@NonNull PackFile file, String given) {
        if (given == null) {
            return ActionKind.Self.NEVER;
        }
        if (!SELF_ONLY.equals(given) && !SELF_ALSO.equals(given)) {
            problems.add(file, KEY_SELF, ProblemKind.ACTION_SELF);
        }
        return SELF_ONLY.equals(given) ? ActionKind.Self.ONLY : ActionKind.Self.ALSO;
    }

    private ActionKind.Takes takes(@NonNull PackFile file, @NonNull Map<String, Object> given) {
        if (given.isEmpty()) {
            return null;
        }
        final Formula rounds =
                stats.formula(
                        file, KEY_TAKES + "." + KEY_ROUNDS, given.get(KEY_ROUNDS), ROLES, Set.of());
        final String say = (String) given.get(KEY_SAY);
        return rounds == null
                ? null
                : new ActionKind.Takes(
                        rounds, say == null ? null : PackIds.within(file.pack(), say));
    }

    private static boolean movesInstrument(@NonNull Outcome outcome) {
        return outcome.effects().stream()
                .anyMatch(
                        effect ->
                                effect instanceof Effect.Move move
                                        && Rules.INSTRUMENT.equals(move.what()));
    }

    private void checkDegree(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String degree,
            @NonNull Check check) {
        final List<String> known = check.degrees().stream().map(Check.Degree::name).toList();
        if (!known.contains(degree)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.DEGREE_UNKNOWN,
                    check.id(),
                    degree,
                    String.join(", ", known));
        }
    }

    /**
     * Read the rules.
     *
     * @return The good ones, those of packs that load later last.
     */
    private List<Rule> readRules() {
        final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        final SortedMap<String, PackFile> listed = PackFiles.list(packs, RULES_FOLDER, problems);
        listed.forEach(
                (id, file) -> {
                    final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
                    files.put(id, root);
                    root.keySet().forEach(name -> ruleIds.add(id + "/" + name));
                });
        final List<Rule> out = new ArrayList<>();
        files.forEach(
                (id, root) ->
                        root.forEach(
                                (name, raw) -> {
                                    final Rule rule = readRule(id, listed.get(id), name, raw);
                                    if (rule != null) {
                                        out.add(rule);
                                    }
                                }));
        final List<String> order = packs.packs().stream().map(PackManifest::id).toList();
        out.sort(
                Comparator.comparingInt((Rule rule) -> order.indexOf(rule.file().pack()))
                        .thenComparing(Rule::id));
        return out;
    }

    private Rule readRule(
            @NonNull String fileId, @NonNull PackFile file, @NonNull String name, Object raw) {
        if (!(raw instanceof Map<?, ?>) || !name.matches(StatReader.NAME_FORMAT)) {
            problems.add(file, name, ProblemKind.RULE_NOT_FIELDS);
            return null;
        }
        final String prefix = name + ".";
        final Schema.Values values = PackYaml.values(file, prefix, fields(raw), RULE, problems);
        if (!values.errors().isEmpty()) {
            return null;
        }
        final int before = problems.errors().size();
        final Trigger trigger = trigger(file, prefix + KEY_ON, values.get(KEY_ON));
        final Map<String, Object> when = fields(values.get(KEY_WHEN));
        final Set<String> locals = locals(trigger);
        final String within = prefix + KEY_WHEN + ".";
        final Formula test =
                when.containsKey(KEY_TEST)
                        ? stats.formula(file, within + KEY_TEST, when.get(KEY_TEST), ROLES, locals)
                        : null;
        final List<String> over = new ArrayList<>();
        for (String other : oneOrMoreTexts(values.get(KEY_OVER))) {
            final String full = PackIds.hasPack(other) ? other : fileId + "/" + other;
            if (reader.getReferences()
                    .check(file, prefix + KEY_OVER, full, ruleIds, RULES_FOLDER)) {
                over.add(full);
            }
        }
        final Selector patient = selector(file, within + Rules.PATIENT, when.get(Rules.PATIENT));
        final Selector actor = selector(file, within + Rules.ACTOR, when.get(Rules.ACTOR));
        final Selector instrument =
                selector(file, within + Rules.INSTRUMENT, when.get(Rules.INSTRUMENT));
        final Outcome outcome = effects.outcome(file, prefix, values.given(), locals);
        return problems.errors().size() == before
                ? new Rule(
                        fileId + "/" + name,
                        file,
                        trigger,
                        patient,
                        actor,
                        instrument,
                        test,
                        over,
                        outcome)
                : null;
    }

    /**
     * The names that mean something because of what sets a rule off.
     *
     * @param trigger What does, or null.
     * @return The names.
     */
    private static Set<String> locals(Trigger trigger) {
        if (trigger == null) {
            return Set.of();
        }
        return switch (trigger.kind()) {
            case APPLIED -> Set.of(trigger.what());
            case EACH_ROUND -> Set.of(Rules.ROUNDS);
            default -> Set.of();
        };
    }

    /**
     * Read what sets a rule off.
     *
     * @param file The rule's file.
     * @param field The field it is in.
     * @param given What the file says.
     * @return What it is, or null if it isn't good, which is noted.
     */
    private Trigger trigger(@NonNull PackFile file, @NonNull String field, Object given) {
        if (given instanceof String what) {
            if (!what.matches(StatReader.NAME_FORMAT)) {
                problems.add(file, field, ProblemKind.TRIGGER_BAD);
                return null;
            }
            return new Trigger(Trigger.Kind.APPLIED, what);
        }
        final Map<String, Object> fields = fields(given);
        if (fields.size() != 1) {
            problems.add(file, field, ProblemKind.TRIGGER_BAD);
            return null;
        }
        if (fields.containsKey(KEY_LOWERED)) {
            final String pool = String.valueOf(fields.get(KEY_LOWERED));
            return stats.isPool(file, field + "." + KEY_LOWERED, pool)
                    ? new Trigger(Trigger.Kind.LOWERED, pool)
                    : null;
        }
        final String key = fields.keySet().iterator().next();
        final State state = reader.state(file, field + "." + key, String.valueOf(fields.get(key)));
        final Trigger.Kind kind =
                switch (key) {
                    case KEY_EACH_ROUND -> Trigger.Kind.EACH_ROUND;
                    case KEY_ENTERED -> Trigger.Kind.ENTERED;
                    default -> Trigger.Kind.BECOMES;
                };
        return state == null ? null : new Trigger(kind, state.toString());
    }

    /**
     * Read which things something is about.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param raw What the file says, or null for anything.
     * @return Which things. What isn't good is noted and left out.
     */
    public Selector selector(@NonNull PackFile file, @NonNull String field, Object raw) {
        if (raw == null) {
            return Selector.ANY;
        }
        final Map<String, Object> given = fields(raw);
        String is = (String) given.get(KEY_IS);
        if (is != null) {
            reader.getReferences()
                    .check(
                            file,
                            field + "." + KEY_IS,
                            is,
                            reader.blueprintIds(),
                            DefinitionReader.BLUEPRINTS_FOLDER);
        }
        final String thing = (String) given.get(KEY_THING);
        if (thing != null) {
            final String kind = kindOf(thing);
            if (kind == null) {
                problems.add(file, field + "." + KEY_THING, ProblemKind.RULE_THING, thing);
            } else if (is == null) {
                is = kind;
            }
        }
        final List<State> states = new ArrayList<>();
        for (String text : oneOrMoreTexts(given.get(KEY_STATE))) {
            final State state = reader.state(file, field + "." + KEY_STATE, text);
            if (state != null) {
                states.add(state);
            }
        }
        final String product = (String) given.get(KEY_HAS_PRODUCT);
        if (product != null) {
            effects.checkProduct(file, field + "." + KEY_HAS_PRODUCT, product);
        }
        return new Selector(
                thing,
                is,
                reader.knownTags(file, field + "." + KEY_TAG, oneOrMoreTexts(given.get(KEY_TAG))),
                states,
                product,
                given.get(KEY_OPENING) == Boolean.TRUE);
    }

    /**
     * The kind of a thing on a map.
     *
     * @param thing The map's ID, a slash and the thing's.
     * @return The ID of its blueprint, or null if there is no such thing.
     */
    private String kindOf(@NonNull String thing) {
        final int slash = thing.lastIndexOf('/');
        final GameMap map = slash < 0 ? null : maps.get(thing.substring(0, slash));
        final MapThing found = map == null ? null : map.things().get(thing.substring(slash + 1));
        return found == null ? null : found.blueprint();
    }
}
