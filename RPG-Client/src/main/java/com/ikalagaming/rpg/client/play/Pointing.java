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
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.space.KnownMap;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Walls;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What the player does with the mouse. It turns what is under it into orders, and tells beforehand
 * what would come of a click. Everything it does goes through the {@link TextPlayer}, so it can do
 * nothing that couldn't be typed. For one thread.
 */
public final class Pointing {

    /** The tag of those who can be hidden from. */
    private static final String PERSON = "person";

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

    /** Whether the player only wants to walk, whatever is in front of the place. */
    private boolean isWalking;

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

    /** What {@link #picking} is done to, or null if that is picked afterwards. */
    private ThingId pickingFor;

    private boolean pickingThen;

    /**
     * What waits for a target.
     *
     * @return It, or null.
     */
    @Getter private Aim aim;

    /** How much further what is dragged was turned, in thousandths of a degree. */
    private int turned;

    /** What {@link #fronts} gave last, or null if it is out of date. */
    private Map<ThingId, List<Point>> fronts;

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
        fronts = null;
        isPreviewed = false;
        if (now == null || isOther) {
            cancel();
            return;
        }
        if (thing != null && !knows(thing)) {
            thing = null;
        }
        if (aim != null && aim.instrument() != null && !knows(aim.instrument())) {
            aim = null;
        }
        if (picking != null && pickingFor != null && !knows(pickingFor)) {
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
     * @param isWalking Whether the player only wants to walk there and see how. Things don't count
     *     then, such as an open door in front of where they want to go.
     */
    public void hover(ThingId thing, Point place, boolean isWalking) {
        final boolean isOnlyWalking = isWalking && aim == null;
        final ThingId known =
                now == null || thing == null || isOnlyWalking || !knows(thing) ? null : thing;
        if (!Objects.equals(known, this.thing)
                || !Objects.equals(place, this.place)
                || isOnlyWalking != this.isWalking) {
            this.thing = known;
            this.place = place;
            this.isWalking = isOnlyWalking;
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

    /**
     * Start to drag a thing. Until {@link #drop} or {@link #cancel}, it waits for where it goes.
     *
     * @param what The thing.
     * @return Whether it is something one could drag, even if it can't be moved right now.
     */
    public boolean drag(@NonNull ThingId what) {
        if (now == null || !knows(what)) {
            return false;
        }
        final Choice moving = now.world().moving(what).orElse(null);
        if (moving == null) {
            return false;
        }
        cancel();
        isPreviewed = false;
        aim = new Aim(moving, what, true, false);
        turned = 0;
        return true;
    }

    /**
     * Turn what is dragged.
     *
     * @param degrees How far, clockwise from above.
     */
    public void turn(int degrees) {
        if (aim != null && aim.instrument() != null && isMoving()) {
            turned = Math.floorMod(turned + degrees * 1000, 360_000);
            isPreviewed = false;
        }
    }

    /**
     * Let go of what is dragged. It stays where it was if it can't go where the mouse is.
     *
     * @param then Whether to move it after what the character does already.
     */
    public void drop(boolean then) {
        if (now != null && aim != null) {
            shoot(then);
            cancel();
        }
    }

    /**
     * Put down something another character of the player's has, where the mouse is. Whoever has it
     * does it, so there is no telling beforehand how that goes.
     *
     * @param what The thing.
     * @param then Whether to do it after what that character does already.
     */
    public void dropOf(@NonNull ThingId what, boolean then) {
        if (now == null || place == null || !knows(what)) {
            return;
        }
        final ThingId owner = now.world().carrier(what).orElse(null);
        if (owner == null || !now.own().contains(owner)) {
            return;
        }
        now.world()
                .actingAs(owner)
                .moving(what)
                .filter(choice -> choice.reason() == null)
                .ifPresent(choice -> player.actAt(owner, choice.action(), place, what, 0, then));
    }

    /** Whether what waits for a target is to put a thing somewhere else. */
    private boolean isMoving() {
        return packs.rules().actions().get(aim.choice().action()).isMoving();
    }

    /** What aiming at a thing comes to. For moving things, that depends on what it is. */
    private Choice onto(@NonNull ThingId target) {
        if (aim.instrument() == null) {
            return now.world().choices(target).stream()
                    .filter(choice -> choice.action().equals(aim.choice().action()))
                    .filter(choice -> !choice.needsTarget())
                    .findFirst()
                    .orElse(null);
        }
        return isMoving()
                ? now.world().dragged(aim.instrument(), target).orElse(null)
                : aim.choice();
    }

    /** What it is done with if it is done to a thing, or null for bare hands. */
    private ThingId with(@NonNull Choice onto) {
        if (aim.instrument() != null) {
            return aim.instrument();
        }
        return onto.instruments().isEmpty() ? null : onto.instruments().getFirst();
    }

    /** Do what waits for a target to what is under the mouse, or keep waiting if it can't be. */
    private void shoot(boolean then) {
        final Aim what = aim;
        final ThingId target = target();
        if (what.choice().reason() != null) {
            return;
        }
        if (target != null) {
            final Choice onto = onto(target);
            final ThingId with = with(onto);
            if (now.world().whyNot(onto.action(), target, with) == null) {
                aim = null;
                isPreviewed = false;
                player.act(
                        onto.action(),
                        with == null
                                ? Map.of(Rules.PATIENT, target)
                                : Map.of(Rules.PATIENT, target, Rules.INSTRUMENT, with),
                        then || what.then());
            }
        } else if (what.atPlaces() && place != null) {
            final Preview.Landing landing = isMoving() ? preview().landing() : null;
            if (landing != null && !landing.isFree()) {
                return;
            }
            aim = null;
            isPreviewed = false;
            player.actAt(
                    what.choice().action(), place, what.instrument(), turned, then || what.then());
        }
    }

    /** What is aimed at, or null for the floor. What lies flat on it is no better a target. */
    private ThingId target() {
        return thing == null
                        || thing.equals(aim.instrument())
                        || aim.atPlaces() && place != null && isFlat(thing)
                        || onto(thing) == null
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
                    List.of(
                            Relation.HELD_BY,
                            Relation.WORN_BY,
                            Relation.CARRIED_BY,
                            Relation.IN,
                            Relation.ON)) {
                now.known().on(what, relation).stream().map(ThingView::id).forEach(inside::add);
            }
        }
        return new Menu(
                what,
                // A click next to it does as well
                now.world().choices(what).stream().filter(choice -> !isWalking(choice)).toList(),
                inside);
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

    /**
     * Begin with something that isn't about a thing under the mouse, such as an attack. If there is
     * a choice of what to do it with that is asked first, and then what to do it to.
     *
     * @param action The ID of the action.
     * @param then Whether to do it after what the character does already.
     */
    public void begin(@NonNull String action, boolean then) {
        if (now == null || now.member(now.self()).rolling()) {
            return;
        }
        cancel();
        isPreviewed = false;
        final ActionKind kind = packs.rules().actions().get(action);
        if (kind.self() == ActionKind.Self.ONLY) {
            player.act(action, Map.of(Rules.PATIENT, now.self()), then);
        } else if (kind.instrument() == null) {
            aim = new Aim(beginning(kind, List.of()), null, false, then);
        } else {
            picking = beginning(kind, now.world().instruments(action));
            pickingFor = null;
            pickingThen = then;
        }
    }

    private static Choice beginning(@NonNull ActionKind kind, @NonNull List<ThingId> instruments) {
        return new Choice(
                kind.id(),
                kind.instrument() == null ? Rules.PATIENT : Rules.INSTRUMENT,
                instruments,
                false,
                null,
                kind.harms(),
                0);
    }

    /**
     * Use an item for what it is there for. If that isn't one thing, its menu opens.
     *
     * @param item The item.
     * @param then Whether to do it after what the character does already.
     */
    public void use(@NonNull ThingId item, boolean then) {
        if (now == null || !knows(item)) {
            return;
        }
        final List<Choice> uses = Hotbar.uses(packs, now.world(), item);
        if (uses.size() == 1) {
            choose(item, uses.getFirst(), then);
        } else {
            open(item);
        }
    }

    private void choose(@NonNull ThingId what, @NonNull Choice choice, boolean then) {
        cancel();
        isPreviewed = false;
        final ActionKind kind = packs.rules().actions().get(choice.action());
        if (needsTarget(choice)) {
            aim(choice, what, then);
        } else if (choice.needsTarget()) {
            // There is only one target, whoever does it
            player.act(
                    choice.action(),
                    Map.of(Rules.PATIENT, now.self(), Rules.INSTRUMENT, what),
                    then);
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

    private void aim(@NonNull Choice choice, @NonNull ThingId with, boolean then) {
        final ActionKind kind = packs.rules().actions().get(choice.action());
        aim = new Aim(choice, with, kind.aim() != null && kind.aim().place() != null, then);
        turned = 0;
    }

    /**
     * Whether a target has to be picked for something in a menu.
     *
     * @param choice What it is.
     * @return True if so.
     */
    public boolean needsTarget(@NonNull Choice choice) {
        return choice.needsTarget()
                && packs.rules().actions().get(choice.action()).self() != ActionKind.Self.ONLY;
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
            if (pickingFor != null) {
                act(pickingFor, choice, instrument, pickingThen);
            } else if (instrument != null) {
                aim(choice, instrument, pickingThen);
            }
        }
    }

    /**
     * How likely {@link #getPicking} is to go well with something.
     *
     * @param instrument What, or null for nothing.
     * @return How likely, or null if there is nothing to tell.
     */
    public KnownWorld.Chance chanceWith(ThingId instrument) {
        return picking == null || pickingFor == null
                ? null
                : chance(picking.action(), pickingFor, instrument);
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
        final Way way = wayTo(now.who(), root, now.world().range(action, instrument));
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
     * Where others would notice those of the player's characters who hide.
     *
     * @param isAsked Whether the player wants to see it although the character doesn't hide.
     * @return For everyone in sight who isn't in the party, the far edge of what they see. Nothing
     *     if it doesn't matter.
     */
    public Map<ThingId, List<Point>> fronts(boolean isAsked) {
        final Hiding hiding = packs.rules().hiding();
        if (now == null
                || hiding == null
                || !isAsked && !now.who().states().contains(hiding.state())) {
            return Map.of();
        }
        if (fronts == null) {
            fronts = new LinkedHashMap<>();
            for (ThingView view : now.known().things().values()) {
                if (view.inSight()
                        && view.at().map().equals(now.who().at().map())
                        && now.member(view.id()) == null
                        && packs.blueprint(view.blueprint()).has(PERSON)
                        && packs.definitions().turns().helpless().stream()
                                .noneMatch(view.states()::contains)) {
                    fronts.put(view.id(), map().front(view, hiding));
                }
            }
        }
        return fronts;
    }

    /**
     * Have the character hide, or stop that, and everyone who stays with it.
     *
     * @param group Who stays together, with the character.
     */
    public void sneak(@NonNull Set<ThingId> group) {
        final Hiding hiding = packs.rules().hiding();
        if (now == null || hiding == null) {
            return;
        }
        final boolean isHidden = now.who().states().contains(hiding.state());
        for (ThingId who : group) {
            final ThingView view = now.known().things().get(who);
            if (view != null && view.states().contains(hiding.state()) == isHidden) {
                player.act(
                        who,
                        isHidden ? hiding.stop() : hiding.start(),
                        Map.of(Rules.PATIENT, who),
                        false);
            }
        }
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
                final Choice choice = onto(target);
                final ThingId with = with(choice);
                return towards(target, choice, with, now.world().range(choice.action(), with));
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
                : preview(null, walk(now.who(), place, at -> false), null, place, null, null, null);
    }

    private Preview atPlace(KnownWorld.Range range) {
        final Choice.Reason reason = aim.choice().reason();
        if (place == null || range == null || !aim.atPlaces() || reason != null) {
            return preview(
                    aim.choice(),
                    stay(now.who()),
                    range,
                    null,
                    null,
                    reason,
                    place == null || !isMoving()
                            ? null
                            : new Preview.Landing(aim.instrument(), place, 0, facing(), false));
        }
        final Way fetching = fetch(aim.instrument());
        final ThingView who = now.who().moved(fetching.end());
        final boolean isClose = isInRange(fetching.end(), range.far());
        final Way way =
                fetching.then(
                        isClose
                                ? stay(who)
                                : walk(who, place, from -> isInRange(from, range.near())));
        final Preview.Landing landing =
                isMoving()
                        ? new Preview.Landing(
                                aim.instrument(),
                                place,
                                0,
                                facing(),
                                way.isThere()
                                        && map().isFree(
                                                        now.known().things().get(aim.instrument()),
                                                        place,
                                                        who))
                        : null;
        return preview(aim.choice(), way, range, place, null, null, landing);
    }

    /** How what is moved is turned, which it keeps unless it was carried or the player turns it. */
    private int facing() {
        return turned
                + (now.world().isCarried(aim.instrument())
                        ? 0
                        : now.known().things().get(aim.instrument()).at().turn());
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
            return preview(choice, stay(now.who()), range, null, null, reason, null);
        }
        final Way fetching = fetch(instrument);
        final Way way = fetching.then(wayTo(now.who().moved(fetching.end()), root, range));
        final int distance = map().distance(now.who(), way.end(), root);
        final KnownWorld.Chance chance =
                isAction ? now.world().chance(choice.action(), target, instrument, distance) : null;
        final ActionKind kind = packs.rules().actions().get(choice.action());
        final Preview.Landing landing =
                aim != null && isMoving() && puts(kind, Relation.ON)
                        ? new Preview.Landing(
                                aim.instrument(),
                                root.at().at(),
                                root.at().up() + packs.blueprint(root.blueprint()).size().height(),
                                0,
                                true)
                        : null;
        return preview(choice, way, range, root.at().at(), chance, null, landing);
    }

    /** Whether what comes of an action is that the instrument is somewhere on the patient. */
    private static boolean puts(@NonNull ActionKind kind, @NonNull Relation relation) {
        return kind.outcome(ActionKind.ALWAYS).effects().stream()
                .anyMatch(
                        effect ->
                                effect instanceof Effect.Move move
                                        && Rules.INSTRUMENT.equals(move.what())
                                        && move.relation() == relation);
    }

    /**
     * Where someone would walk.
     *
     * @param path The way.
     * @param end Where they stop.
     * @param isThere Whether there is a way at all.
     */
    private record Way(@NonNull List<Point> path, @NonNull Point end, boolean isThere) {
        /** This way, and then another one. */
        private Way then(@NonNull Way next) {
            final List<Point> both = new ArrayList<>(path);
            both.addAll(next.path);
            return isThere ? new Way(both, next.end, next.isThere) : this;
        }
    }

    private static Way stay(@NonNull ThingView who) {
        return new Way(List.of(), who.at().at(), true);
    }

    /** The way to where something can be picked up, if it isn't carried already. */
    private Way fetch(ThingId instrument) {
        final ThingView root =
                instrument == null || now.world().isCarried(instrument)
                        ? null
                        : map().root(instrument);
        return root == null ? stay(now.who()) : wayTo(now.who(), root, null);
    }

    private Way walk(@NonNull ThingView who, @NonNull Point to, @NonNull Predicate<Point> isThere) {
        return along(who, map().pathTo(who, to), isThere);
    }

    private static Way along(
            @NonNull ThingView who, @NonNull List<Point> found, @NonNull Predicate<Point> isThere) {
        final Point from = who.at().at();
        if (found.isEmpty()) {
            return new Way(List.of(), from, false);
        }
        final List<Point> path = KnownMap.until(from, found, isThere);
        return new Way(path, path.getLast(), true);
    }

    /**
     * The way to where something can be done to a thing, which is the shorter the further it goes.
     */
    private Way wayTo(@NonNull ThingView who, @NonNull ThingView root, KnownWorld.Range range) {
        final Point from = who.at().at();
        final int enough = range == null ? Layout.REACH : range.far();
        if (root.id().equals(who.id()) || map().isInReach(who, from, root, enough)) {
            return stay(who);
        }
        return along(
                who,
                map().pathTo(who, root),
                at -> range != null && map().isInReach(who, at, root, range.near()));
    }

    private Preview preview(
            Choice choice,
            @NonNull Way way,
            KnownWorld.Range range,
            Point target,
            KnownWorld.Chance chance,
            Choice.Reason reason,
            Preview.Landing landing) {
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
                reason,
                landing,
                isTurn || isWalking || aim != null);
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
