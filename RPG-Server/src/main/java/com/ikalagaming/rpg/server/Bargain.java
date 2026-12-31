package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * That a character trades with someone. It isn't saved: whoever still has the order to trade begins
 * again.
 *
 * @param with Whom.
 * @param deal What the player wants to swap with the next step of time, or null.
 */
record Bargain(@NonNull ThingId with, ToServer.Deal deal) {}
