package com.ikalagaming.rpg.debug;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Order;

import lombok.Getter;
import lombok.NonNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Someone on a map who knows all of it, and how what they say is understood. Nothing plays the
 * game: doing something only changes what they know, the way the parser expects it.
 */
final class Sentences {

    /** How far the speaker starts from everything, in thousandths of a meter. */
    private static final int CLEAR = 500;

    /** Where the packs are. */
    private final List<Path> folders;

    /** The map's ID. */
    @Getter private String map = "";

    /** Everything in its packs, or null if they are broken. */
    @Getter private LoadedPacks packs;

    /** The language, or null if there is none. */
    private PackLanguage language;

    /** What words things, or null if there is no language. */
    private Narration narration;

    /** States that things are looked at in, although they aren't in them. */
    private final Map<ThingId, List<State>> pretended = new HashMap<>();

    /** What the game answers if what was typed can't be done, or empty. */
    @Getter private String reply = "";

    /** What the speaker knows by now, or null if the packs are broken. */
    @Getter private KnownWorld world;

    /** Where the speaker stands. */
    @Getter private Point at = Point.ZERO;

    /** What "it" could mean. */
    private List<List<ThingId>> mentioned = List.of();

    /** What was typed. */
    @Getter private String text = "";

    /** How that is understood, or null if nothing was typed or something is broken. */
    @Getter private Explanation<ThingId> explanation;

    /** What is wrong with the packs, one line each. */
    @Getter private List<String> problems = List.of();

    /** Goes up whenever {@link #world} changes. */
    @Getter private int version;

    /**
     * Try out sentences.
     *
     * @param folders Folders with packs in them.
     */
    Sentences(@NonNull List<Path> folders) {
        this.folders = List.copyOf(folders);
    }

    /**
     * Every pack there is to choose from.
     *
     * @return Their IDs.
     */
    List<String> packIds() {
        return List.copyOf(PackLibrary.find(folders).packs().keySet());
    }

    /**
     * Every map of the packs that are loaded.
     *
     * @return Their IDs.
     */
    List<String> maps() {
        return packs == null ? List.of() : List.copyOf(packs.maps().keySet());
    }

    /**
     * Read the packs again, and start over on a map of theirs.
     *
     * @param id The map's ID, or just a pack's for its first map.
     */
    void open(@NonNull String id) {
        final int end = id.indexOf(':');
        final String pack = end < 0 ? id : id.substring(0, end);
        final Problems found = new Problems();
        packs = null;
        language = null;
        narration = null;
        map = id;
        final PackLibrary library = PackLibrary.find(folders);
        found.addAll(library.problems());
        final List<String> out = new ArrayList<>();
        try {
            packs = LoadedPacks.load(PackSet.resolve(library, List.of(pack)));
            language = PackLanguage.read(packs, PackLanguage.SOURCE, found).orElse(null);
            narration = language == null ? null : new Narration(packs, List.of(language));
            if (language == null) {
                out.add(DebugStrings.format("NO_LANGUAGE"));
            }
            if (!packs.maps().containsKey(id)) {
                map =
                        packs.maps().keySet().stream()
                                .filter(other -> other.startsWith(pack + ":"))
                                .findFirst()
                                .orElse("");
            }
        } catch (PackException e) {
            e.getProblems().forEach(problem -> out.add(problem.toString()));
        }
        found.all().forEach(problem -> out.add(problem.toString()));
        problems = List.copyOf(out);
        at = middle();
        startOver();
    }

    /**
     * Somewhere to stand to start with.
     *
     * @return The free place closest to the middle of the first room, or of nothing if there is no
     *     room.
     */
    private Point middle() {
        final GameMap here = packs == null ? null : packs.maps().get(map);
        if (here == null || here.rooms().isEmpty()) {
            return Point.ZERO;
        }
        final Shape room = here.rooms().values().iterator().next().shape();
        final Point least = room.least();
        final Point most = room.most();
        final Point middle = new Point((least.x() + most.x()) / 2, (least.y() + most.y()) / 2);
        final List<Point> places = new ArrayList<>(List.of(middle));
        for (int x = least.x() + CLEAR; x < most.x(); x += CLEAR) {
            for (int y = least.y() + CLEAR; y < most.y(); y += CLEAR) {
                places.add(new Point(x, y));
            }
        }
        return places.stream()
                .filter(room::contains)
                .filter(place -> isFree(here, place))
                .min(Comparator.comparingDouble(middle::distance))
                .orElse(middle);
    }

    private boolean isFree(@NonNull GameMap here, @NonNull Point place) {
        return here.things().values().stream()
                .filter(thing -> thing.place().holder() == null && thing.place().up() == 0)
                .noneMatch(
                        thing -> {
                            final Size size = packs.blueprint(thing.blueprint()).size();
                            if (size == null) {
                                return false;
                            }
                            final double reach =
                                    size.isRound()
                                            ? size.radius()
                                            : Math.hypot(size.width(), size.depth()) / 2;
                            return thing.place().at().distance(place) < reach + CLEAR;
                        });
    }

    /** Put everything back where it starts. */
    void startOver() {
        mentioned = List.of();
        pretended.clear();
        world = packs == null || map.isEmpty() ? null : KnownWorld.ofMap(packs, map, at);
        ++version;
        explain();
    }

    /**
     * Stand somewhere else, which decides what is closest. Everything starts over.
     *
     * @param where Where.
     */
    void standAt(@NonNull Point where) {
        at = where;
        startOver();
    }

    /**
     * Say something.
     *
     * @param typed What.
     */
    void type(@NonNull String typed) {
        text = typed;
        explain();
    }

    private void explain() {
        explanation =
                world == null || language == null || text.isBlank()
                        ? null
                        : language.explain(text, world, mentioned);
        reply = explanation == null ? "" : narration.answer(explanation.answer()).orElse("");
    }

    /**
     * What the game would be told to do.
     *
     * @param answer How something was understood.
     * @return The steps, or none if it isn't clear.
     */
    List<Step> steps(@NonNull Answer<ThingId> answer) {
        return answer instanceof Answer.Understood<ThingId> clear ? world.steps(clear) : List.of();
    }

    /**
     * Go on as if something had been done, so that "it" and what is in hand can be tried out.
     *
     * @param answer How it was understood. Nothing happens if it isn't clear.
     */
    void carryOut(@NonNull Answer<ThingId> answer) {
        if (answer instanceof Answer.Understood<ThingId> clear) {
            for (Order<ThingId> order : clear.orders()) {
                world = world.after(order);
            }
            mentioned = clear.mentioned();
            ++version;
            explain();
        }
    }

    /**
     * What "it" could mean now.
     *
     * @return The things, the most likely first.
     */
    List<ThingId> mentioned() {
        return mentioned.stream().flatMap(List::stream).toList();
    }

    /**
     * The things that can be looked at.
     *
     * @return Everything on the map, or nothing if something is broken.
     */
    List<ThingId> things() {
        return world == null || narration == null
                ? List.of()
                : world.known().stream().sorted(Comparator.comparing(ThingId::id)).toList();
    }

    /**
     * The kinds of things there are.
     *
     * @return Their IDs.
     */
    List<String> kinds() {
        return packs == null || narration == null
                ? List.of()
                : packs.definitions().blueprints().values().stream()
                        .filter(Blueprint::canBeMade)
                        .map(Blueprint::id)
                        .toList();
    }

    /**
     * What the speaker knows, with the states that are pretended.
     *
     * @return It, for {@link Narration}.
     */
    Known known() {
        final List<ThingView> out = new ArrayList<>();
        for (ThingId thing : things()) {
            final ThingView view = world.view(thing);
            out.add(
                    new ThingView(
                            thing,
                            view.blueprint(),
                            view.at(),
                            view.relation(),
                            view.holder(),
                            pretended.getOrDefault(thing, view.states()),
                            view.lostAt(),
                            view.undisturbed()));
        }
        return Known.of(out, world.self() == null ? List.of() : List.of(world.self()));
    }

    /**
     * The groups of states a thing has.
     *
     * @param thing One of {@link #things()}.
     * @return The groups.
     */
    List<StateGroup> groups(@NonNull ThingId thing) {
        final Blueprint kind = packs.blueprint(world.view(thing).blueprint());
        return packs.definitions().states().values().stream()
                .filter(group -> group.isFor(kind))
                .toList();
    }

    /**
     * Look at a thing as if it were in some state. How sentences are understood stays the same.
     *
     * @param thing One of {@link #things()}.
     * @param state The state.
     */
    void pretend(@NonNull ThingId thing, @NonNull State state) {
        final List<State> states = new ArrayList<>(known().things().get(thing).states());
        states.removeIf(other -> other.group().equals(state.group()));
        states.add(state);
        pretended.put(thing, List.copyOf(states));
        ++version;
    }

    /**
     * What looking at a thing says.
     *
     * @param thing One of {@link #things()}.
     * @return The text.
     */
    String look(@NonNull ThingId thing) {
        return narration.look(thing, known(), List.of());
    }

    /**
     * Everything there is to show about a thing.
     *
     * @param thing One of {@link #things()}.
     * @return The card.
     */
    ItemCard card(@NonNull ThingId thing) {
        return narration.card(thing, known(), List.of());
    }

    /**
     * Everything there is to show about a kind of thing.
     *
     * @param kind One of {@link #kinds()}.
     * @return The card.
     */
    ItemCard card(@NonNull String kind) {
        return narration.card(kind);
    }
}
