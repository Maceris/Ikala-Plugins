package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.space.KnownMap;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Walls;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * What the player does with the mouse. It turns what is under it into orders, and tells beforehand
 * what would come of a click. Everything it does goes through the {@link TextPlayer}, so it can do
 * nothing that couldn't be typed. For one thread.
 */
public final class Pointing {

    /** What isn't higher than this is as good as the floor, in thousandths of a meter. */
    private static final int FLAT = 20;

    /** How near a way passes something for it to matter, in thousandths of a meter. */
    private static final int CLOSE = 250;

    private final LoadedPacks packs;
    private final TextPlayer player;

    /** The walls of the maps seen so far, by map. They never change. */
    private final Map<String, Walls> walls = new HashMap<>();

    /**
     * What the player knows.
     *
     * @return It, or null before there is anything.
     */
    @Getter private Moment now;

    /** The map the character is on, made when something needs it. */
    private KnownMap map;

    /**
     * The thing under the mouse.
     *
     * @return It, or null.
     */
    @Getter private ThingId thing;

    /** The place on the floor under the mouse, or null. */
    private Point place;

    /**
     * The open menu.
     *
     * @return It, or null.
     */
    @Getter private Menu menu;

    /**
     * What it has to be picked for what it is done with.
     *
     * @return It, or null. Its {@link Choice#instruments} are what there is.
     */
    @Getter private Choice picking;

    /** What {@link #picking} is done to. */
    private ThingId pickingFor;

    private boolean pickingThen;

    /**
     * What waits for a target.
     *
     * @return It, or null.
     */
    @Getter private Aim aim;

    /** What {@link #preview} gave last, or null if it is out of date. */
    private Preview preview;

    private boolean isPreviewed;

    /**
     * Start with nothing under the mouse.
     *
     * @param packs The packs.
     * @param player Who does what is clicked.
     */
    public Pointing(@NonNull LoadedPacks packs, @NonNull TextPlayer player) {
        this.packs = packs;
        this.player = player;
    }

    /** Take in what has changed since. What waits for something that is gone is forgotten. */
    public void refresh() {
        final Moment next = player.now();
        if (next == now) {
            return;
        }
        final boolean isOther = now != null && next != null && !now.self().equals(next.self());
        now = next;
        map = null;
        isPreviewed = false;
        if (now == null || isOther) {
            cancel();
            return;
        }
        if (thing != null && !knows(thing)) {
            thing = null;
        }
        if (aim != null && !knows(aim.instrument())) {
            aim = null;
        }
        if (picking != null && !knows(pickingFor)) {
            picking = null;
        }
        if (menu != null) {
            menu = knows(menu.thing()) ? menuOf(menu.thing()) : null;
        }
    }

    private boolean knows(@NonNull ThingId what) {
        return now.known().things().containsKey(what);
    }

    /**
     * Say what the mouse is over.
     *
     * @param thing The thing, or null.
     * @param place The place on the floor, or null if it is over none.
     */
    public void hover(ThingId thing, Point place) {
        final ThingId known = now == null || thing == null || !knows(thing) ? null : thing;
        if (!Objects.equals(known, this.thing) || !Objects.equals(place, this.place)) {
            this.thing = known;
            this.place = place;
            isPreviewed = false;
        }
    }

    /**
     * Do what a click means: answer a question, do what waits for a target, or whatever is obvious
     * for what is under the mouse.
     *
     * @param then Whether to do it after what the character does already.
     */
    public void click(boolean then) {
        if (now == null) {
            return;
        }
        menu = null;
        picking = null;
        if (aim != null) {
            shoot(then);
            return;
        }
        if (thing != null && now.question() != null && player.answer(thing)) {
            return;
        }
        final Choice obvious = thing == null ? null : now.world().obvious(thing).orElse(null);
        if (obvious != null && !(isFlat(thing) && isWalking(obvious))) {
            choose(thing, obvious, then);
        } else if (place != null && !isOnSelf()) {
            player.walk(place, then);
        }
    }

    /** Do what waits for a target to what is under the mouse, or keep waiting if it can't be. */
    private void shoot(boolean then) {
        final Aim what = aim;
        final ThingId target = target();
        if (target != null) {
            if (now.world().whyNot(what.choice().action(), target, what.instrument()) == null) {
                aim = null;
                isPreviewed = false;
                player.act(
                        what.choice().action(),
                        Map.of(Rules.PATIENT, target, Rules.INSTRUMENT, what.instrument()),
                        then || what.then());
            }
        } else if (what.atPlaces() && place != null) {
            aim = null;
            isPreviewed = false;
            player.actAt(what.choice().action(), place, what.instrument(), then || what.then());
        }
    }

    /** What is aimed at, or null for the floor. What lies flat on it is no better a target. */
    private ThingId target() {
        return thing == null
                        || thing.equals(aim.instrument())
                        || aim.atPlaces() && place != null && isFlat(thing)
                ? null
                : thing;
    }

    /** Whether the mouse is over the character or what they carry, behind which nobody walks. */
    private boolean isOnSelf() {
        return thing != null && (thing.equals(now.self()) || now.world().isCarried(thing));
    }

    private boolean isFlat(@NonNull ThingId what) {
        final ThingView view = now.known().things().get(what);
        return view.holder() == null && packs.blueprint(view.blueprint()).size().height() <= FLAT;
    }

    private static boolean isWalking(@NonNull Choice choice) {
        return GameCommand.GO_TO.getId().equals(choice.action());
    }

    /** Open the menu for what is under the mouse, or stop aiming if that is what one is at. */
    public void menu() {
        if (!cancel() && thing != null) {
            open(thing);
        }
    }

    /**
     * Open the menu for a thing.
     *
     * @param what The thing.
     */
    public void open(@NonNull ThingId what) {
        if (now != null && knows(what)) {
            cancel();
            menu = menuOf(what);
        }
    }

    private Menu menuOf(@NonNull ThingId what) {
        final List<ThingId> inside = new ArrayList<>();
        final ThingView view = now.known().things().get(what);
        if (isWithinReachOfWords(view)) {
            for (Relation relation :
                    List.of(Relation.HELD_BY, Relation.WORN_BY, Relation.IN, Relation.ON)) {
                now.known().on(what, relation).stream().map(ThingView::id).forEach(inside::add);
            }
        }
        return new Menu(what, now.world().choices(what), inside);
    }

    /** Whether it makes sense to list what is with a thing. What others carry is theirs. */
    private boolean isWithinReachOfWords(@NonNull ThingView view) {
        return now.own().contains(view.id())
                || !Layout.isCreature(packs.blueprint(view.blueprint()));
    }

    /**
     * Give up on whatever is open or waits for something.
     *
     * @return Whether there was anything.
     */
    public boolean cancel() {
        final boolean was = menu != null || picking != null || aim != null;
        menu = null;
        picking = null;
        aim = null;
        isPreviewed &= !was;
        return was;
    }

    /**
     * Do something from the open menu, or go on to pick what else it takes.
     *
     * @param choice What. Nothing happens if it can't be done.
     * @param then Whether to do it after what the character does already.
     */
    public void choose(@NonNull Choice choice, boolean then) {
        if (menu != null && choice.reason() == null) {
            choose(menu.thing(), choice, then);
        }
    }

    private void choose(@NonNull ThingId what, @NonNull Choice choice, boolean then) {
        cancel();
        isPreviewed = false;
        if (choice.needsTarget()) {
            final ActionKind kind = packs.rules().actions().get(choice.action());
            aim = new Aim(choice, what, kind.aim() != null && kind.aim().place() != null, then);
        } else if (choice.needsInstrument()) {
            picking = choice;
            pickingFor = what;
            pickingThen = then;
        } else {
            act(
                    what,
                    choice,
                    choice.instruments().isEmpty() ? null : choice.instruments().getFirst(),
                    then);
        }
    }

    /**
     * Pick what to do {@link #getPicking} with.
     *
     * @param instrument What, or null for nothing.
     */
    public void pick(ThingId instrument) {
        if (picking != null) {
            final Choice choice = picking;
            picking = null;
            act(pickingFor, choice, instrument, pickingThen);
        }
    }

    /**
     * How likely {@link #getPicking} is to go well with something.
     *
     * @param instrument What, or null for nothing.
     * @return How likely, or null if there is nothing to tell.
     */
    public KnownWorld.Chance chanceWith(ThingId instrument) {
        return picking == null ? null : chance(picking.action(), pickingFor, instrument);
    }

    /**
     * How likely something in a menu is to go well.
     *
     * @param what What it is done to.
     * @param choice What it is.
     * @return How likely, or null if that depends on what it is done with or there is nothing to
     *     tell.
     */
    public KnownWorld.Chance chance(@NonNull ThingId what, @NonNull Choice choice) {
        return choice.needsTarget() || choice.needsInstrument() || choice.reason() != null
                ? null
                : chance(
                        choice.action(),
                        what,
                        choice.instruments().isEmpty() ? null : choice.instruments().getFirst());
    }

    private KnownWorld.Chance chance(
            @NonNull String action, @NonNull ThingId patient, ThingId instrument) {
        final ThingView root = map().root(patient);
        if (root == null) {
            return null;
        }
        final Way way = wayTo(root, now.world().range(action, instrument));
        return now.world()
                .chance(action, patient, instrument, map().distance(now.who(), way.end(), root));
    }

    private void act(
            @NonNull ThingId what, @NonNull Choice choice, ThingId instrument, boolean then) {
        if (GameCommand.PLAY_AS.getId().equals(choice.action())) {
            player.select(what);
            return;
        }
        player.act(
                choice.action(),
                instrument == null
                        ? Map.of(Rules.PATIENT, what)
                        : Map.of(Rules.PATIENT, what, Rules.INSTRUMENT, instrument),
                then);
    }

    private KnownMap map() {
        if (map == null) {
            final String id = now.who().at().map();
            map =
                    new KnownMap(
                            packs,
                            id,
                            walls.computeIfAbsent(
                                    id, one -> Walls.of(packs, packs.maps().get(one))),
                            now.known().things().values());
        }
        return map;
    }

    /**
     * What a click would come to now.
     *
     * @return It, or null if it would come to nothing worth showing.
     */
    public Preview preview() {
        if (!isPreviewed) {
            isPreviewed = true;
            preview = now == null || menu != null || picking != null ? null : look();
        }
        return preview;
    }

    private Preview look() {
        if (aim != null) {
            final KnownWorld.Range range =
                    now.world().range(aim.choice().action(), aim.instrument());
            final ThingId target = target();
            if (target != null) {
                return towards(target, aim.choice(), aim.instrument(), range);
            }
            return atPlace(range);
        }
        if (thing != null) {
            final Choice obvious = now.world().obvious(thing).orElse(null);
            if (obvious != null && !(isFlat(thing) && isWalking(obvious))) {
                if (GameCommand.PLAY_AS.getId().equals(obvious.action())) {
                    return null;
                }
                final ThingId with =
                        obvious.needsInstrument() || obvious.instruments().isEmpty()
                                ? null
                                : obvious.instruments().getFirst();
                return towards(thing, obvious, with, now.world().range(obvious.action(), with));
            }
        }
        return place == null || isOnSelf()
                ? null
                : preview(null, walk(place, at -> false), null, place, null, null);
    }

    private Preview atPlace(KnownWorld.Range range) {
        if (place == null || range == null || !aim.atPlaces()) {
            return preview(aim.choice(), stay(), range, null, null, null);
        }
        final Point at = now.who().at().at();
        final boolean isClose = isInRange(at, range.far());
        final Way way = isClose ? stay() : walk(place, from -> isInRange(from, range.near()));
        return preview(aim.choice(), way, range, place, null, null);
    }

    private boolean isInRange(@NonNull Point from, int range) {
        final int own = Layout.radius(packs.blueprint(now.who().blueprint()));
        return from.distance(place) <= own + (double) range && map().sees(now.who(), from, place);
    }

    private Preview towards(
            @NonNull ThingId target,
            @NonNull Choice choice,
            ThingId instrument,
            KnownWorld.Range range) {
        final boolean isAction = packs.rules().actions().containsKey(choice.action());
        final Choice.Reason reason =
                isAction && !choice.needsInstrument() || aim != null
                        ? now.world().whyNot(choice.action(), target, instrument)
                        : null;
        final ThingView root = map().root(target);
        if (reason != null || root == null) {
            return preview(choice, stay(), range, null, null, reason);
        }
        final Way way = wayTo(root, range);
        final int distance = map().distance(now.who(), way.end(), root);
        final KnownWorld.Chance chance =
                isAction ? now.world().chance(choice.action(), target, instrument, distance) : null;
        return preview(choice, way, range, root.at().at(), chance, null);
    }

    /**
     * Where someone would walk.
     *
     * @param path The way.
     * @param end Where they stop.
     * @param isThere Whether there is a way at all.
     */
    private record Way(@NonNull List<Point> path, @NonNull Point end, boolean isThere) {}

    private Way stay() {
        return new Way(List.of(), now.who().at().at(), true);
    }

    private Way walk(@NonNull Point to, @NonNull Predicate<Point> isThere) {
        return along(map().pathTo(now.who(), to), isThere);
    }

    private Way along(@NonNull List<Point> found, @NonNull Predicate<Point> isThere) {
        final Point from = now.who().at().at();
        if (found.isEmpty()) {
            return new Way(List.of(), from, false);
        }
        final List<Point> path = KnownMap.until(from, found, isThere);
        return new Way(path, path.getLast(), true);
    }

    /**
     * The way to where something can be done to a thing, which is the shorter the further it goes.
     */
    private Way wayTo(@NonNull ThingView root, KnownWorld.Range range) {
        final ThingView who = now.who();
        final Point from = who.at().at();
        final int enough = range == null ? Layout.REACH : range.far();
        if (root.id().equals(who.id()) || map().isInReach(who, from, root, enough)) {
            return stay();
        }
        return along(
                map().pathTo(who, root),
                at -> range != null && map().isInReach(who, at, root, range.near()));
    }

    private Preview preview(
            Choice choice,
            @NonNull Way way,
            KnownWorld.Range range,
            Point target,
            KnownWorld.Chance chance,
            Choice.Reason reason) {
        final ThingView who = now.who();
        final Point from = who.at().at();
        final long length = KnownMap.length(from, way.path());
        final ToClient.Member member = now.member(now.self());
        final boolean isTurn = member != null && member.mode() == ToClient.Mode.TURN;
        final int own = Layout.radius(packs.blueprint(who.blueprint()));
        return new Preview(
                choice,
                way.path(),
                length,
                map().effort(who, length),
                isTurn ? member.moveLeft() : Preview.NO_TURNS,
                way.isThere(),
                dangers(way.path()),
                range,
                way.end(),
                target,
                range != null
                        && target != null
                        && way.end().distance(target) > own + (double) range.near(),
                range != null && target != null && !map().sees(who, from, target),
                chance,
                reason);
    }

    private List<ThingId> dangers(@NonNull List<Point> path) {
        final List<ThingId> out = new ArrayList<>();
        if (path.isEmpty()) {
            return out;
        }
        final ThingView who = now.who();
        final int height = packs.blueprint(who.blueprint()).size().height();
        for (ThingView view : now.known().things().values()) {
            if (view.holder() == null
                    && !view.id().equals(who.id())
                    // What hangs higher up is out of reach
                    && view.at().up() < height
                    && view.at().map().equals(who.at().map())
                    && view.states().stream().anyMatch(this::isDangerous)
                    && isPassed(path, view)) {
                out.add(view.id());
            }
        }
        return out;
    }

    private boolean isDangerous(@NonNull State state) {
        return packs.rules().info().dangers().contains(state);
    }

    private boolean isPassed(@NonNull List<Point> path, @NonNull ThingView view) {
        final Point from = now.who().at().at();
        final Predicate<Point> isClose = at -> map().distance(now.who(), at, view) <= CLOSE;
        // Whoever starts next to it knows about it already
        return !isClose.test(from) && isClose.test(KnownMap.until(from, path, isClose).getLast());
    }
}
