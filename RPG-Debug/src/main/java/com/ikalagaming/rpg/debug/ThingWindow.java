package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Shows everything there is to tell about a thing: what looking at it says, in whatever states one
 * likes, and its card, next to that of a kind of thing to compare it with. Render thread only.
 */
final class ThingWindow extends GuiWindow {

    /** The window's name. */
    static final String WINDOW_NAME = "Things";

    /** What is picked if there is nothing to compare with. */
    private static final String NOTHING = "(nothing)";

    /** How wide the window starts, in pixels. */
    private static final float WIDTH = 700;

    /** How far it starts from the edges, in pixels. */
    private static final float EDGE = 12;

    /** The space between two cards, in pixels. */
    private static final float GAP = 8;

    private static final int TITLE = Color.rgba(255, 255, 255, 255);
    private static final int MAIN = Color.rgba(240, 200, 120, 255);
    private static final int NAME = Color.rgba(150, 200, 240, 255);
    private static final int FLAVOR = Color.rgba(175, 170, 155, 255);

    /** What everything is about. */
    private final Sentences sentences;

    /** The thing that is shown, or null. */
    private ThingId thing;

    /** The kind of thing to compare it with, or null. */
    private String other;

    /** The {@link Sentences#getVersion} the rest is from. */
    private int version = -1;

    private List<ThingId> things = List.of();
    private String look = "";
    private ItemCard card;
    private ItemCard otherCard;

    /**
     * Show things.
     *
     * @param sentences What everything is about.
     * @param start The name on the map of the thing to start with, or null.
     * @param other The kind of thing to compare it with, or null.
     */
    ThingWindow(@NonNull Sentences sentences, String start, String other) {
        super(WINDOW_NAME, WindowFlags.NONE);
        this.sentences = sentences;
        this.other = other;
        thing =
                sentences.things().stream()
                        .filter(one -> one.id().equals(start))
                        .findFirst()
                        .orElse(null);
    }

    @Override
    public void draw(final int width, final int height) {
        setNextWindowPosInMainWindow(width - WIDTH - EDGE, EDGE, Condition.FIRST_USE_EVER);
        IkGui.setNextWindowSize(WIDTH, height - 2 * EDGE, Condition.FIRST_USE_EVER);
        if (IkGui.begin(title, null, windowFlags)) {
            if (version != sentences.getVersion()) {
                update();
            }
            drawChoices();
            if (card != null) {
                drawStates();
                drawLook();
                drawCards();
            }
        }
        IkGui.end();
    }

    /** Work out everything again. */
    private void update() {
        version = sentences.getVersion();
        things = sentences.things();
        if (thing == null || !things.contains(thing)) {
            thing = things.isEmpty() ? null : things.getFirst();
        }
        if (!sentences.kinds().contains(other)) {
            other = null;
        }
        look = thing == null ? "" : sentences.look(thing);
        card = thing == null ? null : sentences.card(thing);
        otherCard = other == null ? null : sentences.card(other);
    }

    private void drawChoices() {
        IkGui.setNextItemWidth(230);
        if (IkGui.beginCombo("Thing", thing == null ? NOTHING : thing.id())) {
            for (ThingId one : things) {
                if (IkGui.selectable(one.id(), one.equals(thing))) {
                    thing = one;
                    version = -1;
                }
            }
            IkGui.endCombo();
        }
        IkGui.sameLine();
        IkGui.setNextItemWidth(230);
        if (IkGui.beginCombo("Compare", other == null ? NOTHING : other)) {
            if (IkGui.selectable(NOTHING, other == null)) {
                other = null;
                version = -1;
            }
            for (String one : sentences.kinds()) {
                if (IkGui.selectable(one, one.equals(other))) {
                    other = one;
                    version = -1;
                }
            }
            IkGui.endCombo();
        }
    }

    private void drawStates() {
        IkGui.separatorText("As if it were");
        for (StateGroup group : sentences.groups(thing)) {
            final String now =
                    sentences.known().things().get(thing).states().stream()
                            .filter(state -> state.group().equals(group.name()))
                            .map(State::value)
                            .findFirst()
                            .orElse("");
            IkGui.setNextItemWidth(230);
            if (IkGui.beginCombo(group.name(), now)) {
                for (String value : group.states()) {
                    if (IkGui.selectable(value, value.equals(now))) {
                        sentences.pretend(thing, new State(group.name(), value));
                    }
                }
                IkGui.endCombo();
            }
        }
    }

    private void drawLook() {
        IkGui.separatorText("Looking at it");
        IkGui.textWrapped(look);
        if (IkGui.button("Look again")) {
            look = sentences.look(thing);
        }
        IkGui.setItemTooltip("The game remembers what it said, and what was to be seen last time");
    }

    private void drawCards() {
        IkGui.separatorText("Card");
        final float room = IkGui.getContentRegionAvailableX();
        final float wide = otherCard == null ? room : (room - GAP) / 2;
        drawCard("##card", card, wide);
        if (otherCard != null) {
            IkGui.sameLine(0, GAP);
            drawCard("##other", otherCard, wide);
        }
    }

    private static void drawCard(@NonNull String id, @NonNull ItemCard card, float width) {
        if (IkGui.beginChild(id, width, 0, ChildFlags.BORDERS | ChildFlags.AUTO_RESIZE_Y)) {
            write(card.title(), TITLE);
            drawEntries(card, Info.Place.SUBTITLE, Segment.REST);
            IkGui.spacing();
            drawEntries(card, Info.Place.MAIN, MAIN);
            drawEntries(card, Info.Place.TRAITS, TITLE);
            for (ItemCard.Text text : card.texts()) {
                IkGui.spacing();
                write(text.text(), text.style() == Info.Style.PLAIN ? TITLE : FLAVOR);
            }
            IkGui.separator();
            drawEntries(card, Info.Place.TYPE, Segment.REST);
            write(
                    card.at(Info.Place.FOOTER).stream()
                            .map(ItemCard.Entry::text)
                            .collect(Collectors.joining("    ")),
                    TITLE);
            if (card.picture() != null) {
                write(card.picture().toString(), Segment.REST);
            }
        }
        IkGui.endChild();
    }

    private static void drawEntries(@NonNull ItemCard card, @NonNull Info.Place place, int color) {
        for (ItemCard.Entry entry : card.at(place)) {
            if (entry.name() != null) {
                write(entry.name(), NAME);
                IkGui.sameLine();
            }
            write(entry.text(), color);
        }
    }

    private static void write(@NonNull String text, int color) {
        IkGui.pushStyleColor(ColorType.TEXT, color);
        IkGui.textWrapped(text);
        IkGui.popStyleColor();
    }
}
