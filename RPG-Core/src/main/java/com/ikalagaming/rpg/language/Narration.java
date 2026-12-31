package com.ikalagaming.rpg.language;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Fact;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Language;
import com.ikalagaming.textcommand.LanguageReader;
import com.ikalagaming.textcommand.Line;
import com.ikalagaming.textcommand.Value;

import lombok.NonNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Puts what happens and what there is into words for one player. It remembers what it said and what
 * they looked at, so that it repeats itself as little as it can and notices what is new. What a
 * language lacks is said in the next one.
 *
 * <p>For one thread at a time.
 */
public final class Narration {

    /** The kind of text looking at something says if no ruleset declares any. */
    public static final String DESCRIPTION = "description";

    /**
     * The kind of text that tells of a single thing on a map for as long as nobody has moved it. It
     * is part of what looking around says.
     */
    public static final String INITIAL = "initial";

    /** The folder of a pack with pictures of kinds of things. */
    public static final String PICTURES_FOLDER = "pictures/things";

    /** What pictures end in. */
    private static final String PICTURE = ".png";

    /** The value for what someone wears. */
    public static final String WORN = "worn";

    /** The value for what someone holds. */
    public static final String HELD = "held";

    /** What goes before a fact that wasn't true when last looked at. */
    public static final String NEW = "new:";

    /** What goes before a fact that was true when last looked at. */
    public static final String GONE = "gone:";

    /** The fact that this was looked at before. */
    public static final String AGAIN = ToClient.Said.AGAIN;

    /** The fact that something is worn, alone or with a tag after a colon. */
    public static final String WEARS = "wears";

    /** The fact that something is held, alone or with a tag after a colon. */
    public static final String HOLDS = "holds";

    /** What goes before the values for the least and the most a number with dice can be. */
    public static final String LEAST = "_least";

    /** See {@link #LEAST}. */
    public static final String MOST = "_most";

    /** The value for the tag a fact is about. */
    public static final String TAG = "tag";

    /** What goes before something that was said in a conversation. */
    private static final String TALK = "talk ";

    /** How much a line counts for that needs something to be new or gone. */
    private static final int CHANGE = 3;

    /** How much a line counts for that needs something to be true. */
    private static final int USUAL = 2;

    /** Thousandths, as decimals. */
    private static final int DECIMALS = 3;

    private final LoadedPacks packs;

    /** The languages, the wanted one first. */
    private List<Sayings> languages;

    /** The lines that were said, by what they are about. */
    private final Map<String, SequencedSet<Line>> said = new HashMap<>();

    /** What was true of things when they were last looked at. */
    private final Map<String, Set<String>> seen = new HashMap<>();

    /** Goes up with each look, and decides between lines that are as good. */
    private int looks;

    /**
     * An amount of money, as a value for {@link #say}.
     *
     * @param amount How much, in the smallest coin.
     */
    public record Money(int amount) {}

    /**
     * A question about what was typed.
     *
     * @param text The question.
     * @param options What it could be, in the order of the options of the answer it came from.
     */
    public record Question(@NonNull String text, @NonNull List<String> options) {
        /** Makes the list unchangeable. */
        public Question {
            options = List.copyOf(options);
        }
    }

    /**
     * Start telling things.
     *
     * @param packs The packs.
     * @param languages The languages to use, the wanted one first.
     */
    public Narration(@NonNull LoadedPacks packs, @NonNull List<PackLanguage> languages) {
        this.packs = packs;
        use(languages);
    }

    /**
     * Go on with other words.
     *
     * @param now The languages to use, the wanted one first.
     */
    public void use(@NonNull List<PackLanguage> now) {
        languages = now.stream().map(PackLanguage::getSayings).toList();
    }

    /**
     * Something about a text that is being put together.
     *
     * @param values Its values.
     * @param facts What is true of what it is about.
     * @param told The facts that don't need a remark anymore. This is changed.
     */
    private record Subject(
            @NonNull Function<Sayings, Map<String, Value>> values,
            @NonNull Set<String> facts,
            @NonNull Set<String> told) {}

    /**
     * Find something in the first language that has it, and say it.
     *
     * @param find Finds it, or null if a language lacks it.
     * @param say Says it, or empty if it can't.
     * @return The text, or empty if no language has it.
     */
    private <T> Optional<String> first(
            @NonNull Function<Sayings, T> find,
            @NonNull BiFunction<Sayings, T, Optional<String>> say) {
        for (Sayings language : languages) {
            final T found = find.apply(language);
            final Optional<String> out =
                    found == null ? Optional.empty() : say.apply(language, found);
            if (out.isPresent()) {
                return out;
            }
        }
        return Optional.empty();
    }

    private Optional<String> say(
            @NonNull Sayings language,
            @NonNull String about,
            @NonNull List<Line> lines,
            @NonNull Subject subject,
            boolean isRemembered,
            long roll) {
        final Map<String, Value> values = subject.values().apply(language);
        final SequencedSet<Line> used =
                isRemembered
                        ? said.computeIfAbsent(about, key -> new LinkedHashSet<>())
                        : new LinkedHashSet<>();
        return language.wording
                .choose(lines, subject.facts(), values, Narration::weight, used, roll)
                .map(
                        line -> {
                            line.when().forEach(fact -> tell(fact, subject.told()));
                            return language.wording.say(line, values, MessageIds.THING);
                        });
    }

    private static int weight(@NonNull String fact) {
        if (AGAIN.equals(fact)) {
            return 1;
        }
        return plain(fact).equals(fact) ? USUAL : CHANGE;
    }

    /**
     * A fact without whether it just changed.
     *
     * @param fact The fact.
     * @return What it is about.
     */
    public static String plain(@NonNull String fact) {
        if (fact.startsWith(NEW)) {
            return fact.substring(NEW.length());
        }
        return fact.startsWith(GONE) ? fact.substring(GONE.length()) : fact;
    }

    private static void tell(@NonNull String fact, @NonNull Set<String> told) {
        final String plain = plain(fact);
        told.add(plain);
        // Whoever hears about the hat knows that something is worn
        if (plain.startsWith(WEARS + ":")) {
            told.add(WEARS);
        } else if (plain.startsWith(HOLDS + ":")) {
            told.add(HOLDS);
        }
    }

    /**
     * Put a message into words.
     *
     * @param told The message.
     * @param known Whom it is for. What they don't know of is only something.
     * @return The text, or the ID of the message if nobody wrote it.
     */
    public String tell(@NonNull ToClient.Told told, @NonNull Known known) {
        final Subject subject =
                new Subject(language -> values(language, told, known), Set.of(), new HashSet<>());
        return message(told.message(), subject, told.roll());
    }

    /**
     * Put a message into words that didn't come from the server.
     *
     * @param id The ID of the message.
     * @param known Whom it is for.
     * @param values What it is about: things and places as their IDs, collections of those, {@link
     *     Money}, numbers, and anything else as it is written.
     * @return The text, or the ID of the message if nobody wrote it.
     */
    public String say(@NonNull String id, @NonNull Known known, @NonNull Map<String, ?> values) {
        return message(
                id,
                new Subject(
                        language -> {
                            final Map<String, Value> out = new HashMap<>();
                            values.forEach(
                                    (name, value) -> out.put(name, value(language, value, known)));
                            return out;
                        },
                        Set.of(),
                        new HashSet<>()),
                ++looks);
    }

    private Value value(@NonNull Sayings language, Object value, @NonNull Known known) {
        return switch (value) {
            case ThingId place when Places.isPlace(place) ->
                    new Value.Named(placeName(language, place), 1, Set.of());
            case ThingId thing when known.things().containsKey(thing) ->
                    name(language, known.things().get(thing), known, false);
            case ThingId thing -> language.wording.getUnknown();
            case Collection<?> places when places.stream()
                            .anyMatch(place -> place instanceof ThingId id && Places.isPlace(id)) ->
                    new Value.Several(
                            places.stream().map(place -> value(language, place, known)).toList());
            case Collection<?> things ->
                    names(
                            language,
                            things.stream()
                                    .map(known.things()::get)
                                    .filter(Objects::nonNull)
                                    .toList());
            case Money(int amount) -> coins(language, amount);
            case BigDecimal number -> new Value.Number(number);
            case Integer number -> new Value.Number(BigDecimal.valueOf(number));
            case null, default -> new Value.Text(String.valueOf(value));
        };
    }

    /**
     * What an area is called, or for a way the area it starts in.
     *
     * @param language The language, or else the others are tried.
     * @param place The place.
     * @return What its name says about itself.
     */
    private Map<String, Object> placeName(@NonNull Sayings language, @NonNull ThingId place) {
        final ThingId area = Places.areaOf(packs, place);
        return Stream.concat(Stream.of(language), languages.stream())
                .map(one -> one.name(List.of(PackLanguage.AREA + area)))
                .filter(Objects::nonNull)
                .findFirst()
                .orElseGet(() -> Map.of(LanguageReader.KEY_NAME, Places.name(area)));
    }

    /**
     * Ask about something typed that isn't clear.
     *
     * @param unclear What isn't.
     * @param known Whom it is for.
     * @param who Whoever is to do it.
     * @return The question. If there is nothing to say to it, {@link #answer} says what is wrong.
     */
    public Optional<Question> ask(
            @NonNull Answer.Unclear<ThingId> unclear, @NonNull Known known, @NonNull ThingId who) {
        if (unclear.reason() == Answer.Reason.WHICH) {
            final List<String> options =
                    unclear.options().stream().map(thing -> option(thing, known)).toList();
            final List<String> out = new ArrayList<>();
            for (int i = 0; i < options.size(); ++i) {
                final String option = options.get(i);
                out.add(
                        Collections.frequency(options, option) > 1
                                ? away(unclear.options().get(i), known, who).orElse(option)
                                : option);
            }
            return Optional.of(new Question(say(MessageIds.ASK_WHICH, known, Map.of()), out));
        }
        if (unclear.reason() != Answer.Reason.MISSING) {
            return Optional.empty();
        }
        if (GameCommand.LEAVE.getId().equals(unclear.action())) {
            return Optional.of(
                    new Question(
                            say(MessageIds.ASK_NO_WAY_OUT, known, Map.of(MessageIds.WHO, who)),
                            List.of()));
        }
        final ActionKind action = packs.rules().actions().get(unclear.action());
        final String part =
                action == null
                        ? Language.OBJECT
                        : action.said().getOrDefault(unclear.role(), Language.OBJECT);
        return Optional.of(new Question(say(MessageIds.ASK + part, known, Map.of()), List.of()));
    }

    /**
     * Tell one of several things from the others: by where it is, and by what is to be seen of it.
     *
     * @param thing The thing.
     * @param known Whom it is for.
     * @return The text.
     */
    private String option(@NonNull ThingId thing, @NonNull Known known) {
        final ThingView view = known.things().get(thing);
        if (view == null || view.holder() == null) {
            final String out = say(MessageIds.OPTION, known, Map.of(MessageIds.THING, thing));
            return view == null ? out : withRemarks(out, view, known);
        }
        final String id =
                switch (view.relation()) {
                    case ON -> MessageIds.OPTION_ON;
                    case IN -> MessageIds.OPTION_IN;
                    case HELD_BY, WORN_BY, CARRIED_BY -> MessageIds.OPTION_CARRIED;
                };
        return withRemarks(
                say(id, known, Map.of(MessageIds.THING, thing, MessageIds.PLACE, view.holder())),
                view,
                known);
    }

    private Optional<String> away(
            @NonNull ThingId thing, @NonNull Known known, @NonNull ThingId who) {
        final ThingView view = known.things().get(thing);
        final ThingView from = known.things().get(who);
        if (view == null || from == null || !view.at().map().equals(from.at().map())) {
            return Optional.empty();
        }
        final BigDecimal meters =
                BigDecimal.valueOf(from.at().at().distance(view.at().at()) / Units.THOUSAND)
                        .setScale(1, RoundingMode.HALF_UP);
        return Optional.of(
                withRemarks(
                        say(
                                MessageIds.OPTION_AWAY,
                                known,
                                Map.of(MessageIds.THING, thing, MessageIds.METERS, meters)),
                        view,
                        known));
    }

    private String withRemarks(
            @NonNull String text, @NonNull ThingView view, @NonNull Known known) {
        return join(
                text,
                remarks(
                        new Subject(
                                language -> values(language, view, known),
                                facts(view, known),
                                new HashSet<>()),
                        false));
    }

    private String message(@NonNull String id, @NonNull Subject subject, long roll) {
        return first(
                        language -> language.messages.get(id),
                        (language, lines) -> say(language, id, lines, subject, true, roll))
                .orElse(id);
    }

    private Map<String, Value> values(
            @NonNull Sayings language, @NonNull ToClient.Told told, @NonNull Known known) {
        final Map<String, Value> out = new HashMap<>();
        final String who =
                told.values().stream()
                        .filter(value -> MessageIds.WHO.equals(value.name()))
                        .map(ToClient.Value::value)
                        .findFirst()
                        .orElse(null);
        for (ToClient.Value value : told.values()) {
            switch (value.name()) {
                case MessageIds.DEGREE ->
                        out.put(
                                value.name(),
                                new Value.Text(degree(value.value()).orElse(value.value())));
                case MessageIds.SKILL ->
                        out.put(value.name(), new Value.Text(skill(value.value())));
                case MessageIds.DICE -> out.put(value.name(), new Value.Text(value.value()));
                case MessageIds.PLAYER -> out.put(value.name(), Value.proper(value.value()));
                case MessageIds.THINGS ->
                        out.put(value.name(), goods(language, MessageIds.goods(value.value())));
                case MessageIds.MONEY ->
                        out.put(value.name(), coins(language, Integer.parseInt(value.value())));
                case MessageIds.TOTAL, MessageIds.AGAINST ->
                        out.put(value.name(), new Value.Number(new BigDecimal(value.value())));
                default -> {
                    final ThingView view = known.things().get(ThingId.parse(value.value()));
                    if (view == null) {
                        out.put(value.name(), language.wording.getUnknown());
                    } else {
                        final boolean isSelf =
                                !MessageIds.WHO.equals(value.name()) && value.value().equals(who);
                        out.put(value.name(), name(language, view, known, isSelf));
                    }
                }
            }
        }
        return out;
    }

    /**
     * What to call a thing.
     *
     * @param language The language.
     * @param view The thing.
     * @param known Whom it is for.
     * @param isSelf Whether it does something to itself.
     * @return The name.
     */
    private Value name(
            @NonNull Sayings language,
            @NonNull ThingView view,
            @NonNull Known known,
            boolean isSelf) {
        final Set<String> traits = new HashSet<>();
        if (isSelf) {
            traits.add(Value.SELF);
        }
        if (known.isYou(view.id())) {
            traits.add(Value.YOU);
        }
        Map<String, Object> about = name(language, view.id(), view.blueprint());
        if (known.isByName(view.id())
                && about.get(PackLanguage.KEY_PROPER_NAME) instanceof String proper) {
            about = language.wording.renamed(about, proper);
            traits.add(Value.PROPER);
        }
        return new Value.Named(about, 1, traits);
    }

    /**
     * What something is called.
     *
     * @param language The language, or else the others are tried.
     * @param thing The thing, or null for just its kind.
     * @param blueprint The ID of its kind.
     * @return What its name says about itself, which can be changed.
     */
    private Map<String, Object> name(
            @NonNull Sayings language, ThingId thing, @NonNull String blueprint) {
        final List<String> chain = language.chain(thing, blueprint);
        final Map<String, Object> own = language.name(chain);
        if (own != null) {
            return new HashMap<>(own);
        }
        final Object other =
                languages.stream()
                        .map(one -> one.name(chain))
                        .filter(Objects::nonNull)
                        .findFirst()
                        .map(name -> name.get(LanguageReader.KEY_NAME))
                        .orElse(blueprint);
        return new HashMap<>(Map.of(LanguageReader.KEY_NAME, other));
    }

    /**
     * Say what came of something typed that can't be done yet.
     *
     * @param answer What the parser said.
     * @return The text, or empty if it is clear, or a question that is still to be asked. Whether a
     *     word is unknown or nothing here is called that sounds the same, since players shouldn't
     *     find out what there is by trying words.
     */
    public Optional<String> answer(@NonNull Answer<ThingId> answer) {
        final String words;
        final String id;
        switch (answer) {
            case Answer.Unknown<ThingId> unknown -> {
                id = MessageIds.TYPED_UNKNOWN;
                words = unknown.words();
            }
            case Answer.Senseless<ThingId> senseless -> {
                id = MessageIds.TYPED_SENSELESS;
                words = "";
            }
            case Answer.Unclear<ThingId> unclear when unclear.reason()
                    == Answer.Reason.NOTHING_CALLED -> {
                id = MessageIds.TYPED_UNKNOWN;
                words = unclear.words();
            }
            case Answer.Unclear<ThingId> unclear when unclear.reason()
                    == Answer.Reason.NOTHING_MENTIONED -> {
                id = MessageIds.TYPED_NO_IT;
                words = "";
            }
            default -> {
                return Optional.empty();
            }
        }
        final Map<String, Value> values = Map.of(MessageIds.WORDS, new Value.Text(words));
        return Optional.of(
                message(id, new Subject(language -> values, Set.of(), new HashSet<>()), ++looks));
    }

    /**
     * What is to be seen of a thing.
     *
     * @param view The thing.
     * @param known Whom it is for.
     * @return The facts.
     */
    private Set<String> facts(@NonNull ThingView view, @NonNull Known known) {
        final Set<String> out = new HashSet<>();
        view.states().stream().map(State::toString).forEach(out::add);
        having(known.on(view.id(), Relation.WORN_BY), WEARS, out);
        having(known.on(view.id(), Relation.HELD_BY), HOLDS, out);
        return out;
    }

    private void having(
            @NonNull List<ThingView> things, @NonNull String fact, @NonNull Set<String> out) {
        for (ThingView thing : things) {
            out.add(fact);
            packs.blueprint(thing.blueprint()).tags().forEach(tag -> out.add(fact + ":" + tag));
        }
    }

    private Map<String, Value> values(
            @NonNull Sayings language, @NonNull ThingView view, @NonNull Known known) {
        final Map<String, Value> out = new HashMap<>();
        out.put(MessageIds.THING, name(language, view, known, false));
        out.put(WORN, names(language, known.on(view.id(), Relation.WORN_BY)));
        out.put(HELD, names(language, known.on(view.id(), Relation.HELD_BY)));
        return out;
    }

    /**
     * What to call several things. Those of one name are counted.
     *
     * @param language The language.
     * @param things The things.
     * @return Their names.
     */
    private Value names(@NonNull Sayings language, @NonNull Collection<ThingView> things) {
        final Map<Map<String, Object>, Integer> counts = new LinkedHashMap<>();
        things.forEach(
                thing ->
                        counts.merge(
                                name(language, thing.id(), thing.blueprint()), 1, Integer::sum));
        final List<Value> out = new ArrayList<>();
        counts.forEach((about, count) -> out.add(new Value.Named(about, count, Set.of())));
        return new Value.Several(out);
    }

    /**
     * What a player sees when their character looks at something: a text about it, and a remark for
     * each thing to be seen that the text didn't tell.
     *
     * @param thing The thing.
     * @param known Whom it is for.
     * @param more Other facts, for what the thing's states don't say.
     * @return The text.
     * @throws IllegalArgumentException If they don't know the thing.
     */
    public String look(
            @NonNull ThingId thing, @NonNull Known known, @NonNull Collection<String> more) {
        final ThingView view = view(thing, known);
        final Set<String> facts = facts(view, known);
        facts.addAll(more);
        final Subject subject =
                new Subject(
                        language -> values(language, view, known),
                        compared(PackLanguage.THING + thing, facts),
                        new HashSet<>());
        final String kind =
                packs.rules().info().texts().isEmpty()
                        ? DESCRIPTION
                        : packs.rules().info().texts().firstEntry().getKey();
        final String main =
                text(thing, view.blueprint(), kind, subject, true)
                        .orElseGet(() -> message(MessageIds.LOOK_PLAIN, subject, ++looks));
        final List<String> rest = remarks(subject, true);
        having(thing, Relation.ON, MessageIds.LOOK_ON, known).ifPresent(rest::add);
        having(thing, Relation.IN, MessageIds.LOOK_IN, known).ifPresent(rest::add);
        return join(main, rest);
    }

    /**
     * What a player sees when their character looks into something.
     *
     * @param thing The thing.
     * @param known Whom it is for.
     * @return What is in it, or that nothing is to be seen in there.
     */
    public String lookInto(@NonNull ThingId thing, @NonNull Known known) {
        return having(thing, Relation.IN, MessageIds.LOOK_IN, known)
                .orElseGet(
                        () -> {
                            final ThingView view = view(thing, known);
                            // That it is closed or on fire says why
                            return withRemarks(
                                    say(
                                            MessageIds.LOOK_EMPTY,
                                            known,
                                            Map.of(MessageIds.THING, thing)),
                                    view,
                                    known);
                        });
    }

    private Optional<String> having(
            @NonNull ThingId thing,
            @NonNull Relation relation,
            @NonNull String message,
            @NonNull Known known) {
        final List<ThingId> there = known.on(thing, relation).stream().map(ThingView::id).toList();
        return there.isEmpty()
                ? Optional.empty()
                : Optional.of(
                        say(
                                message,
                                known,
                                Map.of(MessageIds.THING, thing, MessageIds.THINGS, there)));
    }

    /**
     * What a player sees when their character comes to a map. If they were there before, that can
     * be shorter.
     *
     * @param map The map's ID.
     * @param known Whom it is for.
     * @param facts What is to be seen of the map, such as {@code light!dark}.
     * @return The text.
     */
    public String arrive(
            @NonNull String map, @NonNull Known known, @NonNull Collection<String> facts) {
        return around(map, known, compared(Sayings.MAP + map, facts));
    }

    /**
     * What a player sees when their character looks around on purpose. That is always told in full.
     *
     * @param map The map's ID.
     * @param known Whom it is for.
     * @param facts What is to be seen of the map, such as {@code light!dark}.
     * @return The text.
     */
    public String lookAround(
            @NonNull String map, @NonNull Known known, @NonNull Collection<String> facts) {
        final Set<String> now = compared(Sayings.MAP + map, facts);
        now.remove(AGAIN);
        return around(map, known, now);
    }

    /**
     * A text about a map, then about each thing on it that has one of its own and wasn't moved, and
     * then what else there is.
     *
     * @param map The map's ID.
     * @param known Whom it is for.
     * @param facts What is true of the map.
     * @return The text.
     */
    private String around(@NonNull String map, @NonNull Known known, @NonNull Set<String> facts) {
        final String about = Sayings.MAP + map;
        final Subject subject =
                new Subject(
                        language -> Map.of(MessageIds.THING, mapName(language, map)),
                        facts,
                        new HashSet<>());
        final String main =
                first(
                                language -> language.text(List.of(about), DESCRIPTION),
                                (language, lines) ->
                                        say(language, about, lines, subject, true, ++looks))
                        .orElseGet(() -> message(MessageIds.LOOK_PLAIN, subject, ++looks));
        final List<String> more = new ArrayList<>();
        final Set<ThingId> told = new HashSet<>(known.characters());
        for (String id : packs.maps().get(map).things().keySet()) {
            final ThingView view = known.things().get(new ThingId(map, id));
            if (view != null && view.inSight() && view.undisturbed() && !told.contains(view.id())) {
                initial(view, known)
                        .ifPresent(
                                text -> {
                                    more.add(text);
                                    told.add(view.id());
                                });
            }
        }
        final List<ThingView> others =
                known.things().values().stream()
                        .filter(view -> view.inSight() && view.at().map().equals(map))
                        .filter(view -> !told.contains(view.id()))
                        // What is in or on someone is told by looking at them
                        .filter(view -> view.relation() == null || view.relation() == Relation.ON)
                        .filter(view -> packs.rules().isListed(packs.blueprint(view.blueprint())))
                        .toList();
        if (!others.isEmpty()) {
            more.add(
                    message(
                            MessageIds.LOOK_OTHERS,
                            new Subject(
                                    language -> Map.of(MessageIds.THINGS, names(language, others)),
                                    Set.of(),
                                    new HashSet<>()),
                            ++looks));
        }
        return join(main, more);
    }

    private Value mapName(@NonNull Sayings language, @NonNull String map) {
        final List<String> chain = List.of(Sayings.MAP + map);
        return Stream.concat(Stream.of(language), languages.stream())
                .map(one -> one.name(chain))
                .filter(Objects::nonNull)
                .findFirst()
                .<Value>map(name -> new Value.Named(name, 1, Set.of(Value.PROPER)))
                .orElseGet(() -> Value.proper(map));
    }

    /**
     * What a map's language file says about a thing nobody has moved.
     *
     * @param view The thing.
     * @param known Whom it is for.
     * @return The text, with remarks about what it doesn't tell, or empty if none fits.
     */
    private Optional<String> initial(@NonNull ThingView view, @NonNull Known known) {
        final String about = PackLanguage.THING + view.id();
        final Subject subject =
                new Subject(
                        language -> values(language, view, known),
                        compared(INITIAL + " " + about, facts(view, known)),
                        new HashSet<>());
        return first(
                        language -> language.text(List.of(about), INITIAL),
                        (language, lines) ->
                                say(language, INITIAL + " " + about, lines, subject, true, ++looks))
                .map(text -> join(text, remarks(subject, true)));
    }

    private static ThingView view(@NonNull ThingId thing, @NonNull Known known) {
        final ThingView out = known.things().get(thing);
        if (out == null) {
            throw new IllegalArgumentException("Nobody knows " + thing);
        }
        return out;
    }

    /**
     * Compare what is true now with the last look, which this one replaces.
     *
     * @param about What was looked at.
     * @param facts What is true now.
     * @return That, and what is new and gone.
     */
    private Set<String> compared(@NonNull String about, @NonNull Collection<String> facts) {
        final Set<String> out = new HashSet<>(facts);
        final Set<String> before = seen.put(about, Set.copyOf(facts));
        if (before != null) {
            out.add(AGAIN);
            facts.stream().filter(fact -> !before.contains(fact)).forEach(f -> out.add(NEW + f));
            before.stream().filter(fact -> !facts.contains(fact)).forEach(f -> out.add(GONE + f));
        }
        return out;
    }

    private Optional<String> text(
            ThingId thing,
            @NonNull String blueprint,
            @NonNull String kind,
            @NonNull Subject subject,
            boolean isRemembered) {
        return first(
                language -> language.text(language.chain(thing, blueprint), kind),
                (language, lines) ->
                        say(
                                language,
                                kind + " " + thing + " " + blueprint,
                                lines,
                                subject,
                                isRemembered,
                                isRemembered ? ++looks : 0));
    }

    private String join(@NonNull String main, @NonNull List<String> remarks) {
        final List<String> all = new ArrayList<>(List.of(main));
        all.addAll(remarks);
        return languages.getFirst().wording.join(all);
    }

    /**
     * What to say about the facts nothing told yet. They count as told after this.
     *
     * @param subject What it is about.
     * @param isRemembered Whether to repeat as little as possible.
     * @return The remarks, the most striking first.
     */
    private List<String> remarks(@NonNull Subject subject, boolean isRemembered) {
        final Map<String, Integer> ranks = new LinkedHashMap<>();
        for (String fact : subject.facts()) {
            // That something just happened says that it is so
            if (!subject.told().contains(plain(fact)) && !subject.told().contains(fact)) {
                languages.stream()
                        .map(language -> language.remarks.get(fact))
                        .filter(Objects::nonNull)
                        .findFirst()
                        .ifPresent(remark -> ranks.put(fact, remark.rank()));
            }
        }
        ranks.keySet().removeIf(fact -> ranks.containsKey(NEW + fact));
        final List<String> out = new ArrayList<>();
        ranks.entrySet().stream()
                .sorted(
                        Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                                .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .forEach(
                        fact -> {
                            tell(fact, subject.told());
                            first(
                                            language -> language.remarks.get(fact),
                                            (language, remark) ->
                                                    say(
                                                            language,
                                                            fact,
                                                            remark.lines(),
                                                            subject,
                                                            isRemembered,
                                                            isRemembered ? ++looks : 0))
                                    .ifPresent(out::add);
                        });
        return out;
    }

    /**
     * One of the texts about a thing, ready to print. If its kind has remarks, what is to be seen
     * of the thing comes after it.
     *
     * @param thing The thing.
     * @param kind The kind of text.
     * @param known Whom it is for.
     * @param more Other facts, for what the thing's states don't say.
     * @return The text, or empty if the thing has none of that kind.
     * @throws IllegalArgumentException If they don't know the thing.
     */
    public Optional<String> text(
            @NonNull ThingId thing,
            @NonNull String kind,
            @NonNull Known known,
            @NonNull Collection<String> more) {
        final ThingView view = view(thing, known);
        final Set<String> facts = facts(view, known);
        facts.addAll(more);
        final Subject subject =
                new Subject(language -> values(language, view, known), facts, new HashSet<>());
        final Info.TextKind declared = packs.rules().info().texts().get(kind);
        return text(thing, view.blueprint(), kind, subject, false)
                .map(
                        text ->
                                declared != null && declared.hasRemarks()
                                        ? join(text, remarks(subject, false))
                                        : text);
    }

    /**
     * Everything there is to show about a thing.
     *
     * @param thing The thing.
     * @param known Whom it is for.
     * @param more Other facts, for what the thing's states don't say.
     * @return The card. What is to be seen is told once, by the first text it goes with.
     * @throws IllegalArgumentException If they don't know the thing.
     */
    public ItemCard card(
            @NonNull ThingId thing, @NonNull Known known, @NonNull Collection<String> more) {
        final ThingView view = view(thing, known);
        final Set<String> facts = facts(view, known);
        facts.addAll(more);
        return card(
                thing,
                packs.blueprint(view.blueprint()),
                new Subject(language -> values(language, view, known), facts, new HashSet<>()));
    }

    /**
     * Everything there is to show about a kind of thing.
     *
     * @param blueprint The ID of the kind of thing.
     * @return The card.
     */
    public ItemCard card(@NonNull String blueprint) {
        return card(
                null,
                packs.blueprint(blueprint),
                new Subject(
                        language ->
                                Map.of(
                                        MessageIds.THING,
                                        new Value.Named(
                                                name(language, null, blueprint), 1, Set.of())),
                        Set.of(),
                        new HashSet<>()));
    }

    private ItemCard card(ThingId thing, @NonNull Blueprint kind, @NonNull Subject subject) {
        final List<ItemCard.Entry> entries = new ArrayList<>();
        packs.rules().facts(kind).forEach(fact -> entries.add(entry(fact)));
        final List<ItemCard.Text> texts = new ArrayList<>();
        for (Info.TextKind text : packs.rules().info().texts().values()) {
            text(thing, kind.id(), text.id(), subject, false)
                    .map(main -> text.hasRemarks() ? join(main, remarks(subject, false)) : main)
                    .ifPresent(
                            whole -> texts.add(new ItemCard.Text(text.id(), text.style(), whole)));
        }
        return new ItemCard(
                kind.id(),
                message(MessageIds.CARD_TITLE, subject, 0),
                picture(kind),
                entries,
                texts);
    }

    private ItemCard.Entry entry(@NonNull Fact fact) {
        for (Sayings language : languages) {
            final Sayings.Info own = language.info.get(fact.id() + "." + fact.tag());
            final Sayings.Info info = own == null ? language.info.get(fact.id()) : own;
            if (info != null) {
                return new ItemCard.Entry(
                        fact,
                        info.name(),
                        language.wording.say(
                                new Line(List.of(), info.text()), values(language, fact), TAG));
            }
        }
        return new ItemCard.Entry(fact, null, fact.id());
    }

    private static Map<String, Value> values(@NonNull Sayings language, @NonNull Fact fact) {
        final Map<String, Value> out = new HashMap<>();
        if (fact.tag() != null) {
            final Map<String, Object> name = language.tags.get(fact.tag());
            out.put(
                    TAG,
                    name == null
                            ? Value.proper(fact.tag())
                            : new Value.Named(name, 1, Set.of(Value.PROPER)));
        }
        fact.amounts()
                .forEach(
                        (name, amount) -> {
                            final Value least = number(amount.least());
                            final Value most = number(amount.most());
                            out.put(name + LEAST, least);
                            out.put(name + MOST, most);
                            out.put(name, amount(language, amount, least, most));
                        });
        return out;
    }

    private static Value amount(
            @NonNull Sayings language,
            @NonNull Fact.Amount amount,
            @NonNull Value least,
            @NonNull Value most) {
        if (!amount.units().isEmpty()) {
            return units(language, amount.units());
        }
        if (amount.isFixed()) {
            return most;
        }
        return new Value.Text(
                amount.dice() == null ? language.range(least, most) : language.dice(amount.dice()));
    }

    private static Value units(@NonNull Sayings language, @NonNull List<Fact.Count> units) {
        return new Value.Several(
                units.stream()
                        .map(
                                unit ->
                                        (Value)
                                                new Value.Named(
                                                        language.units.getOrDefault(
                                                                unit.unit(),
                                                                Map.of(
                                                                        LanguageReader.KEY_NAME,
                                                                        unit.unit())),
                                                        unit.count(),
                                                        Set.of(Value.AMOUNT)))
                        .toList());
    }

    private Value coins(@NonNull Sayings language, int amount) {
        return units(language, packs.rules().info().coins(amount));
    }

    private Value goods(@NonNull Sayings language, @NonNull Map<String, Integer> kinds) {
        return new Value.Several(
                kinds.entrySet().stream()
                        .<Value>map(
                                one ->
                                        new Value.Named(
                                                name(language, null, one.getKey()),
                                                one.getValue(),
                                                Set.of()))
                        .toList());
    }

    private static Value number(long thousandths) {
        return new Value.Number(BigDecimal.valueOf(thousandths, DECIMALS));
    }

    /**
     * What something to do is called.
     *
     * @param name Its name.
     * @param text What it does.
     */
    public record Label(@NonNull String name, @NonNull String text) {}

    /**
     * What to call something that can be done.
     *
     * @param action The ID of an action or a {@link GameCommand}.
     * @return Its name, or its ID if nobody wrote one.
     */
    public Label label(@NonNull String action) {
        return languages.stream()
                .map(language -> language.labels.get(action))
                .filter(Objects::nonNull)
                .findFirst()
                .map(label -> new Label(label.name(), label.text()))
                .orElseGet(() -> new Label(action, ""));
    }

    /**
     * A word for how a check went.
     *
     * @param degree What the rules call it.
     * @return The word, or empty if nothing needs to be said.
     */
    public Optional<String> degree(@NonNull String degree) {
        return languages.stream()
                .map(language -> language.degrees.get(degree))
                .filter(Objects::nonNull)
                .findFirst();
    }

    /**
     * What to call something that is added to a check.
     *
     * @param add What the rules call it.
     * @return Its name, or that if nobody wrote one.
     */
    public String bonus(@NonNull String add) {
        return languages.stream()
                .map(language -> language.adds.get(add))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(add);
    }

    /**
     * What a skill is called.
     *
     * @param skill What the rules call it.
     * @return Its name, or what the rules call it if no language has one.
     */
    public String skill(@NonNull String skill) {
        return languages.stream()
                .map(language -> language.skills.get(skill))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(skill);
    }

    /**
     * What is to be seen of a thing, and what to call it, without what looking at it says.
     *
     * @param thing The thing.
     * @param known Whom it is for.
     * @return The remarks, the most striking first.
     * @throws IllegalArgumentException If they don't know the thing.
     */
    public List<String> remarks(@NonNull ThingId thing, @NonNull Known known) {
        final ThingView view = view(thing, known);
        return remarks(
                new Subject(
                        language -> values(language, view, known),
                        facts(view, known),
                        new HashSet<>()),
                false);
    }

    /**
     * What to call a thing or a place, such as in a list.
     *
     * @param thing What.
     * @param known Whom it is for.
     * @return The name.
     */
    public String title(@NonNull ThingId thing, @NonNull Known known) {
        return say(MessageIds.CARD_TITLE, known, Map.of(MessageIds.THING, thing));
    }

    /**
     * What one person says.
     *
     * @param who Who, or null if that is somebody the player doesn't know of.
     * @param text What they say.
     */
    public record Speech(ThingId who, @NonNull String text) {}

    /**
     * Put what was said in a conversation into words.
     *
     * @param said What was said.
     * @param known Whom it is for.
     * @return What is said, one after the other. For a reply that isn't said aloud, that is
     *     nothing.
     */
    public List<Speech> speak(@NonNull ToClient.Said said, @NonNull Known known) {
        final Dialog<Formula, Consequence> dialog = packs.talks().dialogs().get(said.dialog());
        final Map<String, ThingId> cast = new HashMap<>();
        said.cast().forEach(part -> cast.put(part.role(), part.who()));
        final Dialog.Line<Formula, Consequence> line = dialog.lines().get(said.name());
        // Everyone has the same to say about something, but in their own voice
        final boolean isTopic = DialogRunner.found(said.name()) != null;
        final String by =
                isTopic ? dialog.partner() : line == null ? Dialog.ACTOR : dialog.speaker(line);
        cast.put(Manners.SPEAKER, cast.get(by));
        cast.put(
                Manners.LISTENER,
                cast.get(Dialog.ACTOR.equals(by) ? dialog.partner() : Dialog.ACTOR));
        final Dialog.Member member = dialog.cast().get(by);
        final ThingView view = cast.get(by) == null ? null : known.things().get(cast.get(by));
        final List<String> kinds =
                TalkWords.kinds(
                        packs,
                        view != null ? view.blueprint() : member == null ? null : member.who());
        for (Sayings language : languages) {
            final TalkWords.Said ways =
                    language.talk.said(packs.talks(), said.dialog(), said.name(), kinds);
            if (ways != null) {
                return speeches(
                        language,
                        ways,
                        new Moment(cast, Set.copyOf(said.facts()), by, said.roll()),
                        known);
            }
        }
        return List.of(new Speech(cast.get(by), said.name()));
    }

    /**
     * When something is said.
     *
     * @param cast Who takes part, by what the words call them.
     * @param facts What is true.
     * @param by Who says it, unless the words say so.
     * @param roll Decides between ways to say it.
     */
    private record Moment(
            @NonNull Map<String, ThingId> cast,
            @NonNull Set<String> facts,
            @NonNull String by,
            int roll) {}

    private List<Speech> speeches(
            @NonNull Sayings language,
            @NonNull TalkWords.Said from,
            @NonNull Moment moment,
            @NonNull Known known) {
        // What was written for coming back is the only right thing to say then, and likewise what
        // was written for people who can't stand each other
        List<Words.Way> right =
                from.ways().stream().filter(way -> moment.facts().containsAll(way.when())).toList();
        for (Predicate<String> kind : TalkFacts.DECISIVE) {
            final List<Words.Way> closer =
                    right.stream().filter(way -> way.when().stream().anyMatch(kind)).toList();
            right = closer.isEmpty() ? right : closer;
        }
        // Which way to say it depends on the facts alone, and which were said before on what they
        // say, since not everyone can say all of them
        final Map<String, Words.Way> ways = new LinkedHashMap<>();
        right.forEach(way -> ways.put(way.when() + way.said().toString(), way));
        final Line chosen =
                language.wording
                        .choose(
                                ways.entrySet().stream()
                                        .map(way -> new Line(way.getValue().when(), way.getKey()))
                                        .toList(),
                                moment.facts(),
                                Map.of(),
                                Narration::weight,
                                said.computeIfAbsent(
                                        TALK + from.from(), key -> new LinkedHashSet<>()),
                                moment.roll())
                        .orElse(null);
        if (chosen == null) {
            return List.of();
        }
        final Map<String, Value> values = new HashMap<>();
        moment.cast()
                .forEach(
                        (role, who) -> {
                            if (who != null) {
                                values.put(role, value(language, who, known));
                            }
                        });
        return ways.get(chosen.text()).said().stream()
                .map(
                        one ->
                                new Speech(
                                        moment.cast()
                                                .get(one.who() == null ? moment.by() : one.who()),
                                        language.wording.say(
                                                new Line(List.of(), one.text()), values, null)))
                .toList();
    }

    /**
     * Put into words what someone says without being spoken to.
     *
     * @param barked What.
     * @param known Whom it is for.
     * @return What is said, one after the other.
     */
    public List<Speech> remark(@NonNull ToClient.Barked barked, @NonNull Known known) {
        final Map<String, ThingId> cast = new HashMap<>();
        barked.cast().forEach(part -> cast.put(part.role(), part.who()));
        for (Sayings language : languages) {
            final Words words = language.talk.barks().get(barked.bark());
            if (words != null) {
                return speeches(
                        language,
                        new TalkWords.Said(barked.bark(), words.ways()),
                        new Moment(
                                cast, Set.copyOf(barked.facts()), Manners.SPEAKER, barked.roll()),
                        known);
            }
        }
        return List.of();
    }

    /**
     * What it is called that someone thinks of someone else.
     *
     * @param attitude What the rules call it.
     * @return The word, or what the rules call it if nobody wrote one.
     */
    public String attitude(@NonNull String attitude) {
        return languages.stream()
                .map(language -> language.attitudes.get(attitude))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(attitude);
    }

    /**
     * What a menu calls a reply.
     *
     * @param dialog The ID of the dialog.
     * @param reply The name of the reply.
     * @return The text, or the name if nobody wrote one.
     */
    public String pick(@NonNull String dialog, @NonNull String reply) {
        return languages.stream()
                .map(language -> language.talk.find(packs.talks(), dialog, reply))
                .filter(words -> words != null && words.pick() != null)
                .map(Words::pick)
                .findFirst()
                .orElse(reply);
    }

    /**
     * What else can be typed to pick a reply.
     *
     * @param dialog The ID of the dialog.
     * @param reply The name of the reply.
     * @return The texts, in the language that players type in.
     */
    public List<String> alsoPicked(@NonNull String dialog, @NonNull String reply) {
        final Words words = languages.getFirst().talk.find(packs.talks(), dialog, reply);
        return words == null ? List.of() : words.also();
    }

    /**
     * Whether a kind of person has a name for those who know them.
     *
     * @param kind The ID of the kind.
     * @return True if so.
     */
    public boolean hasProperName(@NonNull String kind) {
        return name(languages.getFirst(), null, kind).get(PackLanguage.KEY_PROPER_NAME) != null;
    }

    /**
     * What there is to read about a quest.
     *
     * @param quest The ID of the quest.
     * @param state The state it is in, or {@link Quest#NAME} for what it is called.
     * @return The text, or what was asked for if nobody wrote one.
     */
    public String quest(@NonNull String quest, @NonNull String state) {
        return languages.stream()
                .map(language -> language.quests.getOrDefault(quest, Map.of()).get(state))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(Quest.NAME.equals(state) ? quest : state);
    }

    /**
     * The picture of a kind of thing, or of what it builds on. The last pack that has one decides.
     *
     * @param kind The kind of thing.
     * @return The file, or null if there is none.
     */
    private Path picture(@NonNull Blueprint kind) {
        Blueprint now = kind;
        while (now != null) {
            final String name = PICTURES_FOLDER + "/" + PackIds.nameOf(now.id()) + PICTURE;
            for (PackFile file : packs.packs().files(name).reversed()) {
                if (packs.packs().mayUse(file.pack(), PackIds.packOf(now.id()))) {
                    return file.path();
                }
            }
            now = now.parent() == null ? null : packs.blueprint(now.parent());
        }
        return null;
    }
}
