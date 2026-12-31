package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.Floating;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.play.Journal;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.client.play.Preview;
import com.ikalagaming.rpg.client.scene.Bounds;
import com.ikalagaming.rpg.client.scene.Floor;
import com.ikalagaming.rpg.client.scene.Lens;
import com.ikalagaming.rpg.client.scene.Outline;
import com.ikalagaming.rpg.client.scene.RoomShapes;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Draws over the map: outlines, ways, how far something goes, names and what just happened. */
@RequiredArgsConstructor
final class MapMarks {

    private static final int HOVERED = Color.rgba(255, 255, 255, 230);
    private static final int TARGET = Color.rgba(240, 120, 100, 230);
    private static final int OWN = Color.rgba(140, 220, 140, 230);
    private static final int OTHERS = Color.rgba(140, 200, 250, 230);
    private static final int OPTION = Color.rgba(250, 215, 120, 255);
    private static final int WAY = Color.rgba(190, 240, 180, 230);
    private static final int TOO_FAR = Color.rgba(240, 120, 100, 200);
    private static final int REACH = Color.rgba(255, 255, 255, 170);
    private static final int REACH_FAR = Color.rgba(255, 180, 120, 130);
    private static final int NEAR = Color.rgba(140, 200, 250, 110);
    private static final int SEEN = Color.rgba(240, 120, 100, 45);
    private static final int SEEN_EDGE = Color.rgba(240, 120, 100, 120);
    private static final int HIDDEN = Color.rgba(160, 150, 220, 230);
    private static final int SHADE = Color.rgba(0, 0, 0, 170);
    private static final int NAME = Color.rgba(242, 239, 230, 255);

    private static final float THICK = 2;

    /** How far apart the places are at which a way is drawn, in meters. */
    private static final double STEP = 0.25;

    /** How far over the floor ways are, in meters. */
    private static final double OVER = 0.03;

    /** In how many pieces a circle is drawn. */
    private static final int PIECES = 64;

    /** How far things float up, in meters. */
    private static final double RISE = 0.5;

    /** How much room there is around a name, in pixels. */
    private static final float PADDING = 4;

    /** What floats is bigger than other text by this. */
    private static final float BIG = 1.4f;

    /**
     * A name over a thing.
     *
     * @param thing The thing.
     * @param text The name.
     * @param x Where it is on the screen, in pixels.
     * @param y How far down.
     * @param width How wide it is.
     * @param height How high.
     */
    private record Tag(
            @NonNull ThingId thing,
            @NonNull String text,
            float x,
            float y,
            float width,
            float height) {
        private boolean has(float atX, float atY) {
            return atX >= x && atX < x + width && atY >= y && atY < y + height;
        }

        private boolean touches(@NonNull Tag other) {
            return x < other.x + other.width
                    && other.x < x + width
                    && y < other.y + other.height
                    && other.y < y + height;
        }
    }

    private final LoadedPacks packs;
    private final Shown shown;
    private final Lens lens;
    private final NameSource names;

    private final Outline outline = new Outline();
    private final Vector3d place = new Vector3d();
    private final Vector2f from = new Vector2f();
    private final Vector2f to = new Vector2f();
    private final Vector2f middle = new Vector2f();

    /** Someone pointed at elsewhere on the screen, or null. */
    @Setter private ThingId pointed;

    /** Whether the map is seen from above, where flat characters can't be told apart. */
    @Setter private boolean isFromAbove;

    /** The map whose floor is known, or null. */
    private GameMap map;

    private Floor floor;

    /** What a thing is called. */
    @FunctionalInterface
    interface NameSource {
        /**
         * What to write over a thing.
         *
         * @param thing The thing.
         * @return Its name.
         */
        String of(@NonNull ThingId thing);
    }

    /**
     * Where the floor is under the mouse.
     *
     * @param now What the player knows.
     * @param eye Where they look from.
     * @param way Which way the mouse is, one meter long.
     * @return The place, or null.
     */
    Point floor(@NonNull Moment now, @NonNull Vector3dc eye, @NonNull Vector3dc way) {
        findFloor(now);
        return floor.under(eye, way);
    }

    private void findFloor(@NonNull Moment now) {
        final GameMap here = packs.maps().get(now.who().at().map());
        if (here != map) {
            map = here;
            floor = new Floor(here);
        }
    }

    /**
     * Which name the mouse is over.
     *
     * @param now What the player knows.
     * @param mouse Where the mouse is.
     * @return The thing with that name, or null.
     */
    ThingId named(@NonNull Moment now, @NonNull Vector2f mouse) {
        for (Tag tag : tags(now)) {
            if (tag.has(mouse.x, mouse.y)) {
                return tag.thing();
            }
        }
        return null;
    }

    /**
     * Draw everything.
     *
     * @param now What the player knows.
     * @param pointing What the mouse is over.
     * @param journal What just happened.
     */
    void draw(@NonNull Moment now, @NonNull Pointing pointing, @NonNull Journal journal) {
        findFloor(now);
        final DrawList list = IkGui.getBackgroundDrawList();
        if (GameKeys.isOutlining()) {
            for (ThingId thing : shown.shown()) {
                final ThingView view = now.known().things().get(thing);
                if (view != null && Layout.isCreature(packs.blueprint(view.blueprint()))) {
                    outline(list, thing, now.own().contains(thing) ? OWN : OTHERS);
                }
            }
        }
        if (isFromAbove) {
            fromAbove(list, now);
        }
        fronts(list, now, pointing);
        encounter(list, now);
        if (pointed != null) {
            outline(list, pointed, HOVERED);
        }
        if (now.question() != null) {
            for (int i = 0; i < now.question().options().size(); ++i) {
                option(list, now.question().options().get(i), i + 1);
            }
        }
        if (pointing.getThing() != null) {
            outline(list, pointing.getThing(), isBad(pointing) ? TARGET : HOVERED);
        }
        final Preview preview = pointing.preview();
        final Preview.Landing landing = preview == null ? null : preview.landing();
        final Bounds imagined = shown.imagine(landing);
        if (imagined != null) {
            outline(list, imagined, landing.isFree() ? HOVERED : TARGET);
        }
        if (landing != null) {
            outline(list, landing.thing(), OPTION);
        }
        if (preview != null) {
            draw(list, now, preview, pointing.getAim() != null);
        }
        if (GameKeys.isNaming()) {
            for (Tag tag : tags(now)) {
                list.addRectFilled(
                        tag.x(),
                        tag.y(),
                        tag.x() + tag.width(),
                        tag.y() + tag.height(),
                        SHADE,
                        PADDING);
                text(list, 1, tag.x() + PADDING, tag.y() + PADDING, NAME, tag.text());
            }
        }
        journal.drifting().forEach(one -> drift(list, one));
    }

    /** Draw where everyone stands, and who they are. */
    private void fromAbove(@NonNull DrawList list, @NonNull Moment now) {
        for (ThingId thing : shown.shown()) {
            final ThingView view = now.known().things().get(thing);
            if (view == null || !Layout.isCreature(packs.blueprint(view.blueprint()))) {
                continue;
            }
            final int color = now.own().contains(thing) ? OWN : OTHERS;
            circle(list, view.at().at(), Layout.radius(packs.blueprint(view.blueprint())), color);
            if (project(view.at().at(), from)) {
                final String name = names.of(thing);
                text(list, 1, from.x - IkGui.calcTextSize(name).x / 2, from.y, color, name);
            }
        }
    }

    /** Draw where whoever hides could be noticed, and who hides. */
    private void fronts(@NonNull DrawList list, @NonNull Moment now, @NonNull Pointing pointing) {
        final Hiding hiding = packs.rules().hiding();
        if (hiding == null) {
            return;
        }
        pointing.fronts(GameKeys.isWalking())
                .forEach((who, edge) -> front(list, now.known().things().get(who).at().at(), edge));
        for (ThingId who : now.own()) {
            final ThingView view = now.known().things().get(who);
            if (view != null
                    && view.states().contains(hiding.state())
                    && view.at().map().equals(map.id())) {
                circle(
                        list,
                        view.at().at(),
                        Layout.radius(packs.blueprint(view.blueprint())),
                        HIDDEN);
            }
        }
    }

    private void front(@NonNull DrawList list, @NonNull Point eye, @NonNull List<Point> edge) {
        Point last = eye;
        for (Point next : edge) {
            if (last != eye && project(eye, middle) && project(last, from) && project(next, to)) {
                list.addTriangleFilled(middle.x, middle.y, from.x, from.y, to.x, to.y, SEEN);
            }
            line(list, last, next, SEEN_EDGE);
            last = next;
        }
        line(list, last, eye, SEEN_EDGE);
    }

    /** Draw how close one gets to an encounter without being in it. */
    private void encounter(@NonNull DrawList list, @NonNull Moment now) {
        final int number = now.member(now.self()).encounter();
        if (number == 0) {
            return;
        }
        final List<Point> middles =
                now.situation().party().stream()
                        .filter(member -> member.encounter() == number)
                        .map(member -> now.known().things().get(member.who()))
                        .filter(Objects::nonNull)
                        .filter(view -> view.at().map().equals(map.id()))
                        .map(view -> view.at().at())
                        .toList();
        final int radius = packs.definitions().turns().near();
        for (Point middle : middles) {
            Point last = around(middle, radius, 0);
            for (int i = 1; i <= PIECES; ++i) {
                final Point next = around(middle, radius, i);
                final Point half = between(last, next, 0.5);
                // Only the edge of all of them together, and only where one can stand
                if (map.hasFloor(half)
                        && middles.stream()
                                .allMatch(
                                        other ->
                                                other.equals(middle)
                                                        || other.distance(half) >= radius)) {
                    line(list, last, next, NEAR);
                }
                last = next;
            }
        }
    }

    private void outline(@NonNull DrawList list, @NonNull ThingId thing, int color) {
        final Bounds bounds = shown.bounds(thing);
        if (bounds != null) {
            outline(list, bounds, color);
        }
    }

    private void outline(@NonNull DrawList list, @NonNull Bounds bounds, int color) {
        if (outline.around(bounds, lens)) {
            list.addPolyline(outline.getPoints(), outline.getSize(), color, true, THICK);
        }
    }

    /** Whether what the mouse is over would be harmed, or is no good for what waits for it. */
    private static boolean isBad(@NonNull Pointing pointing) {
        final Preview preview = pointing.preview();
        return pointing.getAim() != null
                && preview != null
                && (preview.reason() != null
                        || preview.choice() != null && preview.choice().harms());
    }

    private void option(@NonNull DrawList list, @NonNull ThingId thing, int number) {
        outline(list, thing, OPTION);
        final Bounds bounds = shown.bounds(thing);
        if (bounds != null && lens.project(bounds.top(place), from)) {
            text(list, BIG, from.x, from.y - BIG * IkGui.getFontSize(), OPTION, "" + number);
        }
    }

    private void draw(
            @NonNull DrawList list,
            @NonNull Moment now,
            @NonNull Preview preview,
            boolean isAimed) {
        final Point start = now.who().at().at();
        // How far one gets along the way, as crawling takes more
        double left =
                preview.isEnough()
                        ? Double.POSITIVE_INFINITY
                        : preview.length()
                                / 1000.0
                                * preview.left()
                                / Math.max(1, preview.effort());
        Point last = start;
        for (Point next : preview.isPathShown() ? preview.path() : List.<Point>of()) {
            final double length = RoomShapes.meters((int) last.distance(next));
            final int pieces = (int) Math.ceil(Math.max(length, STEP) / STEP);
            for (int i = 0; i < pieces; ++i) {
                line(
                        list,
                        between(last, next, (double) i / pieces),
                        between(last, next, (i + 1.0) / pieces),
                        left > 0 ? WAY : TOO_FAR);
                left -= length / pieces;
            }
            last = next;
        }
        if (!last.equals(start)) {
            circle(list, last, Layout.radius(packs.blueprint(now.who().blueprint())), WAY);
        }
        if (isAimed && preview.range() != null && preview.landing() == null) {
            final int own = Layout.radius(packs.blueprint(now.who().blueprint()));
            circle(list, preview.stand(), own + preview.range().near(), REACH);
            if (preview.range().far() > preview.range().near()) {
                circle(list, preview.stand(), own + preview.range().far(), REACH_FAR);
            }
            if (preview.target() != null) {
                line(list, preview.stand(), preview.target(), preview.isFar() ? TOO_FAR : REACH);
            }
        }
    }

    private void circle(@NonNull DrawList list, @NonNull Point middle, int radius, int color) {
        Point last = around(middle, radius, 0);
        for (int i = 1; i <= PIECES; ++i) {
            final Point next = around(middle, radius, i);
            line(list, last, next, color);
            last = next;
        }
    }

    private static Point around(@NonNull Point middle, int radius, int piece) {
        final double angle = 2 * Math.PI * piece / PIECES;
        return new Point(
                middle.x() + (int) Math.rint(radius * Math.cos(angle)),
                middle.y() + (int) Math.rint(radius * Math.sin(angle)));
    }

    private static Point between(@NonNull Point one, @NonNull Point other, double part) {
        return new Point(
                (int) Math.rint(one.x() + part * ((double) other.x() - one.x())),
                (int) Math.rint(one.y() + part * ((double) other.y() - one.y())));
    }

    private void line(@NonNull DrawList list, @NonNull Point one, @NonNull Point other, int color) {
        if (project(one, from) && project(other, to)) {
            list.addLine(from.x, from.y, to.x, to.y, color, THICK);
        }
    }

    private boolean project(@NonNull Point at, @NonNull Vector2f out) {
        return lens.project(
                place.set(
                        RoomShapes.meters(at.x()),
                        RoomShapes.meters(map.floorHeight(at)) + OVER,
                        RoomShapes.meters(at.y())),
                out);
    }

    /** The names of everything that can be picked up, moved up where they would hide each other. */
    private List<Tag> tags(@NonNull Moment now) {
        final List<Tag> out = new ArrayList<>();
        final float high = IkGui.getFontSize() + 2 * PADDING;
        for (ThingId thing : shown.shown()) {
            final ThingView view = now.known().things().get(thing);
            final Bounds bounds = shown.bounds(thing);
            if (view == null
                    || bounds == null
                    || !packs.rules().isItem(packs.blueprint(view.blueprint()))
                    || now.world().isCarried(thing)
                    || !lens.project(bounds.top(place), from)) {
                continue;
            }
            final String name = names.of(thing);
            final float wide = IkGui.calcTextSize(name).x + 2 * PADDING;
            Tag tag = new Tag(thing, name, from.x - wide / 2, from.y - high, wide, high);
            for (int i = 0; i < out.size(); ++i) {
                if (tag.touches(out.get(i))) {
                    tag = new Tag(thing, name, tag.x(), out.get(i).y() - high, wide, high);
                    // It may be over another one now
                    i = -1;
                }
            }
            out.add(tag);
        }
        return out;
    }

    private void drift(@NonNull DrawList list, @NonNull Journal.Drifting one) {
        final Floating what = one.getWhat();
        final Bounds bounds = shown.bounds(what.thing());
        if (bounds != null) {
            bounds.top(place);
        } else if (what.at().map().equals(map.id())) {
            place.set(
                    RoomShapes.meters(what.at().at().x()),
                    RoomShapes.meters(map.floorHeight(what.at().at()) + what.at().up()),
                    RoomShapes.meters(what.at().at().y()));
        } else {
            return;
        }
        place.y += RISE * one.part();
        if (!lens.project(place, from)) {
            return;
        }
        final float high = BIG * IkGui.getFontSize();
        final int alpha = (int) (255 * Math.min(1, 2 * (1 - one.part())));
        final float wide = BIG * IkGui.calcTextSize(what.text()).x;
        text(
                list,
                BIG,
                from.x - wide / 2,
                from.y - high * (1 + one.getAbove()),
                Color.rgba(
                        what.color() >> 16 & 0xFF,
                        what.color() >> 8 & 0xFF,
                        what.color() & 0xFF,
                        alpha),
                what.text());
    }

    private static void text(
            @NonNull DrawList list,
            float scale,
            float x,
            float y,
            int color,
            @NonNull String text) {
        final int size = Math.round(scale * IkGui.getFontSize());
        final int alpha = color >>> 24;
        list.addText(size, x + 1, y + 1, Color.rgba(0, 0, 0, Math.min(alpha, 200)), text, 0);
        list.addText(size, x, y, color, text, 0);
    }
}
