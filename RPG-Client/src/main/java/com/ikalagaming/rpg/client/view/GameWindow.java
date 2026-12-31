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
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Line;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.Rolled;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.client.play.Companions;
import com.ikalagaming.rpg.client.play.Handling;
import com.ikalagaming.rpg.client.play.Hotbar;
import com.ikalagaming.rpg.client.play.Journal;
import com.ikalagaming.rpg.client.play.Menu;
import com.ikalagaming.rpg.client.play.Pointing;
import com.ikalagaming.rpg.client.play.Preview;
import com.ikalagaming.rpg.client.play.Rolls;
import com.ikalagaming.rpg.client.scene.Lens;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector2f;
import org.joml.Vector3d;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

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

    /** How far a notch of the wheel turns what is dragged, in degrees. */
    private static final int NOTCH = 15;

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

    private final LoadedPacks packs;
    private final TextPlayer player;
    private final Pointing pointing;
    private final Journal journal;
    private final Shown shown;
    private final MapCamera camera;

    /** Moves the camera to a thing. */
    private final Consumer<ThingId> show;

    /** Opens the menu. */
    private final Runnable menu;

    private final Lens lens = new Lens();
    private final MapMarks marks;
    private final Companions together;
    private final Belongings belongings;
    private final ItemGrid grid;
    private final Carrying carrying;
    private final Panels panels;
    private final Portraits portraits;
    @Getter private final Hotbar hotbar;
    private final BarView bar;
    private final TurnRow turns;
    @Getter private final Rolls rolls;
    private final DiceWindow dice;
    private final TalkWindow talks;

    private Reading reading = Reading.USUAL;

    /** When the last frame was drawn, in milliseconds. */
    private long drawn;

    /** Whether nothing but the map is shown, and what can't wait. */
    private boolean isHidden;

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
     * @param health How well it is.
     * @param remarks What is to be seen of it.
     */
    private record Sign(
            @NonNull ThingId thing,
            @NonNull String title,
            @NonNull Health health,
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
     * @param pictures The pictures of items and characters.
     * @param show Moves the camera to a thing.
     * @param menu Opens the menu.
     */
    GameWindow(
            @NonNull LoadedPacks packs,
            @NonNull TextPlayer player,
            @NonNull Journal journal,
            @NonNull Shown shown,
            @NonNull MapCamera camera,
            @NonNull Pictures pictures,
            @NonNull Consumer<ThingId> show,
            @NonNull Runnable menu) {
        super(WINDOW_NAME, FIXED);
        this.packs = packs;
        this.player = player;
        this.journal = journal;
        this.shown = shown;
        this.camera = camera;
        this.show = show;
        this.menu = menu;
        pointing = new Pointing(packs, player);
        marks = new MapMarks(packs, shown, lens, player::title);
        together = new Companions(player);
        belongings = new Belongings(player);
        final Handling handling = new Handling(player);
        grid = new ItemGrid(belongings, pictures);
        carrying = new Carrying(pointing, belongings, handling);
        panels =
                new Panels(packs, player, pointing, belongings, handling, pictures, grid, carrying);
        portraits =
                new Portraits(packs, player, pointing, together, pictures, carrying, show, panels);
        hotbar = new Hotbar(packs);
        bar = new BarView(packs, player, pointing, hotbar, portraits, grid, carrying, show);
        turns = new TurnRow(packs, player, pointing, portraits, carrying, show);
        rolls = new Rolls(player);
        dice = new DiceWindow(player, rolls, carrying);
        talks = new TalkWindow(player, carrying);
        visible = true;
    }

    /** Hide everything but the map, or show it again. */
    void toggleHidden() {
        isHidden = !isHidden;
    }

    /**
     * Do what is in a place of the bar, or answer in a conversation.
     *
     * @param place Which, from 0.
     */
    void use(int place) {
        if (!rolls.isOpen() && !talks.use(place)) {
            bar.use(place, GameKeys.isAfterwards());
        }
    }

    /** Pick something to throw, and then where. */
    void aimThrow() {
        if (rolls.isOpen()) {
            return;
        }
        packs.rules().actions().values().stream()
                .filter(kind -> kind.bar() > 0 && kind.aim() != null && kind.instrument() != null)
                .min(Comparator.comparingInt(ActionKind::bar))
                .ifPresent(kind -> pointing.begin(kind.id(), GameKeys.isAfterwards()));
    }

    /**
     * Whether dice are thrown and don't lie still yet.
     *
     * @return True if so.
     */
    boolean isTumbling() {
        return rolls.isThrown() && rolls.lying() == null;
    }

    /** End the turn of whoever is played, or go on with it if that was done already. */
    void endTurn() {
        final Moment now = pointing.getNow();
        final ToClient.Member member = now == null ? null : now.member(now.self());
        if (member != null && member.mode() == ToClient.Mode.TURN) {
            player.command(member.ended() ? GameCommand.KEEP_TURN : GameCommand.END_TURN);
        }
    }

    /**
     * What the mouse wheel does while something is dragged.
     *
     * @return Told how many notches it was turned, or null if the wheel is for the camera.
     */
    IntConsumer wheel() {
        return carrying.isDragging() || isPressed && isDragging ? this::turn : null;
    }

    private void turn(int notches) {
        pointing.turn(notches * NOTCH);
    }

    /**
     * Show how a roll went.
     *
     * @param rolled How.
     */
    void show(@NonNull Rolled rolled) {
        rolls.add(rolled);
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

    /**
     * Give up on whatever is open, waits for a target or was asked.
     *
     * @return Whether there was anything.
     */
    boolean cancel() {
        final boolean isCarrying = isPressed && isDragging || carrying.isDragging();
        isPressed = false;
        carrying.stop();
        if (pointing.cancel() || isCarrying) {
            return true;
        }
        final Moment now = pointing.getNow();
        if (now != null && now.question() != null) {
            player.dropQuestion();
            return true;
        }
        return rolls.giveUp() || talks.close() || panels.close();
    }

    /**
     * Have it easier to read, or as usual.
     *
     * @param reading How.
     */
    void setReading(@NonNull Reading reading) {
        this.reading = reading;
    }

    private float logWidth() {
        return LOG_WIDTH * reading.scale();
    }

    /** Open the windows of the whole party, or close them. */
    void toggleParty() {
        panels.toggleParty();
    }

    /** Have the group stay together, or everyone go alone. */
    void toggleGroup() {
        together.toggle();
    }

    /**
     * Have the character keep out of sight, or stop that.
     *
     * @param all Whether everyone who stays with it does the same.
     */
    void sneak(boolean all) {
        final Moment now = pointing.getNow();
        if (now != null && !rolls.isOpen()) {
            pointing.sneak(all ? together.groupOf(now.self()) : Set.of(now.self()));
        }
    }

    /** Open the window with what whoever is played has, or close it. */
    void toggleItems() {
        panels.toggleItems();
    }

    /** Open the window with what is near, or close it. */
    void toggleNearby() {
        panels.toggleNearby();
    }

    /** Open the window with the quests, or close it. */
    void toggleQuests() {
        panels.toggleQuests();
    }

    /** Open the window about whoever is played, or close it. */
    void toggleSheet() {
        panels.toggleSheet();
    }

    /** Open a window about what the mouse is over, or close it. */
    void examine() {
        final ThingId thing = grid.getHovered() == null ? pointing.getThing() : grid.getHovered();
        if (thing != null) {
            panels.examine(thing);
        }
    }

    /**
     * Show what is in something.
     *
     * @param who Whoever looks into it.
     * @param thing What they look into.
     */
    void open(@NonNull ThingId who, @NonNull ThingId thing) {
        panels.open(who, thing);
    }

    /**
     * Show everything about a thing.
     *
     * @param thing The thing.
     */
    void examine(@NonNull ThingId thing) {
        if (!panels.isExamined(thing)) {
            panels.examine(thing);
        }
    }

    @Override
    public void draw(final int width, final int height) {
        pointing.refresh();
        final Moment now = pointing.getNow();
        if (now == null) {
            return;
        }
        reading.pushColors();
        draw(now);
        reading.popColors();
    }

    private void draw(@NonNull Moment now) {
        final Viewport screen = IkGui.getMainViewport();
        final long time = IkGui.getTime();
        final float seconds = drawn == 0 ? 0 : (time - drawn) / 1000f;
        drawn = time;
        hotbar.refresh(now);
        together.refresh(now);
        belongings.refresh(now);
        carrying.begin();
        lens.set(camera, screen.position.x, screen.position.y, screen.size.x, screen.size.y);
        point(now);
        marks.setPointed(isHidden ? null : turns.getHovered());
        marks.setFromAbove(camera.isDown());
        marks.draw(now, pointing, journal);
        grid.begin();
        if (isHidden) {
            dice.draw(now, screen, screen.size.y, seconds);
            reading.pushSize();
            drawMenu(now);
            drawPicking();
            drawText(screen, screen.size.y);
            reading.popSize();
            return;
        }
        TurnRow.drawFrame(now, screen);
        final float above = turns.draw(now, screen);
        reading.pushSize();
        drawSign(now, screen, above);
        drawClock(now, screen);
        drawNotes(screen);
        reading.popSize();
        drawMenuButton(screen);
        portraits.draw(now, screen);
        final float room = screen.size.x - (isLogShown ? logWidth() + EDGE : 0);
        final float bottom =
                talks.draw(now, screen, bar.draw(now, screen, room), room, isTumbling());
        dice.draw(now, screen, bottom, seconds);
        panels.draw(now, screen);
        reading.pushSize();
        if (carrying.isDragging() || isPressed && isDragging) {
            carrying.draw(now, fromMap(), grid);
        } else if (pointing.getMenu() == null) {
            grid.tell(now);
        }
        drawMenu(now);
        drawPicking();
        drawLog(now, screen);
        drawText(screen, bottom);
        reading.popSize();
    }

    /** Find what the mouse is over, and do what is clicked. */
    private void point(@NonNull Moment now) {
        final IkIO io = IkGui.getIO();
        if (carrying.isDragging()) {
            // The windows think of the mouse as theirs until it is let go
            isPressed = true;
            isDragging = true;
            pressedOn = null;
        }
        final boolean isHeld = isPressed && isDragging;
        if (rolls.isOpen() && !isHeld) {
            pointing.hover(null, null, false);
            isPressed = false;
            return;
        }
        if (isHeld ? carrying.isOverWindow() : io.wantCaptureMouse || !IkGui.isMousePosValid()) {
            pointing.hover(null, null, false);
            if (isHeld && IkGui.isMouseClicked(MouseButton.RIGHT)) {
                carrying.stop();
                pointing.cancel();
                isPressed = false;
            } else if (isHeld && IkGui.isMouseReleased(MouseButton.LEFT)) {
                carrying.drop(now, fromMap(), GameKeys.isAfterwards());
                pointing.cancel();
                isPressed = false;
            }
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
            carrying.stop();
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
            carrying.dropOnMap(GameKeys.isAfterwards());
        } else {
            pointing.click(GameKeys.isAfterwards());
        }
    }

    /** What is dragged as far as the map is concerned, or null. */
    private ThingId fromMap() {
        return pointing.getAim() == null ? null : pointing.getAim().instrument();
    }

    private void drawMenuButton(@NonNull Viewport screen) {
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x - EDGE,
                screen.position.y + EDGE,
                Condition.ALWAYS,
                1,
                0);
        if (IkGui.begin("##menu button", null, FIXED | WindowFlags.ALWAYS_AUTO_RESIZE)) {
            carrying.cover();
            if (IkGui.button(ClientStrings.format("MENU"))) {
                menu.run();
            }
        }
        IkGui.end();
    }

    private void drawSign(@NonNull Moment now, @NonNull Viewport screen, float above) {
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
                screen.position.y + above + EDGE,
                Condition.ALWAYS,
                0.5f,
                0);
        if (IkGui.begin("##sign", null, SIGN)) {
            if (pointing.getAim() != null && !isPressed) {
                IkGui.textColored(
                        Tints.ASKING,
                        ClientStrings.format(
                                "AIMING", player.label(pointing.getAim().choice()).name()));
            }
            if (thing != null) {
                IkGui.textUnformatted(sign.title());
                sign.health().draw(WRAP);
                sign.remarks().forEach(remark -> IkGui.textColored(Tints.FAINT, remark));
            }
        }
        IkGui.end();
    }

    private Sign signOf(@NonNull Moment now, @NonNull ThingId thing) {
        final ThingView view = now.known().things().get(thing);
        return new Sign(thing, player.title(thing), Health.of(packs, view), player.remarks(thing));
    }

    /** Say whether time stands still, and which round it is. */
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
                IkGui.textColored(Tints.ASKING, ClientStrings.format("PAUSED"));
            }
            if (member.mode() == ToClient.Mode.TURN && !member.ended()) {
                IkGui.textUnformatted(ClientStrings.format("TURN", member.round()));
            } else if (member.mode() != ToClient.Mode.REAL_TIME) {
                IkGui.textUnformatted(ClientStrings.format("TURN_WAITS", member.round()));
            }
        }
        IkGui.end();
    }

    private void drawNotes(@NonNull Viewport screen) {
        final Preview preview = pointing.preview();
        final boolean isOverWindow =
                carrying.isDragging() ? carrying.isOverWindow() : IkGui.getIO().wantCaptureMouse;
        if (preview == null || !IkGui.isMousePosValid() || isOverWindow) {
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
            out.add(new Note(label.name(), preview.choice().harms() ? Tints.BAD : Tints.PLAIN));
        }
        if (preview.reason() != null) {
            out.add(new Note(player.say(preview.reason()), Tints.BAD));
            return out;
        }
        if (preview.landing() != null && !preview.landing().isFree() && preview.isWay()) {
            out.add(new Note(ClientStrings.format("NO_ROOM"), Tints.BAD));
        }
        if (preview.chance() != null) {
            out.add(new Note(chance(preview.chance(), "CHANCE_AGAINST"), Tints.ASKING));
        }
        if (preview.isFar()) {
            out.add(
                    new Note(
                            ClientStrings.format("HARDER", meters(preview.range().near())),
                            Tints.BAD));
        }
        if (!preview.isWay()) {
            out.add(new Note(ClientStrings.format("NO_WAY"), Tints.BAD));
        }
        if (preview.isBlocked()) {
            out.add(new Note(ClientStrings.format("BLOCKED"), Tints.FAINT));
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
                            preview.isEnough() ? Tints.FAINT : Tints.BAD));
            if (!preview.isEnough()) {
                out.add(new Note(ClientStrings.format("TOO_FAR"), Tints.BAD));
            }
        }
        for (ThingId danger : preview.dangers()) {
            out.add(new Note(ClientStrings.format("DANGER", player.title(danger)), Tints.BAD));
        }
        return out;
    }

    private static String chance(@NonNull KnownWorld.Chance chance, @NonNull String key) {
        return ClientStrings.format(key, chance.percent(), chance.against());
    }

    /**
     * Write a length.
     *
     * @param thousandths How long, in thousandths of a meter.
     * @return That in meters.
     */
    static String meters(long thousandths) {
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
            IkGui.pushStyleColor(ColorType.TEXT, Tints.BAD);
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
                    IkGui.pushStyleColor(ColorType.TEXT, Tints.BAD);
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
        IkGui.textColored(Tints.FAINT, ClientStrings.format("PICKING"));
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
                screen.position.x + screen.size.x - logWidth() - EDGE,
                screen.position.y + screen.size.y - high - EDGE,
                Condition.ALWAYS);
        IkGui.setNextWindowSize(logWidth(), high, Condition.ALWAYS);
        if (IkGui.begin(ClientStrings.format("TITLE_LOG") + "##log", null, FIXED)) {
            carrying.cover();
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
                    case TOLD, SPEECH -> Tints.PLAIN;
                    case QUEST -> Tints.GOOD;
                    case ANSWER -> Tints.OWN;
                    case QUESTION, TURN -> Tints.ASKING;
                    case NUMBERS -> Tints.FAINT;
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

    private void drawText(@NonNull Viewport screen, float bottom) {
        if (!isTyping) {
            return;
        }
        // In the middle, or as close to it as the log leaves room for
        final float room = screen.size.x - 2 * EDGE - (isLogShown ? logWidth() + EDGE : 0);
        final float width = Math.min(TEXT_WIDTH, room);
        final float middle = Math.min(screen.size.x / 2, EDGE + room - width / 2);
        IkGui.setNextWindowPos(
                screen.position.x + middle,
                screen.position.y + bottom - EDGE - IkGui.getFontSize(),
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
