package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.networking.MessageHandler;

import lombok.NonNull;

/**
 * Handles server and shared events. Specifies all the events that would need to be sent by a
 * server, or handled by a client.
 */
public interface ClientBoundRequestHandler extends MessageHandler<Request> {
    void handle(@NonNull UpdateTagRegistry request);

    /**
     * The server accepted the join.
     *
     * @param request The request.
     */
    void handle(@NonNull Joined request);

    /**
     * A chunk arrived.
     *
     * @param request The request.
     */
    void handle(@NonNull ChunkData request);

    /**
     * A chunk can be dropped.
     *
     * @param request The request.
     */
    void handle(@NonNull ChunkUnload request);

    /**
     * The world's clock.
     *
     * @param request The request.
     */
    void handle(@NonNull TimeUpdate request);

    /**
     * The player's state after a command frame.
     *
     * @param request The request.
     */
    void handle(@NonNull PlayerState request);

    /**
     * The server proves who it is.
     *
     * @param request The request.
     */
    void handle(@NonNull ServerHello request);

    /**
     * The server ends the session.
     *
     * @param request The request.
     */
    void handle(@NonNull Disconnect request);

    /**
     * A line of chat.
     *
     * @param request The request.
     */
    void handle(@NonNull ChatMessage request);

    /**
     * Blocks changed in one command frame.
     *
     * @param request The request.
     */
    void handle(@NonNull BlockChanges request);

    /**
     * How a player looks.
     *
     * @param request The request.
     */
    void handle(@NonNull PlayerLook request);

    /**
     * Lines to draw for debugging.
     *
     * @param request The request.
     */
    void handle(@NonNull DebugLines request);

    /**
     * Changes to the player's inventory and hotbars.
     *
     * @param request The request.
     */
    void handle(@NonNull InventoryUpdate request);

    /**
     * The player's block actions have been answered up to a frame.
     *
     * @param request The request.
     */
    void handle(@NonNull BlockActionsAnswered request);

    /**
     * Handle item entities appearing, moving and going.
     *
     * @param request The request to handle.
     */
    void handle(@NonNull ItemUpdates request);

    /**
     * Handle creatures appearing, moving and going.
     *
     * @param request The request to handle.
     */
    void handle(@NonNull CreatureUpdates request);

    /**
     * Handle the world's weather.
     *
     * @param request The request to handle.
     */
    void handle(@NonNull WeatherUpdate request);

    /**
     * Handle a chunk's snow changing.
     *
     * @param request The request to handle.
     */
    void handle(@NonNull SnowLevels request);
}
