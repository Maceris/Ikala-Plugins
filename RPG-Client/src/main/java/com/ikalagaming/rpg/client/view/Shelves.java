package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.play.Belongings;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** The lists of items in all windows, which are searched and put in order together. */
@RequiredArgsConstructor
final class Shelves {

    /** The longest text one can search for. */
    private static final int LONGEST = 60;

    private final Belongings belongings;

    private final IkString search = new IkString(LONGEST);

    /** What the windows show, as long as nothing changes. */
    private final Map<String, List<ThingId>> lists = new HashMap<>();

    private int version = -1;
    private String searched = "";
    private Belongings.Order order;

    /**
     * Forget what isn't right anymore.
     *
     * @param now What the player knows.
     */
    void refresh(@NonNull Moment now) {
        final String text = search.get();
        if (version != now.version() || !searched.equals(text) || order != belongings.getOrder()) {
            version = now.version();
            searched = text;
            order = belongings.getOrder();
            lists.clear();
        }
    }

    /**
     * A list of items in order, without what isn't searched for.
     *
     * @param key What to keep it under.
     * @param views Finds the items.
     * @return Their IDs.
     */
    List<ThingId> list(@NonNull String key, @NonNull Supplier<Collection<ThingView>> views) {
        return lists.computeIfAbsent(key, id -> belongings.list(views.get(), searched));
    }

    /**
     * Draw what to search for and the order.
     *
     * @param width How wide the text to search for is.
     */
    void draw(float width) {
        IkGui.setNextItemWidth(width);
        IkGui.inputTextWithHint("##search", ClientStrings.format("SEARCH"), search);
        IkGui.sameLine();
        if (IkGui.button(ClientStrings.format("ORDER_" + belongings.getOrder().name()))) {
            belongings.reorder();
        }
    }
}
