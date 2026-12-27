package com.ikalagaming.rpg.tool;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Fence;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.map.WallLayout;
import com.ikalagaming.rpg.map.WallLayout.Wall;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.GlyphVector;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Draws a map from above, for whoever writes it. It shows what the file says, with everything's ID,
 * its areas and the lines between meters. It has nothing to do with how the game looks.
 */
final class MapDrawing {

    /** Room around the map, in meters. */
    private static final double MARGIN = 0.8;

    /** The most pixels a picture may have on a side. */
    private static final int BIGGEST = 16_000;

    private static final Color PAPER = new Color(0xF4EFE3);
    private static final Color INK = new Color(0x2B2420);
    private static final Color GRID = new Color(0x33000000, true);
    private static final Color GRID_STRONG = new Color(0x66000000, true);
    private static final Color WALL = new Color(0x4A3A2E);
    private static final Color DOOR = new Color(0xE0913A);
    private static final Color WINDOW = new Color(0x8CC4DC);
    private static final Color THING = new Color(0xA9774A);
    private static final Color SMALL_THING = new Color(0xF0DC9A);
    private static final Color CREATURE = new Color(0x7FB069);
    private static final Color HANGING = new Color(0xC0392B);
    private static final Color AREA = new Color(0xB03A5B);
    private static final Color LINK = new Color(0x2F5FA8);
    private static final Color HALO = new Color(0xD8FFFFFF, true);

    /** The colors kinds of ground and floor get, in the order the map uses them. */
    private static final Color[] TERRAIN = {
        new Color(0xD9BE94),
        new Color(0xB5CE9A),
        new Color(0xBFC3C9),
        new Color(0x9FC3D6),
        new Color(0xD8C9A3),
        new Color(0xC9A9A0),
        new Color(0xB9B0D6),
        new Color(0xE2D98C)
    };

    /** The packs. */
    private final LoadedPacks packs;

    /** The map. */
    private final GameMap map;

    /** Pixels in a meter. */
    private final int scale;

    /** Where its walls stand. */
    private final WallLayout layout;

    /** The map as it starts. */
    private final GameState state;

    /** The left edge of the picture, in meters. */
    private double left = Double.MAX_VALUE;

    /** The top edge, in meters. */
    private double top = Double.MAX_VALUE;

    /** The right edge, in meters. */
    private double right = -Double.MAX_VALUE;

    /** The bottom edge, in meters. */
    private double bottom = -Double.MAX_VALUE;

    /** The color of each kind of ground on the map. */
    private final SortedMap<String, Color> colors = new TreeMap<>();

    /** Where there are words already. */
    private final List<Rectangle2D> written = new ArrayList<>();

    /** What to draw with. */
    private Graphics2D graphics;

    /**
     * A drawing of a map.
     *
     * @param packs The packs.
     * @param map The map.
     * @param scale Pixels in a meter.
     */
    MapDrawing(@NonNull LoadedPacks packs, @NonNull GameMap map, int scale) {
        this.packs = packs;
        this.map = map;
        this.scale = scale;
        layout = WallLayout.of(map.rooms(), map.fences());
        state = new GameState(packs);
        state.open(map.id());
    }

    /**
     * Draw the map.
     *
     * @return The picture.
     * @throws IllegalArgumentException If the picture would be too big.
     */
    BufferedImage draw() {
        measure();
        final List<String> terrain = new ArrayList<>();
        map.rooms().values().stream()
                .map(Room::floor)
                .filter(floor -> floor != null && !terrain.contains(floor))
                .forEach(terrain::add);
        map.ground().values().stream()
                .map(Ground::terrain)
                .distinct()
                .sorted()
                .forEach(
                        kind -> {
                            if (!terrain.contains(kind)) {
                                terrain.add(kind);
                            }
                        });
        for (int i = 0; i < terrain.size(); ++i) {
            colors.put(terrain.get(i), TERRAIN[i % TERRAIN.length]);
        }
        final double keyHeight = 26.0 + 20 * colors.size();
        final double width = Math.max((right - left) * scale, 420);
        final double height = (bottom - top) * scale + keyHeight;
        if (width > BIGGEST || height > BIGGEST) {
            throw new IllegalArgumentException(
                    "The picture would be "
                            + (long) width
                            + " by "
                            + (long) height
                            + " pixels. Use a smaller --scale");
        }
        final BufferedImage out =
                new BufferedImage((int) width, (int) height, BufferedImage.TYPE_INT_RGB);
        graphics = out.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(PAPER);
            graphics.fillRect(0, 0, out.getWidth(), out.getHeight());
            drawFloors();
            drawGrid();
            map.areas().forEach(this::drawArea);
            drawWalls();
            drawThings();
            drawAreaNames();
            drawLinks();
            drawKey(out.getHeight() - keyHeight);
        } finally {
            graphics.dispose();
        }
        return out;
    }

    /** Work out how big the map is. */
    private void measure() {
        for (Shape shape : map.areas().values()) {
            shape.corners().forEach(corner -> include(meters(corner.x()), meters(corner.y())));
        }
        for (Fence fence : map.fences().values()) {
            fence.line().forEach(point -> include(meters(point.x()), meters(point.y())));
        }
        for (Cell cell : map.ground().keySet()) {
            include(cell.x(), cell.y());
            include(cell.x() + 1.0, cell.y() + 1.0);
        }
        for (long entity : state.things()) {
            final Position at = state.whereIs(entity);
            include(meters(at.at().x()), meters(at.at().y()));
        }
        left -= MARGIN;
        top -= MARGIN;
        right += MARGIN;
        bottom += MARGIN;
    }

    private void include(double x, double y) {
        left = Math.min(left, x);
        right = Math.max(right, x);
        top = Math.min(top, y);
        bottom = Math.max(bottom, y);
    }

    private static double meters(int thousandths) {
        return thousandths / (double) Units.THOUSAND;
    }

    /**
     * Where something is in the picture, across.
     *
     * @param meters Where it is on the map.
     * @return The pixel.
     */
    private double px(double meters) {
        return (meters - left) * scale;
    }

    /**
     * Where something is in the picture, down.
     *
     * @param meters Where it is on the map.
     * @return The pixel.
     */
    private double py(double meters) {
        return (meters - top) * scale;
    }

    private Path2D path(@NonNull Shape shape) {
        final Path2D out = new Path2D.Double();
        for (Point corner : shape.corners()) {
            final double x = px(meters(corner.x()));
            final double y = py(meters(corner.y()));
            if (out.getCurrentPoint() == null) {
                out.moveTo(x, y);
            } else {
                out.lineTo(x, y);
            }
        }
        out.closePath();
        return out;
    }

    private void drawFloors() {
        map.ground()
                .forEach(
                        (cell, ground) -> {
                            graphics.setColor(
                                    shaded(colors.get(ground.terrain()), ground.height()));
                            final Rectangle2D square =
                                    new Rectangle2D.Double(
                                            px(cell.x()), py(cell.y()), scale, scale);
                            graphics.fill(square);
                            if (ground.height() != 0) {
                                graphics.setColor(GRID_STRONG);
                                graphics.setFont(font(10, Font.PLAIN));
                                graphics.drawString(
                                        Units.text(ground.height()),
                                        (float) px(cell.x()) + 3,
                                        (float) py(cell.y()) + 12);
                            }
                        });
        // The first room is on top where they overlap, so it is drawn last
        for (Room room : List.copyOf(map.rooms().values()).reversed()) {
            if (room.floor() != null) {
                graphics.setColor(colors.get(room.floor()));
                graphics.fill(path(room.shape()));
            }
        }
    }

    /**
     * The color of ground at some height: lighter for higher, darker for lower.
     *
     * @param color Its color at 0.
     * @param height How high it is.
     * @return The color.
     */
    private static Color shaded(@NonNull Color color, int height) {
        final double part = Math.min(0.6, Math.abs(height) / 1800.0);
        final int toward = height > 0 ? 255 : 0;
        return new Color(
                (int) (color.getRed() + (toward - color.getRed()) * part),
                (int) (color.getGreen() + (toward - color.getGreen()) * part),
                (int) (color.getBlue() + (toward - color.getBlue()) * part));
    }

    private void drawGrid() {
        graphics.setFont(font(11, Font.PLAIN));
        graphics.setStroke(new BasicStroke(1));
        for (int x = (int) Math.ceil(left + MARGIN / 2); x <= right - MARGIN / 2; ++x) {
            graphics.setColor(x % 5 == 0 ? GRID_STRONG : GRID);
            graphics.draw(new Line2D.Double(px(x), py(top + 0.3), px(x), py(bottom - 0.3)));
            graphics.setColor(INK);
            graphics.drawString(Integer.toString(x), (float) px(x) - 3, (float) py(top + 0.25));
        }
        for (int y = (int) Math.ceil(top + MARGIN / 2); y <= bottom - MARGIN / 2; ++y) {
            graphics.setColor(y % 5 == 0 ? GRID_STRONG : GRID);
            graphics.draw(new Line2D.Double(px(left + 0.3), py(y), px(right - 0.3), py(y)));
            graphics.setColor(INK);
            graphics.drawString(Integer.toString(y), (float) px(left + 0.08), (float) py(y) + 4);
        }
    }

    private void drawArea(@NonNull String id, @NonNull Shape shape) {
        if (map.rooms().containsKey(id)) {
            return;
        }
        graphics.setColor(AREA);
        graphics.setStroke(
                new BasicStroke(
                        1.5f,
                        BasicStroke.CAP_BUTT,
                        BasicStroke.JOIN_MITER,
                        10,
                        new float[] {6, 4},
                        0));
        graphics.draw(path(shape));
    }

    /** Names of areas go in after those of things, which have less room to move. */
    private void drawAreaNames() {
        map.areas()
                .forEach(
                        (id, shape) -> {
                            final Point corner = shape.least();
                            final boolean room = map.rooms().containsKey(id);
                            write(
                                    id,
                                    px(meters(corner.x())) + 14,
                                    py(meters(corner.y())) + (room ? 24 : 20),
                                    font(room ? 16 : 13, Font.ITALIC),
                                    AREA,
                                    false);
                        });
    }

    private void drawWalls() {
        for (Wall wall : layout.walls()) {
            final int thick = packs.definitions().walls().get(wall.kind()).thick();
            graphics.setColor(WALL);
            graphics.setStroke(
                    new BasicStroke(
                            (float) Math.max(2, meters(thick) * scale),
                            BasicStroke.CAP_SQUARE,
                            BasicStroke.JOIN_MITER));
            graphics.draw(line(wall, 0, wall.length()));
        }
        for (MapThing thing : map.things().values()) {
            final Size size = packs.blueprint(thing.blueprint()).size();
            final List<Wall> edges = layout.edgesAt(thing.place().at());
            if (!size.isOpening()) {
                continue;
            }
            final double x = px(meters(thing.place().at().x()));
            final double y = py(meters(thing.place().at().y()));
            final Color color = size.up() > 0 ? WINDOW : DOOR;
            if (!edges.isEmpty()) {
                final Wall wall = edges.getFirst();
                final double along = wall.along(thing.place().at());
                final int thick = packs.definitions().walls().get(wall.kind()).thick();
                graphics.setColor(color);
                graphics.setStroke(
                        new BasicStroke(
                                (float) Math.max(4, meters(thick) * scale + 2),
                                BasicStroke.CAP_BUTT,
                                BasicStroke.JOIN_MITER));
                graphics.draw(line(wall, along - size.width() / 2.0, along + size.width() / 2.0));
            } else {
                // Off its wall, which the check complains about, so it still shows where
                graphics.setColor(color);
                graphics.fill(new Ellipse2D.Double(x - 6, y - 6, 12, 12));
            }
            write(thing.id(), x, y, font(12, Font.BOLD), INK, true);
        }
    }

    /**
     * Part of a wall in the picture.
     *
     * @param wall The wall.
     * @param from Where it starts, along the wall.
     * @param to Where it ends.
     * @return The line.
     */
    private Line2D line(@NonNull Wall wall, double from, double to) {
        final double length = wall.length();
        final double stepX = (wall.to().x() - wall.from().x()) / length / Units.THOUSAND;
        final double stepY = (wall.to().y() - wall.from().y()) / length / Units.THOUSAND;
        final double x = meters(wall.from().x());
        final double y = meters(wall.from().y());
        return new Line2D.Double(
                px(x + stepX * from), py(y + stepY * from), px(x + stepX * to), py(y + stepY * to));
    }

    private void drawThings() {
        final Map<String, List<MapThing>> inside = new HashMap<>();
        final List<MapThing> shown = new ArrayList<>();
        for (MapThing thing : map.things().values()) {
            final Relation relation = thing.place().relation();
            if (relation != null && relation != Relation.ON) {
                inside.computeIfAbsent(thing.place().holder(), holder -> new ArrayList<>())
                        .add(thing);
            } else if (!packs.blueprint(thing.blueprint()).size().isOpening()) {
                shown.add(thing);
            }
        }
        // Lowest first, so what is on a table is drawn over it
        shown.sort(Comparator.comparingInt(thing -> where(thing).up()));
        shown.forEach(this::drawThing);
        for (MapThing thing : shown) {
            final Position at = where(thing);
            final boolean small = thing.place().relation() != null;
            write(
                    withInside(thing.id(), inside),
                    px(meters(at.at().x())),
                    py(meters(at.at().y())),
                    font(small ? 10 : 12, small ? Font.PLAIN : Font.BOLD),
                    thing.place().up() > 0 ? HANGING : INK,
                    true);
        }
    }

    /**
     * A thing's ID and those of what it has in it, holds and wears, which can't be seen from above.
     *
     * @param id The thing's ID.
     * @param inside What each thing has like that.
     * @return The text.
     */
    private static String withInside(
            @NonNull String id, @NonNull Map<String, List<MapThing>> inside) {
        final List<MapThing> more = inside.getOrDefault(id, List.of());
        return more.isEmpty()
                ? id
                : id
                        + more.stream()
                                .map(thing -> withInside(thing.id(), inside))
                                .collect(Collectors.joining(", ", " (", ")"));
    }

    private Position where(@NonNull MapThing thing) {
        return state.whereIs(state.find(new ThingId(map.id(), thing.id())).orElseThrow());
    }

    private void drawThing(@NonNull MapThing thing) {
        final Position at = where(thing);
        final Size size = packs.blueprint(thing.blueprint()).size();
        final double x = px(meters(at.at().x()));
        final double y = py(meters(at.at().y()));
        final java.awt.Shape shape;
        if (size.isRound()) {
            final double radius = Math.max(2, meters(size.radius()) * scale);
            shape = new Ellipse2D.Double(x - radius, y - radius, 2 * radius, 2 * radius);
        } else {
            final Path2D box = new Path2D.Double();
            final int width = size.width() / 2;
            final int depth = size.depth() / 2;
            for (Point corner :
                    List.of(
                            new Point(-width, -depth),
                            new Point(width, -depth),
                            new Point(width, depth),
                            new Point(-width, depth))) {
                final Point turned = corner.turned(at.turn());
                final double cornerX = x + meters(turned.x()) * scale;
                final double cornerY = y + meters(turned.y()) * scale;
                if (box.getCurrentPoint() == null) {
                    box.moveTo(cornerX, cornerY);
                } else {
                    box.lineTo(cornerX, cornerY);
                }
            }
            box.closePath();
            shape = box;
        }
        final boolean hangs = thing.place().up() > 0;
        if (!hangs) {
            graphics.setColor(
                    packs.blueprint(thing.blueprint()).has(Relation.HELD_BY.getHolderTag())
                            ? CREATURE
                            : thing.place().relation() == null ? THING : SMALL_THING);
            graphics.fill(shape);
        }
        graphics.setColor(hangs ? HANGING : INK);
        graphics.setStroke(new BasicStroke(1.2f));
        graphics.draw(shape);
    }

    private void drawLinks() {
        map.links().values().forEach(link -> drawLink(link, "to " + link.to()));
        map.anchors().values().forEach(link -> drawLink(link, "anchor " + link.id()));
    }

    private void drawLink(@NonNull MapLink link, @NonNull String text) {
        final Point least = map.areas().get(link.area()).least();
        final Point most = map.areas().get(link.area()).most();
        final Point at =
                link.through() == null
                        ? new Point(
                                (int) (((long) least.x() + most.x()) / 2),
                                (int) (((long) least.y() + most.y()) / 2))
                        : map.things().get(link.through()).place().at();
        write(text, px(meters(at.x())), py(meters(at.y())), font(12, Font.BOLD), LINK, true);
    }

    private void drawKey(double from) {
        graphics.setFont(font(13, Font.BOLD));
        graphics.setColor(INK);
        graphics.drawString(
                map.id()
                        + "   ("
                        + map.things().size()
                        + " things, "
                        + map.areas().size()
                        + " areas)",
                12,
                (float) from + 14);
        graphics.setFont(font(12, Font.PLAIN));
        double y = from + 20;
        for (Map.Entry<String, Color> entry : colors.entrySet()) {
            graphics.setColor(entry.getValue());
            graphics.fill(new Rectangle2D.Double(12, y, 24, 14));
            graphics.setColor(INK);
            graphics.draw(new Rectangle2D.Double(12, y, 24, 14));
            final String rooms =
                    map.rooms().values().stream()
                            .filter(room -> entry.getKey().equals(room.floor()))
                            .map(Room::id)
                            .collect(Collectors.joining(", "));
            graphics.drawString(
                    entry.getKey() + (rooms.isEmpty() ? "" : ": " + rooms), 44, (float) y + 12);
            y += 20;
        }
    }

    private static Font font(int size, int style) {
        return new Font(Font.SANS_SERIF, style, size);
    }

    /**
     * Write something, moved aside if there are words there already.
     *
     * @param text What to write.
     * @param x Where, across.
     * @param y Where, down.
     * @param font What with.
     * @param color In what color.
     * @param centered Whether that is the middle of the words, rather than where they start.
     */
    private void write(
            @NonNull String text,
            double x,
            double y,
            @NonNull Font font,
            @NonNull Color color,
            boolean centered) {
        final FontMetrics metrics = graphics.getFontMetrics(font);
        final double width = metrics.stringWidth(text);
        final double height = metrics.getAscent();
        final double startX =
                Math.clamp(
                        centered ? x - width / 2 : x,
                        2,
                        Math.max(2, (right - left) * scale - width - 2));
        final double startY = centered ? y - height / 2 : y - height;
        Rectangle2D best = null;
        // Down, up, and further, until there is room. What starts in a corner only goes down
        for (int i = 0; i < 12 && best == null; ++i) {
            final double step =
                    centered
                            ? (i + 1) / 2 * (height + 1) * (i % 2 == 0 ? -1 : 1)
                            : i * (height + 1);
            final Rectangle2D box = new Rectangle2D.Double(startX, startY + step, width, height);
            if (written.stream().noneMatch(box::intersects)) {
                best = box;
            }
        }
        if (best == null) {
            best = new Rectangle2D.Double(startX, startY, width, height);
        }
        written.add(best);
        final GlyphVector glyphs = font.createGlyphVector(graphics.getFontRenderContext(), text);
        final java.awt.Shape outline =
                glyphs.getOutline((float) best.getX(), (float) (best.getMaxY() - 2));
        graphics.setColor(HALO);
        graphics.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        graphics.draw(outline);
        graphics.setColor(color);
        graphics.fill(outline);
    }
}
