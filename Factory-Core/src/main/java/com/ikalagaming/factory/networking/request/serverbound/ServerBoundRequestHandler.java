package com.ikalagaming.factory.networking.request.serverbound;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.networking.MessageHandler;

import lombok.NonNull;

/**
 * The receiving end of a connection, handles the client requests that are sent. The requests that
 * are handled are from the client, but this would be implemented on a server.
 */
public interface ServerBoundRequestHandler extends MessageHandler<Request> {
    /**
     * A client says hello.
     *
     * @param request The request.
     */
    void handle(@NonNull Hello request);

    /**
     * A client signs in.
     *
     * @param request The request.
     */
    void handle(@NonNull SignIn request);

    /**
     * A player says something, or runs a command.
     *
     * @param request The request.
     */
    void handle(@NonNull ChatSend request);

    /**
     * A joined player's inputs for some command frames.
     *
     * @param request The request.
     */
    void handle(@NonNull PlayerInputs request);

    /**
     * Handle a player wearing their own design.
     *
     * @param request The request.
     */
    void handle(@NonNull SetLook request);

    /**
     * Handle a player pointing a hotbar slot at an item.
     *
     * @param request The request.
     */
    void handle(@NonNull SetHotbarSlot request);

    /**
     * Handle a player taking items from, or destroying them in, the creative menu.
     *
     * @param request The request.
     */
    void handle(@NonNull CreativeItems request);
}
