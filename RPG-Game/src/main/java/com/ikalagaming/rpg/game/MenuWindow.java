package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.input.ControlsScreen;
import com.ikalagaming.graphics.options.GraphicsOptionsScreen;
import com.ikalagaming.rpg.client.view.Reading;
import com.ikalagaming.rpg.network.RpgNetwork;
import com.ikalagaming.rpg.state.SaveFolder;

import lombok.NonNull;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.List;

/** Draws the start screen and the menu of a game, one page at a time. Render thread only. */
final class MenuWindow extends GuiWindow {

    /** What the window manager calls it. */
    static final String WINDOW_NAME = "RPG Menu";

    private static final int FIXED =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_COLLAPSE;

    /** Behind the start screen. */
    private static final int WALL = Color.rgba(28, 24, 22, 255);

    /** Over a game whose menu is open. */
    private static final int VEIL = Color.rgba(0, 0, 0, 120);

    private static final int BAD = Color.rgba(240, 120, 100, 255);
    private static final int FAINT = Color.rgba(170, 170, 170, 255);

    /** The usual sizes, in pixels, which grow with the letters. */
    private static final float BUTTON_WIDTH = 260;

    private static final float BUTTON_HEIGHT = 34;
    private static final float PAGE_WIDTH = 560;
    private static final float LIST_HEIGHT = 330;

    /** How much of a line of the list its text leaves for buttons. */
    private static final float LINE_BUTTONS = 125;

    /** For how many frames a page ignores Escape, which may still be the press that opened it. */
    private static final int SETTLE_FRAMES = 5;

    /** The longest address and password one can type. */
    private static final int LONGEST = 200;

    private final Lobby lobby;
    private final GameOptions options;

    /** Told when the player picks another option. */
    private final Runnable changed;

    private final ControlsScreen controls;
    private final GraphicsOptionsScreen graphics;

    private final IkString name;
    private final IkString address;
    private final IkString password = new IkString(LONGEST);
    private final IkString port;
    private final IkString saveName = new IkString(SaveFolder.LONGEST_NAME + 1);

    /** The page that was drawn last. */
    private Lobby.Page last;

    /** How many frames the page has been drawn for. */
    private int age;

    /** The save to delete if the player is sure, or null. */
    private Lobby.Row deleting;

    /** The part of the credits whose license is shown, or null. */
    private Credits.Part shown;

    private String license = "";

    /** Where others find this computer. */
    private List<String> addresses = List.of();

    /**
     * The menus.
     *
     * @param context The plugin's graphics.
     * @param lobby What the menus are about.
     * @param options What the player picked.
     * @param changed Told when they pick something else.
     */
    MenuWindow(
            @NonNull GraphicsContext context,
            @NonNull Lobby lobby,
            @NonNull GameOptions options,
            @NonNull Runnable changed) {
        super(WINDOW_NAME, FIXED);
        this.lobby = lobby;
        this.options = options;
        this.changed = changed;
        // Done comes back to the page they were opened from, which is still open underneath
        controls = new ControlsScreen(context, () -> {});
        graphics = new GraphicsOptionsScreen(context, () -> {});
        name = new IkString(options.getName(), RpgNetwork.LONGEST_NAME + 1);
        address = new IkString(options.getAddress(), LONGEST);
        port = new IkString(String.valueOf(options.getPort()), 6);
        visible = true;
    }

    /**
     * Whether anything is over the game.
     *
     * @return True if so.
     */
    boolean isOpen() {
        return lobby.page() != null || lobby.getBusy() != null;
    }

    @Override
    public void draw(final int width, final int height) {
        if (!isOpen()) {
            last = null;
            return;
        }
        final boolean isElsewhere = controls.isOpen() || graphics.isOpen();
        final Viewport screen = IkGui.getMainViewport();
        drawBehind(screen);
        if (isElsewhere) {
            last = null;
            return;
        }
        if (lobby.page() != last) {
            last = lobby.page();
            age = 0;
            deleting = null;
            shown = null;
            addresses = List.of();
        }
        final Reading reading = options.getReading();
        reading.pushColors();
        reading.pushSize();
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x / 2,
                screen.position.y + screen.size.y / 2,
                Condition.ALWAYS,
                0.5f,
                0.5f);
        if (IkGui.begin("##page", null, FIXED | WindowFlags.ALWAYS_AUTO_RESIZE)) {
            final boolean isGoingBack =
                    age > SETTLE_FRAMES
                            && !IkGui.getIO().wantTextInput
                            && IkGui.isKeyPressed(Key.ESCAPE, false);
            drawPage();
            if (isGoingBack) {
                back();
            }
        }
        IkGui.end();
        reading.popSize();
        reading.popColors();
        ++age;
    }

    /** Hide the game, or what there would be instead of one. */
    private void drawBehind(@NonNull Viewport screen) {
        IkGui.getBackgroundDrawList()
                .addRectFilled(
                        screen.position.x,
                        screen.position.y,
                        screen.position.x + screen.size.x,
                        screen.position.y + screen.size.y,
                        lobby.getGame() == null ? WALL : VEIL);
    }

    /** Close what is open on the page, or go to the page before. */
    private void back() {
        if (deleting != null) {
            deleting = null;
        } else if (shown != null) {
            shown = null;
        } else {
            lobby.back();
        }
    }

    private void drawPage() {
        if (lobby.getBusy() != null) {
            IkGui.textUnformatted(lobby.getBusy());
            if (lobby.canGiveUp() && button("GIVE_UP")) {
                lobby.back();
            }
            return;
        }
        if (lobby.getAsking() != null) {
            drawAsking(lobby.getAsking());
            return;
        }
        final Lobby.Page page = lobby.page();
        if (page == null) {
            return;
        }
        switch (page) {
            case START -> drawStart();
            case NEW_GAME -> drawNew();
            case SAVES -> drawSaves();
            case MULTIPLAYER -> drawMultiplayer();
            case JOIN -> drawJoin();
            case HOST -> drawHost();
            case OPTIONS -> drawOptions();
            case CREDITS -> drawCredits();
            case GAME -> drawGame();
            case SAVE -> drawSave();
            case OTHERS -> drawOthers();
        }
    }

    private void drawAsking(@NonNull Lobby.Asking asking) {
        title("SCRIPTS_TITLE");
        asking.packs().forEach(IkGui::bulletText);
        wrapped(GameStrings.format("SCRIPTS_SURE"));
        IkGui.spacing();
        if (smallButton("SCRIPTS_ALLOW")) {
            lobby.allow();
        }
        IkGui.sameLine();
        if (smallButton("SCRIPTS_CANCEL")) {
            lobby.back();
        }
    }

    private float scaled(float size) {
        return size * options.getReading().scale();
    }

    private boolean button(@NonNull String key) {
        return IkGui.button(GameStrings.format(key), scaled(BUTTON_WIDTH), scaled(BUTTON_HEIGHT));
    }

    private boolean smallButton(@NonNull String key) {
        return IkGui.button(GameStrings.format(key));
    }

    private void title(@NonNull String key) {
        IkGui.separatorText(GameStrings.format(key));
        // Pages with text are as wide as each other, whatever it says
        IkGui.dummy(scaled(PAGE_WIDTH), 0);
        drawNotes();
    }

    private void drawNotes() {
        for (String note : lobby.getNotes()) {
            IkGui.pushStyleColor(ColorType.TEXT, BAD);
            wrapped(note);
            IkGui.popStyleColor();
        }
    }

    /** Write something that isn't wider than a page. */
    private void wrapped(@NonNull String text) {
        IkGui.pushTextWrapPos(scaled(PAGE_WIDTH));
        IkGui.textUnformatted(text);
        IkGui.popTextWrapPos();
    }

    private void faint(@NonNull String text) {
        IkGui.pushStyleColor(ColorType.TEXT, FAINT);
        wrapped(text);
        IkGui.popStyleColor();
    }

    private void drawBack() {
        IkGui.spacing();
        if (smallButton("BACK")) {
            back();
        }
    }

    private void drawStart() {
        drawNotes();
        if (!lobby.getSaves().isEmpty()) {
            if (button("START_CONTINUE")) {
                lobby.goOn();
            }
            final Lobby.Row newest = lobby.getSaves().getFirst();
            IkGui.setItemTooltip(
                    newest.title()
                            + "\n"
                            + GameStrings.format("SAVES_OF", newest.campaign(), newest.time()));
        }
        if (button("START_NEW")) {
            lobby.go(Lobby.Page.NEW_GAME);
        }
        if (button("START_LOAD")) {
            lobby.go(Lobby.Page.SAVES);
        }
        if (button("START_MULTIPLAYER")) {
            lobby.go(Lobby.Page.MULTIPLAYER);
        }
        if (button("START_OPTIONS")) {
            lobby.go(Lobby.Page.OPTIONS);
        }
        if (button("START_CREDITS")) {
            lobby.go(Lobby.Page.CREDITS);
        }
        if (button("START_QUIT")) {
            lobby.quit();
        }
    }

    private void drawNew() {
        title("NEW_TITLE");
        drawHosted();
        if (lobby.getCampaigns().isEmpty()) {
            wrapped(GameStrings.format("NEW_NONE"));
        }
        for (Lobby.Campaign campaign : lobby.getCampaigns()) {
            if (IkGui.button(
                    campaign.name() + "##" + campaign.id(),
                    scaled(PAGE_WIDTH),
                    scaled(BUTTON_HEIGHT))) {
                lobby.start(campaign.id(), true);
            }
        }
        drawBack();
    }

    private void drawHosted() {
        if (lobby.getHosting() != null) {
            wrapped(GameStrings.format("HOSTED"));
        }
    }

    private void drawSaves() {
        title("SAVES_TITLE");
        drawHosted();
        if (deleting != null) {
            wrapped(GameStrings.format("SAVES_SURE", deleting.title() + ", " + deleting.time()));
            if (smallButton("SAVES_DELETE")) {
                lobby.delete(deleting.save());
                deleting = null;
            }
            IkGui.sameLine();
            if (smallButton("SAVES_KEEP")) {
                deleting = null;
            }
            return;
        }
        if (lobby.getSaves().isEmpty()) {
            wrapped(GameStrings.format("SAVES_NONE"));
        } else if (IkGui.beginChild("##saves", scaled(PAGE_WIDTH), scaled(LIST_HEIGHT))) {
            for (Lobby.Row row : lobby.getSaves()) {
                IkGui.pushID(row.save().name());
                IkGui.beginGroup();
                IkGui.textUnformatted(row.title());
                IkGui.textColored(
                        FAINT, GameStrings.format("SAVES_OF", row.campaign(), row.time()));
                IkGui.endGroup();
                IkGui.sameLine((int) scaled(PAGE_WIDTH - LINE_BUTTONS));
                if (smallButton("SAVES_LOAD")) {
                    lobby.load(row.save());
                }
                IkGui.sameLine();
                if (smallButton("SAVES_DELETE")) {
                    deleting = row;
                }
                IkGui.separator();
                IkGui.popID();
            }
        }
        if (!lobby.getSaves().isEmpty()) {
            IkGui.endChild();
        }
        drawBack();
    }

    private void drawMultiplayer() {
        title("MULTIPLAYER_TITLE");
        if (button("MULTIPLAYER_JOIN")) {
            lobby.go(Lobby.Page.JOIN);
        }
        if (button("MULTIPLAYER_HOST")) {
            lobby.go(Lobby.Page.HOST);
        }
        faint(GameStrings.format("MULTIPLAYER_SAME"));
        drawBack();
    }

    /** Whether Enter was pressed in it. */
    private boolean field(
            @NonNull String key, @NonNull IkString text, @NonNull String hint, int flags) {
        IkGui.textUnformatted(GameStrings.format(key));
        IkGui.setNextItemWidth(scaled(PAGE_WIDTH));
        return IkGui.inputTextWithHint(
                "##" + key, hint, text, flags | InputTextFlags.ENTER_RETURNS_TRUE);
    }

    private void drawJoin() {
        title("JOIN_TITLE");
        boolean isEntered =
                field("JOIN_ADDRESS", address, GameStrings.format("JOIN_ADDRESS_HINT"), 0);
        isEntered |= field("YOUR_NAME", name, "", 0);
        isEntered |=
                field(
                        "PASSWORD",
                        password,
                        GameStrings.format("PASSWORD_HINT"),
                        InputTextFlags.PASSWORD);
        IkGui.spacing();
        if (button("JOIN_GO") || isEntered) {
            keep();
            lobby.join(address.get(), name.get(), password.get());
        }
        drawBack();
    }

    /** Remember what was typed, apart from the password. */
    private void keep() {
        options.setAddress(address.get().strip());
        options.setName(name.get().strip());
        try {
            options.setPort(RpgNetwork.port(port.get().strip()));
        } catch (IllegalArgumentException e) {
            // The lobby says so
        }
        options.save();
    }

    private void drawHostFields() {
        field("YOUR_NAME", name, "", 0);
        field(
                "PASSWORD",
                password,
                GameStrings.format("HOST_PASSWORD_HINT"),
                InputTextFlags.PASSWORD);
        field("HOST_PORT", port, "", InputTextFlags.CHARS_DECIMAL);
        IkGui.spacing();
    }

    private void drawHost() {
        title("HOST_TITLE");
        drawHostFields();
        if (button("HOST_NEW")) {
            host(Lobby.Page.NEW_GAME);
        }
        IkGui.sameLine();
        if (button("HOST_SAVED")) {
            host(Lobby.Page.SAVES);
        }
        drawBack();
    }

    private void host(@NonNull Lobby.Page page) {
        keep();
        lobby.host(name.get(), password.get(), port.get(), page);
    }

    private void drawOptions() {
        title("OPTIONS_TITLE");
        if (button("OPTIONS_CONTROLS")) {
            controls.open();
        }
        IkGui.sameLine();
        if (button("OPTIONS_GRAPHICS")) {
            graphics.open();
        }
        IkGui.spacing();
        final Reading before = options.getReading();
        IkGui.alignTextToFramePadding();
        IkGui.textUnformatted(GameStrings.format("OPTIONS_SIZE"));
        for (int size : GameOptions.SIZES) {
            IkGui.sameLine();
            if (IkGui.radioButton(
                    GameStrings.format("OPTIONS_PERCENT", size), size == before.percent())) {
                change(new Reading(size, before.isDark()), options.isRollingByItself());
            }
        }
        if (IkGui.checkbox(GameStrings.format("OPTIONS_DARK"), before.isDark())) {
            change(new Reading(before.percent(), !before.isDark()), options.isRollingByItself());
        }
        if (IkGui.checkbox(GameStrings.format("OPTIONS_ROLL"), options.isRollingByItself())) {
            change(before, !options.isRollingByItself());
        }
        drawBack();
    }

    private void change(@NonNull Reading reading, boolean isRollingByItself) {
        options.setReading(reading);
        options.setRollingByItself(isRollingByItself);
        options.save();
        changed.run();
    }

    private void drawCredits() {
        title("CREDITS_TITLE");
        if (shown != null) {
            IkGui.textUnformatted(
                    GameStrings.format("CREDITS_PART", shown.name(), shown.license()));
            if (IkGui.beginChild("##license", scaled(PAGE_WIDTH), scaled(LIST_HEIGHT))) {
                IkGui.textWrapped(license);
            }
            IkGui.endChild();
            drawBack();
            return;
        }
        IkGui.textUnformatted(GameStrings.format("CREDITS_BY"));
        drawPart(Credits.GAME);
        IkGui.spacing();
        faint(GameStrings.format("CREDITS_PARTS"));
        if (IkGui.beginChild("##parts", scaled(PAGE_WIDTH), scaled(LIST_HEIGHT))) {
            Credits.PARTS.forEach(this::drawPart);
        }
        IkGui.endChild();
        drawBack();
    }

    private void drawPart(@NonNull Credits.Part part) {
        if (IkGui.selectable(GameStrings.format("CREDITS_PART", part.name(), part.license()))) {
            shown = part;
            license = part.read();
        }
    }

    private void drawGame() {
        IkGui.separatorText(GameStrings.format("GAME_TITLE"));
        drawNotes();
        if (button("GAME_RESUME")) {
            lobby.resume();
        }
        final boolean isOurs = lobby.getGame() instanceof LocalGame;
        IkGui.beginDisabled(!isOurs);
        if (button("GAME_SAVE")) {
            saveName.set("");
            lobby.go(Lobby.Page.SAVE);
        }
        if (button("GAME_LOAD")) {
            lobby.go(Lobby.Page.SAVES);
        }
        IkGui.endDisabled();
        if (button("GAME_OTHERS")) {
            lobby.go(Lobby.Page.OTHERS);
        }
        if (button("GAME_OPTIONS")) {
            lobby.go(Lobby.Page.OPTIONS);
        }
        if (button("GAME_LEAVE")) {
            lobby.leave();
        }
        if (isOurs) {
            IkGui.setItemTooltip(GameStrings.format("GAME_KEPT"));
        }
        if (button("GAME_QUIT")) {
            lobby.quit();
        }
        if (isOurs) {
            IkGui.setItemTooltip(GameStrings.format("GAME_KEPT"));
        }
    }

    private void drawSave() {
        title("SAVE_TITLE");
        if (age == 0) {
            IkGui.setKeyboardFocusHere();
        }
        final boolean isEntered = field("SAVE_NAME", saveName, "", 0);
        final String wanted = saveName.get().strip();
        boolean hasNames = false;
        boolean isThere = false;
        for (Lobby.Row row : lobby.getSaves()) {
            hasNames |= isNamed(row);
            // Some systems think of both as one file
            isThere |= isNamed(row) && row.save().name().equalsIgnoreCase(wanted);
        }
        if (isThere) {
            wrapped(GameStrings.format("SAVE_THERE"));
        }
        // Replacing one takes a click
        if (button(isThere ? "SAVE_REPLACE" : "SAVE_GO") || isEntered && !isThere) {
            lobby.save(wanted);
        }
        if (!hasNames) {
            drawBack();
            return;
        }
        if (IkGui.beginChild("##names", scaled(PAGE_WIDTH), scaled(LIST_HEIGHT / 2))) {
            for (Lobby.Row row : lobby.getSaves()) {
                if (isNamed(row)
                        && IkGui.selectable(
                                GameStrings.format("SAVES_OF", row.title(), row.time())
                                        + "##"
                                        + row.save().name())) {
                    saveName.set(row.save().name());
                }
            }
        }
        IkGui.endChild();
        drawBack();
    }

    private static boolean isNamed(@NonNull Lobby.Row row) {
        return row.save().kind() == SaveFolder.Kind.NAMED;
    }

    private void drawOthers() {
        title("OTHERS_TITLE");
        if (!(lobby.getGame() instanceof LocalGame local)) {
            wrapped(GameStrings.format("OTHERS_GUEST"));
            drawBack();
            return;
        }
        final Hosting hosting = local.getHosting();
        if (hosting == null) {
            drawHostFields();
            if (button("OTHERS_OPEN")) {
                keep();
                lobby.letJoin(name.get(), password.get(), port.get());
            }
            drawBack();
            return;
        }
        if (addresses.isEmpty()) {
            addresses = findAddresses(local.port());
        }
        IkGui.textUnformatted(GameStrings.format("OTHERS_AT"));
        addresses.forEach(IkGui::bulletText);
        wrapped(
                GameStrings.format(
                        hosting.password() == null ? "OTHERS_UNLOCKED" : "OTHERS_LOCKED"));
        faint(GameStrings.format("OTHERS_FAR", String.valueOf(local.port())));
        IkGui.separator();
        final List<String> guests = local.guests();
        if (guests.isEmpty()) {
            IkGui.textUnformatted(GameStrings.format("OTHERS_NONE"));
        }
        for (String guest : guests) {
            IkGui.pushID(guest);
            IkGui.textUnformatted(guest);
            IkGui.sameLine((int) scaled(PAGE_WIDTH - LINE_BUTTONS));
            if (smallButton("OTHERS_SEND")) {
                local.sendAway(guest);
            }
            IkGui.popID();
        }
        IkGui.spacing();
        if (button("OTHERS_SHUT")) {
            lobby.shut();
        }
        drawBack();
    }

    /** What to tell a friend in the same network. */
    private static List<String> findAddresses(int port) {
        final String ending = port == RpgNetwork.DEFAULT_PORT ? "" : ":" + port;
        try {
            final List<String> out =
                    Collections.list(NetworkInterface.getNetworkInterfaces()).stream()
                            .flatMap(NetworkInterface::inetAddresses)
                            .filter(Inet4Address.class::isInstance)
                            .filter(InetAddress::isSiteLocalAddress)
                            .map(found -> found.getHostAddress() + ending)
                            .toList();
            if (!out.isEmpty()) {
                return out;
            }
        } catch (SocketException e) {
            // This computer is all there is
        }
        return List.of(InetAddress.getLoopbackAddress().getHostAddress() + ending);
    }
}
