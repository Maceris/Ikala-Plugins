package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkBoolean;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.rpg.client.Bargain;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Where the player trades: their things on the left and those of the other on the right. They
 * either mark what to buy and sell and money does the rest, or barter with what they lay out in
 * between.
 */
@RequiredArgsConstructor
final class TradeWindow {

    /** How many items are in a row on each side, without and with something in between. */
    private static final int COLUMNS = 7;

    private static final int COLUMNS_BARTERING = 5;

    /** How many are in a row of what is laid out. */
    private static final int COLUMNS_LAID = 2;

    /** How many rows there are place for. */
    private static final int ROWS = 8;

    /** How wide and high the drawings of those who trade are. */
    private static final float DRAWING_WIDTH = 150;

    private static final float DRAWING_HEIGHT = 300;

    /** From how wide a screen on there is room for the drawings. */
    private static final float WIDE = 1500;

    /** How much of the height of the screen is for something else. */
    private static final float AROUND = 330;

    private final TextPlayer player;
    private final CharacterPages parts;
    private final Shelves shelves;
    private final ItemGrid grid;
    private final Carrying carrying;

    /** Shows everything about a thing. */
    private final Consumer<ThingId> examine;

    /** Whether things are laid out, rather than bought and sold. */
    private boolean isBartering;

    private final IkBoolean isOpen = new IkBoolean(true);

    /** What is shown, or null. */
    private Bargain shown;

    /** What the texts were made for. */
    private int version;

    private boolean wasBartering;

    /** Whose things there are to sell, in order, with their name and how much they carry. */
    private Map<ThingId, String> sellers = Map.of();

    private String title = "";
    private String ownMoney = "";
    private String otherMoney = "";

    /** What the other thinks of the character, or nothing. */
    private String attitude = "";

    private String offeredValue = "";
    private String wantedValue = "";
    private String pays = "";
    private String earns = "";
    private String result = "";

    /** Why there can't be a deal, or nothing. */
    private String obstacle = "";

    /** What each thing costs or brings, as it is written. */
    private final Map<ThingId, String> prices = new HashMap<>();

    private final int[] money = new int[1];

    private final ItemGrid.Picks picks =
            new ItemGrid.Picks() {
                @Override
                public boolean isMarked(@NonNull ThingId thing) {
                    return !isBartering
                            && (shown.offered().contains(thing) || shown.wanted().contains(thing));
                }

                @Override
                public String note(@NonNull ThingId thing) {
                    return prices.computeIfAbsent(thing, TradeWindow.this::price);
                }

                @Override
                public void pick(@NonNull ThingId thing) {
                    player.layOut(shown.who(), thing);
                }

                @Override
                public void use(@NonNull ThingId thing) {
                    if (isBartering) {
                        pick(thing);
                    } else {
                        player.dealIn(shown.who(), thing);
                    }
                }

                @Override
                public void menu(@NonNull ThingId thing) {
                    examine.accept(thing);
                }
            };

    private String price(@NonNull ThingId thing) {
        final Integer cost = shown.wares().get(thing);
        return cost == null
                ? ClientStrings.format(
                        "TRADE_BRINGS", player.coins(shown.goods().getOrDefault(thing, 0)))
                : ClientStrings.format("TRADE_COSTS", player.coins(cost));
    }

    /**
     * Stop trading.
     *
     * @return Whether anyone did.
     */
    boolean close() {
        if (shown == null) {
            return false;
        }
        player.stop(shown.who());
        return true;
    }

    /**
     * Draw it if anyone trades.
     *
     * @param now What the player knows.
     * @param screen Where.
     */
    void draw(@NonNull Moment now, @NonNull Viewport screen) {
        final Bargain bargain = now.bargain();
        if (bargain == null) {
            shown = null;
            return;
        }
        if (shown == null || !shown.who().equals(bargain.who())) {
            isOpen.set(true);
        }
        if (bargain != shown || version != now.version() || wasBartering != isBartering) {
            shown = bargain;
            version = now.version();
            wasBartering = isBartering;
            write(now);
        }
        final float height =
                Math.clamp(
                        screen.size.y - AROUND,
                        3 * ItemGrid.HIGH,
                        Math.max(3 * ItemGrid.HIGH, ROWS * ItemGrid.HIGH));
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x / 2,
                screen.position.y + screen.size.y / 2 - ItemGrid.SLOT / 2,
                Condition.ALWAYS,
                0.5f,
                0.5f);
        if (IkGui.begin(title, isOpen, Panels.WINDOW)) {
            carrying.cover();
            drawTop();
            final boolean isWide = screen.size.x >= WIDE;
            if (isWide) {
                drawSomeone(now, shown.who(), ownMoney, "", height);
                IkGui.sameLine();
            }
            final int columns = isBartering ? COLUMNS_BARTERING : COLUMNS;
            drawOwn(now, columns, height, isWide);
            IkGui.sameLine();
            if (isBartering) {
                drawLaid(now, true, height);
                IkGui.sameLine();
                drawLaid(now, false, height);
                IkGui.sameLine();
            }
            drawWares(now, columns, height, isWide);
            if (isWide) {
                IkGui.sameLine();
                drawSomeone(now, shown.with(), otherMoney, attitude, height);
            }
            drawBottom();
        }
        IkGui.end();
        if (!isOpen.get()) {
            close();
        }
    }

    /** Write down what doesn't change with every frame. */
    private void write(@NonNull Moment now) {
        prices.clear();
        final Bargain deal = isBartering ? shown : shown.settled();
        final String who = player.title(shown.who());
        title = ClientStrings.format("TRADE_TITLE", player.title(shown.with())) + "###trade";
        sellers = new LinkedHashMap<>();
        sellers.put(shown.who(), sellerName(now, shown.who()));
        for (ThingId thing : shown.goods().keySet()) {
            now.world()
                    .carrier(thing)
                    .ifPresent(
                            seller -> sellers.computeIfAbsent(seller, one -> sellerName(now, one)));
        }
        ownMoney = player.money(shown.who());
        otherMoney = player.coins(shown.money());
        attitude =
                shown.attitude() == null
                        ? ""
                        : ClientStrings.format("TRADE_ATTITUDE", player.attitude(shown.attitude()));
        offeredValue =
                ClientStrings.format(
                        "TRADE_OFFER", player.coins(shown.offeredValue() + shown.pays()));
        wantedValue =
                ClientStrings.format(
                        "TRADE_WANT", player.coins(shown.wantedValue() + shown.earns()));
        pays = player.coins(shown.pays());
        earns = player.coins(shown.earns());
        obstacle = player.obstacle(deal);
        if (deal.isEmpty()) {
            result = ClientStrings.format(isBartering ? "TRADE_HOW_BARTER" : "TRADE_HOW");
        } else if (deal.pays() > 0) {
            result = ClientStrings.format("TRADE_PAYS", who, player.coins(deal.pays()));
        } else if (deal.earns() > 0) {
            result = ClientStrings.format("TRADE_EARNS", who, player.coins(deal.earns()));
        } else {
            result = ClientStrings.format("TRADE_EVEN");
        }
    }

    private String sellerName(@NonNull Moment now, @NonNull ThingId seller) {
        final KnownWorld.Load load = now.world().load(seller);
        return load.most() > 0
                ? ClientStrings.format(
                        "TRADE_SELLER",
                        player.title(seller),
                        CharacterPages.kilograms(load.now()),
                        CharacterPages.kilograms(load.most()))
                : player.title(seller);
    }

    private void drawTop() {
        if (IkGui.radioButton(ClientStrings.format("TRADE_TRADE"), !isBartering)) {
            isBartering = false;
        }
        IkGui.sameLine();
        if (IkGui.radioButton(ClientStrings.format("TRADE_BARTER"), isBartering)) {
            isBartering = true;
        }
        IkGui.sameLine();
        shelves.draw(Panels.BAR);
    }

    private void drawSomeone(
            @NonNull Moment now,
            @NonNull ThingId who,
            @NonNull String purse,
            @NonNull String note,
            float height) {
        if (IkGui.beginChild("##of " + who, DRAWING_WIDTH, height, ChildFlags.NONE)) {
            IkGui.pushTextWrapPos(DRAWING_WIDTH);
            IkGui.textUnformatted(player.title(who));
            IkGui.textColored(Tints.ASKING, purse);
            if (!note.isEmpty()) {
                IkGui.textColored(Tints.FAINT, note);
            }
            IkGui.popTextWrapPos();
            final ThingView view = now.known().things().get(who);
            if (view != null) {
                parts.drawing(view, DRAWING_WIDTH, Math.min(DRAWING_HEIGHT, height / 2));
            }
        }
        IkGui.endChild();
    }

    private void drawOwn(@NonNull Moment now, int columns, float height, boolean isWide) {
        if (IkGui.beginChild(
                "##own",
                ItemGrid.width(columns) + CharacterPages.SCROLL,
                height,
                ChildFlags.NONE)) {
            if (!isWide) {
                IkGui.textColored(Tints.ASKING, ownMoney);
            }
            for (Map.Entry<ThingId, String> one : sellers.entrySet()) {
                final ThingId seller = one.getKey();
                IkGui.pushID(seller.toString());
                IkGui.textColored(Tints.FAINT, one.getValue());
                final List<ThingId> things =
                        shelves.list(
                                "sell " + isBartering + seller,
                                () ->
                                        views(now, shown.goods().keySet(), shown.offered()).stream()
                                                .filter(
                                                        view ->
                                                                now.world()
                                                                        .carrier(view.id())
                                                                        .filter(seller::equals)
                                                                        .isPresent())
                                                .toList());
                grid.pick(things, columns, 0, picks);
                IkGui.popID();
            }
            if (shown.goods().isEmpty()) {
                IkGui.textColored(Tints.FAINT, ClientStrings.format("TRADE_NOTHING"));
            }
        }
        IkGui.endChild();
    }

    private void drawWares(@NonNull Moment now, int columns, float height, boolean isWide) {
        if (IkGui.beginChild(
                "##wares",
                ItemGrid.width(columns) + CharacterPages.SCROLL,
                height,
                ChildFlags.NONE)) {
            if (!isWide) {
                IkGui.textColored(Tints.ASKING, otherMoney);
                if (!attitude.isEmpty()) {
                    IkGui.textColored(Tints.FAINT, attitude);
                }
            }
            IkGui.textColored(Tints.FAINT, player.title(shown.with()));
            final List<ThingId> things =
                    shelves.list(
                            "buy " + isBartering,
                            () -> views(now, shown.wares().keySet(), shown.wanted()));
            grid.pick(things, columns, 0, picks);
        }
        IkGui.endChild();
    }

    /** What isn't laid out in between. */
    private List<ThingView> views(
            @NonNull Moment now,
            @NonNull Collection<ThingId> things,
            @NonNull List<ThingId> laidOut) {
        final List<ThingView> out = new ArrayList<>();
        for (ThingId thing : things) {
            final ThingView view = now.known().things().get(thing);
            if (view != null && !(isBartering && laidOut.contains(thing))) {
                out.add(view);
            }
        }
        return out;
    }

    /** Draw what one side puts on the table, with the money. */
    private void drawLaid(@NonNull Moment now, boolean isOwn, float height) {
        final float width = ItemGrid.width(COLUMNS_LAID);
        if (IkGui.beginChild(
                isOwn ? "##offered" : "##wanted",
                width + CharacterPages.SCROLL,
                height,
                ChildFlags.NONE)) {
            IkGui.textUnformatted(isOwn ? offeredValue : wantedValue);
            final int most = isOwn ? now.member(shown.who()).money() : shown.money();
            money[0] = isOwn ? shown.pays() : shown.earns();
            IkGui.setNextItemWidth(width);
            if (IkGui.sliderInt("##money", money, 0, Math.max(1, most), "")) {
                final int amount = Math.clamp(money[0], 0, most);
                player.layOutMoney(
                        shown.who(), isOwn ? amount : shown.pays(), isOwn ? shown.earns() : amount);
            }
            IkGui.textColored(Tints.ASKING, isOwn ? pays : earns);
            final List<ThingId> things =
                    (isOwn ? shown.offered() : shown.wanted())
                            .stream().filter(now.known().things()::containsKey).toList();
            final int places = COLUMNS_LAID * (ROWS / 2);
            grid.pick(things, COLUMNS_LAID, Math.max(0, places - things.size()), picks);
        }
        IkGui.endChild();
    }

    private void drawBottom() {
        IkGui.separator();
        final boolean isWrong = !obstacle.isEmpty() && !shown.isEmpty();
        IkGui.textColored(isWrong ? Tints.BAD : Tints.PLAIN, isWrong ? obstacle : result);
        if (isBartering) {
            if (IkGui.button(ClientStrings.format("TRADE_BALANCE"))) {
                player.balance(shown.who());
            }
            IkGui.sameLine();
        }
        IkGui.beginDisabled(!obstacle.isEmpty());
        if (IkGui.button(
                ClientStrings.format(isBartering ? "TRADE_BARTER" : "TRADE_TRADE") + "##do")) {
            player.deal(shown.who(), !isBartering);
        }
        IkGui.endDisabled();
    }
}
