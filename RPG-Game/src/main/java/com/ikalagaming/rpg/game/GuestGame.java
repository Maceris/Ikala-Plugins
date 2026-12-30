package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.PartingException;
import com.ikalagaming.rpg.client.RemoteGame;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.PackPrint;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;

import lombok.NonNull;

import java.io.IOException;
import java.util.function.Consumer;

/** A game on another computer. */
final class GuestGame implements OpenGame {

    private final RemoteGame remote;
    private final LoadedPacks packs;
    private final String address;

    private GuestGame(
            @NonNull RemoteGame remote, @NonNull LoadedPacks packs, @NonNull String address) {
        this.remote = remote;
        this.packs = packs;
        this.address = address;
    }

    /**
     * Sign in to one, without entering it yet.
     *
     * @param address Where it is.
     * @param name What others call the player.
     * @param password What the host asks for, or null.
     * @param library The packs there are here.
     * @return The game.
     * @throws IOException If there is no such computer, or a file can't be read.
     * @throws PackException If this computer's packs aren't the same, or are broken.
     * @throws PartingException If it can't be joined.
     * @throws InterruptedException If the player changed their mind.
     */
    static GuestGame connect(
            @NonNull String address,
            @NonNull String name,
            String password,
            @NonNull PackLibrary library)
            throws IOException, PackException, PartingException, InterruptedException {
        final RemoteGame remote = RemoteGame.connect(address, name, password);
        try {
            return new GuestGame(
                    remote, LoadedPacks.load(PackPrint.find(remote.getPacks(), library)), address);
        } catch (IOException | PackException | RuntimeException e) {
            remote.close();
            throw e;
        }
    }

    /**
     * Find out when the player is no longer in it.
     *
     * @param told Told why, on another thread, or at once if it is over already.
     */
    void onEnd(@NonNull Consumer<Parting> told) {
        remote.getEnded().thenAccept(told);
    }

    @Override
    public LoadedPacks packs() {
        return packs;
    }

    @Override
    public String id() {
        return address;
    }

    @Override
    public void enter(@NonNull Consumer<ToClient> hear) {
        remote.enter(null, hear);
    }

    @Override
    public void send(@NonNull ToServer message) {
        remote.send(message);
    }

    @Override
    public void close() {
        remote.close();
    }
}
