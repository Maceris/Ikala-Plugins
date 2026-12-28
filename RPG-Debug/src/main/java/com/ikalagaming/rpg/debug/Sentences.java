package com.ikalagaming.rpg.debug;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.message.Step;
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
import java.util.List;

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
        map = id;
        final PackLibrary library = PackLibrary.find(folders);
        found.addAll(library.problems());
        final List<String> out = new ArrayList<>();
        try {
            packs = LoadedPacks.load(PackSet.resolve(library, List.of(pack)));
            language = PackLanguage.read(packs, PackLanguage.SOURCE, found).orElse(null);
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
}
