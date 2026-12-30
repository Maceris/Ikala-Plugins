package com.ikalagaming.rpg.client;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.networking.auth.ClientSignIn;
import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.networking.auth.PlayerProof;
import com.ikalagaming.networking.auth.SignInException;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpClient;
import com.ikalagaming.networking.udp.UdpConnection;
import com.ikalagaming.networking.udp.UdpServer;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.JoinPassword;
import com.ikalagaming.rpg.network.NetCodec;
import com.ikalagaming.rpg.network.NetMessage;
import com.ikalagaming.rpg.network.PackPrint;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.network.RpgNetwork;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * A game on another computer. First {@link #connect}, then load the same {@link #getPacks packs},
 * then {@link #enter}.
 */
@Slf4j
public final class RemoteGame implements AutoCloseable {

    /** The folder with the player's secret, in the game's Home. */
    private static final String IDENTITY_FOLDER = "identity";

    /** The file with the player's secret, which their key for every host comes from. */
    private static final String IDENTITY_FILE = "identity.key";

    /** Completes with who the host is, or with a {@link PartingException}. */
    private final CompletableFuture<NetMessage.Host> host = new CompletableFuture<>();

    /** Completes with what is played there, or with a {@link PartingException}. */
    private final CompletableFuture<NetMessage.Packs> packs = new CompletableFuture<>();

    /** Completes when the player is no longer connected. */
    private final CompletableFuture<Parting> ended = new CompletableFuture<>();

    /** The way to the host. */
    private UdpConnection<NetMessage> connection;

    /** Told what the host says, or null before the player enters. */
    private volatile Consumer<ToClient> ears;

    private RemoteGame() {}

    /**
     * Connect to a game, make sure of who hosts it, and sign in. Nobody there notices the player
     * yet.
     *
     * @param address Where it is.
     * @param signIn Who the player is.
     * @param password What the host asks of everyone who joins, or null without one. It isn't sent,
     *     only proof of knowing it. Making that takes a moment.
     * @param settings How fast the connection may go, and how long to wait for each answer.
     * @param dropShare The share of packets to lose, for testing. Usually 0.
     * @return The game.
     * @throws PartingException If it can't be joined.
     * @throws InterruptedException If something wants this to stop.
     */
    public static RemoteGame connect(
            @NonNull InetSocketAddress address,
            @NonNull ClientSignIn signIn,
            String password,
            @NonNull PacketEndpoint.Settings settings,
            double dropShare)
            throws PartingException, InterruptedException {
        final RemoteGame out = new RemoteGame();
        try {
            out.connection =
                    UdpClient.connect(
                                    address,
                                    new NetCodec(),
                                    out::process,
                                    closed -> out.end(Parting.LOST),
                                    settings,
                                    dropShare)
                            .get();
        } catch (ExecutionException e) {
            throw new PartingException(Parting.NO_ANSWER, e.getCause());
        }
        try {
            final String greeting = signIn.nonce();
            out.connection.send(new NetMessage.Hello(RpgNetwork.PROTOCOL, greeting));
            final HostProof answer =
                    out.host.get(settings.connectTimeoutMillis(), TimeUnit.MILLISECONDS).proof();
            final PlayerProof proof = signIn.answer(answer);
            final String known =
                    password == null
                            ? null
                            : new JoinPassword(password, answer.serverId())
                                    .proof(greeting, answer, proof.publicKey());
            out.connection.send(new NetMessage.SignIn(proof, known));
            out.packs.get(settings.connectTimeoutMillis(), TimeUnit.MILLISECONDS);
            return out;
        } catch (ExecutionException e) {
            out.close();
            throw new PartingException(out.ended.getNow(Parting.LOST), e.getCause());
        } catch (TimeoutException e) {
            out.close();
            throw new PartingException(Parting.NO_ANSWER, e);
        } catch (SignInException e) {
            out.close();
            throw new PartingException(
                    e.getReason() == SignInException.Reason.HOST_KEY_CHANGED
                            ? Parting.HOST_KEY_CHANGED
                            : Parting.HOST_UNPROVEN,
                    e);
        } catch (InterruptedException e) {
            out.close();
            throw e;
        }
    }

    /**
     * Find a game on another computer and sign in with the key in this computer's Home.
     *
     * @param address Where it is, with a port or without one.
     * @param name What the others call the player, which has to be {@link RpgNetwork#name good}.
     * @param password What the host asks of everyone who joins, or null without one.
     * @return The game.
     * @throws IllegalArgumentException If the address makes no sense.
     * @throws UnknownHostException If there is no such computer, with its name as the message.
     * @throws IOException If the player's key can't be read.
     * @throws PartingException If it can't be joined.
     * @throws InterruptedException If something wants this to stop.
     */
    public static RemoteGame connect(@NonNull String address, @NonNull String name, String password)
            throws IOException, PartingException, InterruptedException {
        final InetSocketAddress found = RpgNetwork.address(address);
        if (found.isUnresolved()) {
            throw new UnknownHostException(found.getHostString());
        }
        final Path home = AppPaths.home();
        return connect(
                found,
                new ClientSignIn(
                        RpgNetwork.GAME,
                        Identity.loadOrCreate(
                                RpgNetwork.GAME,
                                home.resolve(IDENTITY_FOLDER).resolve(IDENTITY_FILE)),
                        new KnownHosts(home.resolve(KnownHosts.FILE)),
                        name),
                password,
                PacketEndpoint.Settings.DEFAULT,
                UdpServer.packetLossFromProperties());
    }

    /**
     * The packs that are played there. The player needs the same ones, see {@link PackPrint#find}.
     *
     * @return The packs, in the order they load.
     */
    public List<PackPrint> getPacks() {
        return packs.join().packs();
    }

    /**
     * Join the game. Whether that worked shows in what is heard: a welcome, or that it {@link
     * #getEnded ended}.
     *
     * @param as The blueprint of whom to play if the player has no character there yet, or null to
     *     leave that to the campaign.
     * @param hear Told whatever the host says, on the network's thread.
     */
    public void enter(String as, @NonNull Consumer<ToClient> hear) {
        ears = hear;
        connection.send(new NetMessage.Enter(as));
    }

    /**
     * Ask the host for something.
     *
     * @param message What.
     */
    public void send(@NonNull ToServer message) {
        connection.send(new NetMessage.Play(RecordTrees.toBytes(ToServer.class, message)));
    }

    /**
     * When the player is no longer connected, for whatever reason, and that includes closing this.
     *
     * @return Completes with why, on the network's thread.
     */
    public CompletionStage<Parting> getEnded() {
        return ended.minimalCompletionStage();
    }

    /** Leave the game. */
    @Override
    public void close() {
        connection.disconnect();
    }

    private void process(@NonNull NetMessage message) {
        switch (message) {
            case NetMessage.Host answer -> host.complete(answer);
            case NetMessage.Packs played -> packs.complete(played);
            case NetMessage.Goodbye(Parting why) -> {
                end(why);
                connection.disconnect();
            }
            case NetMessage.Play(byte[] bytes) -> hear(bytes);
            case NetMessage.Hello hello -> log.debug("The host greets like a guest");
            case NetMessage.SignIn signIn -> log.debug("The host wants to sign in");
            case NetMessage.Enter enter -> log.debug("The host wants to enter");
        }
    }

    private void hear(byte @NonNull [] bytes) {
        final Consumer<ToClient> to = ears;
        if (to == null) {
            return;
        }
        final ToClient message;
        try {
            message = RecordTrees.fromBytes(ToClient.class, bytes);
        } catch (IllegalArgumentException e) {
            log.warn("The host said something this can't read", e);
            end(Parting.OTHER_GAME_VERSION);
            connection.disconnect();
            return;
        }
        to.accept(message);
    }

    /**
     * It is over. Only the first reason counts.
     *
     * @param why Why.
     */
    private void end(@NonNull Parting why) {
        ended.complete(why);
        host.completeExceptionally(new PartingException(why, null));
        packs.completeExceptionally(new PartingException(why, null));
    }
}
