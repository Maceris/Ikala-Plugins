package com.ikalagaming.factory.auth;

import com.ikalagaming.networking.auth.GameName;

/** What sets this game's keys apart. See the Accounts and Identity design doc. */
public final class LotomationKeys {

    /** The name in this game's keys, key files and signatures. Changing it loses every account. */
    public static final GameName GAME = new GameName("lotomation");

    private LotomationKeys() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
