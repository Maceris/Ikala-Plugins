package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.callback.GuiInputTextCallback;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.GuiInputTextCallbackData;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.HoveredFlags;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Line;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Journal;
import com.ikalagaming.rpg.client.play.Menu;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.client.play.Preview;
import com.ikalagaming.rpg.client.scene.Lens;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Vector2f;
import org.joml.Vector3d;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Everything over the map: what the mouse is over, menus, what a click would come to, the log and
 * the text box. Render thread only.
 */
final class GameWindow extends GuiWindow {

    /** What the window manager calls it. */
    static final String WINDOW_NAME = "RPG Game";

    /** The longest line one can type. */
    private static final int LONGEST = 300;

    /** How far everything is from the edges, in pixels. */
    private static final float EDGE = 12;

    private static final float LOG_WIDTH = 400;

    /** How much of the height the log takes. */
    private static final float LOG_HEIGHT = 0.42f;

    private static final float TEXT_WIDTH = 640;

    /** How wide what a menu entry does is written at most, in pixels. */
    private static final float WRAP = 320;

    private static final String MENU = "##menu";
    private static final String PICKING = "##picking";

    /** Neither moves, nor takes the keyboard from the camera, nor is remembered. */
    private static final int FIXED =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_COLLAPSE
                    | WindowFlags.NO_FOCUS_ON_APPEARING
                    | WindowFlags.NO_BRING_TO_FRONT_ON_FOCUS
                    | WindowFlags.NO_NAV;

    /** Is only looked at. */
    private static final int SIGN = FIXED | WindowFlags.NO_INPUTS | WindowFlags.ALWAYS_AUTO_RESIZE;

    /** Comes up over everything else until something is picked. */
    private static final int POPUP =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.ALWAYS_AUTO_RESIZE;

    private static final int PLAIN = Color.rgba(242, 239, 230, 255);
    private static final int FAINT = Color.rgba(170, 170, 170, 255);
    private static final int GOOD = Color.rgba(150, 220, 140, 255);
    private static final int BAD = Color.rgba(240, 120, 100, 255);
    private static final int ASKING = Color.rgba(250, 215, 120, 255);
    private static final int OWN = Color.rgba(140, 200, 250, 255);

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Pointing pointing;
    private final Journal journal;
    private final Shown shown;
    private final MapCamera camera;

    /** Moves the camera to a thing. */
    private final Consumer<ThingId> show;

    private final Lens lens = new Lens();
    private final MapMarks marks;
    private final Vector3d way = new Vector3d();
    private final Vector2f at = new Vector2f();

    private final IkString text = new IkString(LONGEST);
    private boolean isTyping;
    private boolean isTypingNew;
    private boolean isLogShown = true;

    /** How many lines the log had when it was drawn last. */
    private int read;

    /** The thing whose menu is open on the screen, or null. */
    private ThingId menuFor;

    /** Whether what to do something with is asked on the screen. */
    private boolean isPickingShown;

    /** Whether a click began on the map and isn't over. */
    private boolean isPressed;

    /** The thing it began on, or null if there was none or it can't be dragged. */
    private ThingId pressedOn;

    /** Whether that thing is being dragged. */
    private boolean isDragging;

    /** What is on the sign at the top, and what it was made for. */
    private Sign sign;

    private int signVersion;

    /** What is written next to the mouse, and what it was made for. */
    private List<Note> notes = List.of();

    private Preview noted;

    /**
     * What the player sees of a thing at the top.
     *
     * @param thing The thing.
     * @param title What it is called.
     * @param left What is left of its health, or less than 0 if it has none.
     * @param most How much there can be.
     * @param health That as text.
     * @param remarks What is to be seen of it.
     */
    private record Sign(
            @NonNull ThingId thing,
            @NonNull String title,
            long left,
            long most,
            @NonNull String health,
            @NonNull List<String> remarks) {}

    /**
     * A line next to the mouse.
     *
     * @param text The line.
     * @param color Its color.
     */
    private record Note(@NonNull String text, int color) {}

    /** Goes through what was typed before. */
    private final GuiInputTextCallback history =
            new GuiInputTextCallback() {
                @Override
                public void accept(GuiInputTextCallbackData data) {
                    if (data.getEventFlag() == InputTextFlags.CALLBACK_HISTORY) {
                        data.deleteChars(0, data.getBufTextLen());
                        data.insertChars(
                                0, journal.recall(data.getEventKey() == Key.ARROW_UP ? 1 : -1));
                    }
                }
            };

    /**
     * Show a game.
     *
     * @param packs The packs.
     * @param player Whose game it is.
     * @param journal What was told so far.
     * @param shown What is drawn.
     * @param camera Where it is seen from.
     * @param show Moves the camera to a thing.
     */
    GameWindow(
            @NonNull LoadedPacks packs,
            @NonNull TextPlayer player,
            @NonNull Journal journal,
            @NonNull Shown shown,
            @NonNull MapCamera camera,
            @NonNull Consumer<ThingId> show) {
        super(WINDOW_NAME, FIXED);
        this.packs = packs;
        this.player = player;
        this.journal = journal;
        this.shown = shown;
        this.camera = camera;
        this.show = show;
        pointing = new Pointing(packs, player);
        marks = new MapMarks(packs, shown, lens, player::title);
        visible = true;
    }

    /** Open the text box. */
    void openText() {
        isTyping = true;
        isTypingNew = true;
        text.set("");
    }

    /** Fold the log away or show it again. */
    void foldLog() {
        isLogShown = !isLogShown;
    }

    /** Give up on whatever is open, waits for a target or was asked. */
    void cancel() {
        isPressed = false;
        if (!pointing.cancel()) {
            player.dropQuestion();
        }
    }

    @Override
    public void draw(final int width, final int height) {
        pointing.refresh();
        final Moment now = pointing.getNow();
        if (now == null) {
            return;
        }
        final Viewport screen = IkGui.getMainViewport();
        lens.set(camera, screen.position.x, screen.position.y, screen.size.x, screen.size.y);
        point(now);
        marks.draw(now, pointing, journal);
        drawSign(now, screen);
        drawClock(now, screen);
        drawNotes(screen);
        drawMenu(now);
        drawPicking();
        drawLog(now, screen);
        drawText(screen);
    }

    /** Find what the mouse is over, and do what is clicked. */
    private void point(@NonNull Moment now) {
        final IkIO io = IkGui.getIO();
        if (io.wantCaptureMouse || !IkGui.isMousePosValid()) {
            pointing.hover(null, null, false);
            isPressed &= IkGui.isMouseDown(MouseButton.LEFT);
            return;
        }
        final ThingId named = GameKeys.isNaming() ? marks.named(now, io.mousePosition) : null;
        lens.way(io.mousePosition.x, io.mousePosition.y, way);
        pointing.hover(
                named == null ? shown.pick(lens.getEye(), way) : named,
                marks.floor(now, lens.getEye(), way),
                GameKeys.isWalking());
        if (IkGui.isMouseClicked(MouseButton.RIGHT)) {
            isPressed = false;
            pointing.menu();
        } else if (IkGui.isMouseClicked(MouseButton.LEFT)) {
            isPressed = true;
            isDragging = false;
            pressedOn = pointing.getAim() == null ? pointing.getThing() : null;
        }
        if (isPressed) {
            press();
        }
    }

    /** Go on with a click. It counts when it ends, since until then it may be for dragging. */
    private void press() {
        if (!isDragging && pressedOn != null && IkGui.isMouseDragging(MouseButton.LEFT)) {
            isDragging = pointing.drag(pressedOn);
            pressedOn = null;
        }
        if (!IkGui.isMouseReleased(MouseButton.LEFT)) {
            return;
        }
        isPressed = false;
        if (isDragging) {
            pointing.drop(GameKeys.isAfterwards());
        } else {
            pointing.click(GameKeys.isAfterwards());
        }
    }

    private void drawSign(@NonNull Moment now, @NonNull Viewport screen) {
        final ThingId thing =
                pointing.getMenu() == null ? pointing.getThing() : pointing.getMenu().thing();
        if (thing == null && (pointing.getAim() == null || isPressed)) {
            return;
        }
        if (thing != null
                && (sign == null || !sign.thing().equals(thing) || signVersion != now.version())) {
            sign = signOf(now, thing);
            signVersion = now.version();
        }
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x / 2,
                screen.position.y + EDGE,
                Condition.ALWAYS,
                0.5f,
                0);
        if (IkGui.begin("##sign", null, SIGN)) {
            if (pointing.getAim() != null && !isPressed) {
                IkGui.textColored(
                        ASKING,
                        ClientStrings.format(
                                "AIMING", player.label(pointing.getAim().choice()).name()));
            }
            if (thing != null) {
                IkGui.textUnformatted(sign.title());
                if (sign.most() > 0) {
                    IkGui.progressBar((float) sign.left() / sign.most(), WRAP, 0, sign.health());
                }
                sign.remarks().forEach(remark -> IkGui.textColored(FAINT, remark));
            }
        }
        IkGui.end();
    }

    private Sign signOf(@NonNull Moment now, @NonNull ThingId thing) {
        final ThingView view = now.known().things().get(thing);
        final Blueprint kind = packs.blueprint(view.blueprint());
        final Info.Health health = packs.rules().info().health();
        final long most = health == null ? 0 : packs.rules().number(kind, health.pool(), Dice.MOST);
        final long left = health == null ? 0 : Math.max(0, most - view.missing(health.pool()));
        return new Sign(
                thing,
                player.title(thing),
                left,
                most,
                ClientStrings.format("HEALTH", number(left, 0), number(most, 0)),
                player.remarks(thing));
    }

    /** Say whether time stands still, and what is left of a turn. */
    private void drawClock(@NonNull Moment now, @NonNull Viewport screen) {
        final ToClient.Member member = now.member(now.self());
        final boolean isPaused = now.situation().paused();
        if (member == null || !isPaused && member.mode() == ToClient.Mode.REAL_TIME) {
            return;
        }
        IkGui.setNextWindowPos(
                screen.position.x + EDGE, screen.position.y + EDGE, Condition.ALWAYS);
        if (IkGui.begin("##clock", null, SIGN)) {
            if (isPaused) {
                IkGui.textColored(ASKING, ClientStrings.format("PAUSED"));
            }
            if (member.mode() == ToClient.Mode.TURN && !member.ended()) {
                IkGui.textUnformatted(
                        ClientStrings.format(
                                "TURN",
                                member.round(),
                                meters(member.moveLeft()),
                                member.actionsLeft()));
            } else if (member.mode() != ToClient.Mode.REAL_TIME) {
                IkGui.textUnformatted(ClientStrings.format("TURN_WAITS", member.round()));
            }
        }
        IkGui.end();
    }

    private void drawNotes(@NonNull Viewport screen) {
        final Preview preview = pointing.preview();
        if (preview == null || !IkGui.isMousePosValid() || IkGui.getIO().wantCaptureMouse) {
            return;
        }
        if (preview != noted) {
            noted = preview;
            notes = notesOn(preview);
        }
        if (notes.isEmpty()) {
            return;
        }
        final Vector2f mouse = IkGui.getIO().mousePosition;
        // On the side with more room
        IkGui.setNextWindowPos(
                mouse.x + 2 * EDGE,
                mouse.y + EDGE,
                Condition.ALWAYS,
                mouse.x > screen.position.x + screen.size.x * 0.75f ? 1 : 0,
                mouse.y > screen.position.y + screen.size.y * 0.75f ? 1 : 0);
        if (IkGui.begin("##notes", null, SIGN)) {
            notes.forEach(note -> IkGui.textColored(note.color(), note.text()));
        }
        IkGui.end();
    }

    private List<Note> notesOn(@NonNull Preview preview) {
        final List<Note> out = new ArrayList<>();
        if (preview.choice() != null) {
            final Narration.Label label = player.label(preview.choice());
            out.add(new Note(label.name(), preview.choice().harms() ? BAD : PLAIN));
        }
        if (preview.reason() != null) {
            out.add(new Note(player.say(preview.reason()), BAD));
            return out;
        }
        if (preview.landing() != null && !preview.landing().isFree() && preview.isWay()) {
            out.add(new Note(ClientStrings.format("NO_ROOM"), BAD));
        }
        if (preview.chance() != null) {
            out.add(new Note(chance(preview.chance(), "CHANCE_AGAINST"), ASKING));
        }
        if (preview.isFar()) {
            out.add(new Note(ClientStrings.format("HARDER", meters(preview.range().near())), BAD));
        }
        if (!preview.isWay()) {
            out.add(new Note(ClientStrings.format("NO_WAY"), BAD));
        }
        if (preview.isBlocked()) {
            out.add(new Note(ClientStrings.format("BLOCKED"), FAINT));
        }
        if (preview.isPathShown() && !preview.path().isEmpty()) {
            out.add(
                    new Note(
                            preview.left() == Preview.NO_TURNS
                                    ? ClientStrings.format("LENGTH", meters(preview.length()))
                                    : ClientStrings.format(
                                            "LENGTH_LEFT",
                                            meters(preview.length()),
                                            meters(Math.max(0, preview.left() - preview.effort()))),
                            preview.isEnough() ? FAINT : BAD));
            if (!preview.isEnough()) {
                out.add(new Note(ClientStrings.format("TOO_FAR"), BAD));
            }
        }
        for (ThingId danger : preview.dangers()) {
            out.add(new Note(ClientStrings.format("DANGER", player.title(danger)), BAD));
        }
        return out;
    }

    private static String chance(@NonNull KnownWorld.Chance chance, @NonNull String key) {
        return ClientStrings.format(key, chance.percent(), chance.against());
    }

    private static String meters(long thousandths) {
        return number(thousandths, 1);
    }

    private static String number(long thousandths, int digits) {
        return BigDecimal.valueOf(thousandths)
                .divide(BigDecimal.valueOf(Units.THOUSAND))
                .setScale(digits, RoundingMode.HALF_UP)
                .toPlainString();
    }

    /** Whether a click began in this frame, which closes whatever pops up in it. */
    private static boolean isClicked() {
        return IkGui.isMouseClicked(MouseButton.LEFT) || IkGui.isMouseClicked(MouseButton.RIGHT);
    }

    /** Give up with a key, which the game doesn't see while a menu has the keyboard. */
    private boolean isGivenUp() {
        return IkGui.isKeyPressed(Key.ESCAPE) && pointing.cancel();
    }

    private void drawMenu(@NonNull Moment now) {
        final Menu menu = pointing.getMenu();
        if (menu == null) {
            menuFor = null;
        } else if (!Objects.equals(menuFor, menu.thing()) && !isClicked()) {
            menuFor = menu.thing();
            IkGui.openPopup(MENU);
        }
        if (!IkGui.beginPopup(MENU, POPUP)) {
            if (menuFor != null) {
                // Clicked away
                menuFor = null;
                pointing.cancel();
            }
            return;
        }
        if (menu == null || isGivenUp()) {
            IkGui.closeCurrentPopup();
            IkGui.endPopup();
            return;
        }
        IkGui.separatorText(player.title(menu.thing()));
        for (int i = 0; i < menu.choices().size(); ++i) {
            IkGui.pushID(i);
            drawChoice(menu.thing(), menu.choices().get(i));
            IkGui.popID();
        }
        if (!menu.inside().isEmpty() && IkGui.beginMenu(ClientStrings.format("INSIDE"))) {
            for (int i = 0; i < menu.inside().size(); ++i) {
                IkGui.pushID(i);
                if (IkGui.menuItem(player.title(menu.inside().get(i)))) {
                    pointing.open(menu.inside().get(i));
                }
                IkGui.popID();
            }
            IkGui.endMenu();
        }
        IkGui.endPopup();
    }

    private void drawChoice(@NonNull ThingId thing, @NonNull Choice choice) {
        final Narration.Label label = player.label(choice);
        final KnownWorld.Chance chance = pointing.chance(thing, choice);
        final boolean isPossible = choice.reason() == null;
        final boolean isMore = pointing.needsTarget(choice) || choice.needsInstrument();
        final String name = nameOf(choice, label.name());
        final boolean isRed = choice.harms() && isPossible;
        if (isRed) {
            IkGui.pushStyleColor(ColorType.TEXT, BAD);
        }
        final boolean isChosen =
                IkGui.menuItem(
                        isMore ? ClientStrings.format("MORE", name) : name,
                        chance == null ? null : chance(chance, "CHANCE"),
                        false,
                        isPossible);
        if (isRed) {
            IkGui.popStyleColor();
        }
        if (IkGui.isItemHovered(HoveredFlags.ALLOW_WHEN_DISABLED)) {
            if (IkGui.beginTooltip()) {
                IkGui.pushTextWrapPos(WRAP);
                IkGui.textUnformatted(label.text());
                if (!isPossible) {
                    IkGui.pushStyleColor(ColorType.TEXT, BAD);
                    IkGui.textUnformatted(player.say(choice.reason()));
                    IkGui.popStyleColor();
                }
                IkGui.popTextWrapPos();
                IkGui.endTooltip();
            }
        }
        if (isChosen) {
            pointing.choose(choice, GameKeys.isAfterwards());
        }
    }

    /** What a choice is called, with what would be used if that is picked by itself. */
    private String nameOf(@NonNull Choice choice, @NonNull String name) {
        final ActionKind kind = packs.rules().actions().get(choice.action());
        return kind == null || kind.best() == null
                ? name
                : ClientStrings.format(
                        "WIELDED",
                        name,
                        choice.instruments().isEmpty()
                                ? ClientStrings.format("BARE_HANDS")
                                : player.title(choice.instruments().getFirst()));
    }

    private void drawPicking() {
        final Choice choice = pointing.getPicking();
        if (choice == null) {
            isPickingShown = false;
        } else if (!isPickingShown && !isClicked()) {
            isPickingShown = true;
            IkGui.openPopup(PICKING);
        }
        if (!IkGui.beginPopup(PICKING, POPUP)) {
            if (isPickingShown) {
                isPickingShown = false;
                pointing.cancel();
            }
            return;
        }
        if (choice == null || isGivenUp()) {
            IkGui.closeCurrentPopup();
            IkGui.endPopup();
            return;
        }
        IkGui.separatorText(player.label(choice).name());
        IkGui.textColored(FAINT, ClientStrings.format("PICKING"));
        if (choice.mayBeBare() && drawInstrument(null, ClientStrings.format("BARE"))) {
            pointing.pick(null);
        }
        for (int i = 0; i < choice.instruments().size() && pointing.getPicking() != null; ++i) {
            final ThingId instrument = choice.instruments().get(i);
            IkGui.pushID(i);
            if (drawInstrument(instrument, player.title(instrument))) {
                pointing.pick(instrument);
            }
            IkGui.popID();
        }
        IkGui.endPopup();
    }

    private boolean drawInstrument(ThingId instrument, @NonNull String name) {
        final KnownWorld.Chance chance = pointing.chanceWith(instrument);
        return IkGui.menuItem(name, chance == null ? null : chance(chance, "CHANCE"));
    }

    private void drawLog(@NonNull Moment now, @NonNull Viewport screen) {
        if (!isLogShown) {
            return;
        }
        final float high = screen.size.y * LOG_HEIGHT;
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x - LOG_WIDTH - EDGE,
                screen.position.y + screen.size.y - high - EDGE,
                Condition.ALWAYS);
        IkGui.setNextWindowSize(LOG_WIDTH, high, Condition.ALWAYS);
        if (IkGui.begin(ClientStrings.format("TITLE_LOG") + "##log", null, FIXED)) {
            for (int i = 0; i < journal.lines().size(); ++i) {
                drawLine(journal.lines().get(i));
            }
            drawOptions(now);
            if (read != journal.getCount()) {
                read = journal.getCount();
                IkGui.setScrollHereY(1);
            }
        }
        IkGui.end();
    }

    private void drawLine(@NonNull Line line) {
        if (line.kind() == Line.Kind.TURN) {
            IkGui.separator();
        }
        IkGui.pushStyleColor(
                ColorType.TEXT,
                switch (line.kind()) {
                    case TOLD -> PLAIN;
                    case ANSWER -> OWN;
                    case QUESTION, TURN -> ASKING;
                    case NUMBERS -> FAINT;
                });
        IkGui.textWrapped(line.text());
        IkGui.popStyleColor();
        if (line.detail() != null) {
            IkGui.setItemTooltip(line.detail());
        }
        if (IkGui.isItemClicked()) {
            line.about().stream()
                    .filter(thing -> shown.bounds(thing) != null)
                    .findFirst()
                    .ifPresent(show);
        }
    }

    /** What was asked can be answered with a click, unless something else was typed since. */
    private void drawOptions(@NonNull Moment now) {
        if (now.question() == null) {
            return;
        }
        for (int i = 0; i < now.question().texts().size(); ++i) {
            IkGui.pushID(i);
            if (IkGui.smallButton(i + 1 + ". " + now.question().texts().get(i))) {
                player.answer(i);
            }
            IkGui.popID();
        }
    }

    private void drawText(@NonNull Viewport screen) {
        if (!isTyping) {
            return;
        }
        // In the middle, or as close to it as the log leaves room for
        final float room = screen.size.x - 2 * EDGE - (isLogShown ? LOG_WIDTH + EDGE : 0);
        final float width = Math.min(TEXT_WIDTH, room);
        final float middle = Math.min(screen.size.x / 2, EDGE + room - width / 2);
        IkGui.setNextWindowPos(
                screen.position.x + middle,
                screen.position.y + screen.size.y - EDGE,
                Condition.ALWAYS,
                0.5f,
                1);
        IkGui.setNextWindowSize(width, 0, Condition.ALWAYS);
        if (IkGui.begin("##typing", null, FIXED & ~WindowFlags.NO_NAV)) {
            if (isTypingNew) {
                IkGui.setKeyboardFocusHere();
            }
            IkGui.setNextItemWidth(-1);
            final boolean isDone =
                    IkGui.inputTextWithHint(
                            "##typed",
                            ClientStrings.format("TEXT_HINT"),
                            text,
                            InputTextFlags.ENTER_RETURNS_TRUE | InputTextFlags.CALLBACK_HISTORY,
                            history);
            if (isDone) {
                final String typed = text.get().strip();
                if (!typed.isEmpty()) {
                    journal.typed(typed);
                    player.type(typed);
                }
                isTyping = false;
            } else if (!isTypingNew && IkGui.isItemDeactivated()) {
                // Escape, or a click somewhere else
                isTyping = false;
            }
            isTypingNew = false;
        }
        IkGui.end();
    }
}
