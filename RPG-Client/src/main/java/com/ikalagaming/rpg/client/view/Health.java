package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Info;

import lombok.NonNull;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * How well a thing is.
 *
 * @param left What is left of its health, in thousandths.
 * @param most How much there can be, or 0 if it has none.
 * @param text That as text.
 */
record Health(long left, long most, @NonNull String text) {

    /**
     * How well a thing is.
     *
     * @param packs The packs.
     * @param view The thing.
     * @return It, as far as the player knows.
     */
    static Health of(@NonNull LoadedPacks packs, @NonNull ThingView view) {
        final Info.Health health = packs.rules().info().health();
        if (health == null) {
            return new Health(0, 0, "");
        }
        final long most =
                packs.rules().number(packs.blueprint(view.blueprint()), health.pool(), Dice.MOST);
        final long left = Math.max(0, most - view.missing(health.pool()));
        return new Health(left, most, ClientStrings.format("HEALTH", whole(left), whole(most)));
    }

    private static String whole(long thousandths) {
        return BigDecimal.valueOf(thousandths, 3).setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * Draw it as a bar into the window that is open, if there is any.
     *
     * @param width How wide.
     */
    void draw(float width) {
        if (most > 0) {
            IkGui.progressBar((float) left / most, width, 0, text);
        }
    }
}
