package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.ikalagaming.networking.auth.ClientSignIn;
import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.networking.auth.PlayerProof;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpClient;
import com.ikalagaming.networking.udp.UdpConnection;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.JoinPassword;
import com.ikalagaming.rpg.network.NetCodec;
import com.ikalagaming.rpg.network.NetMessage;
import com.ikalagaming.rpg.network.RpgNetwork;

import lombok.NonNull;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A player on another computer, who can also behave badly. */
final class TestGuest implements AutoCloseable {

    /** The longest anything may take, in seconds. */
    private static final int PATIENCE = 20;

    /** What arrived and wasn't looked at yet. */
    private final BlockingQueue<NetMessage> arrived = new LinkedBlockingQueue<>();

    /** Completes when the connection ends. */
    final CompletableFuture<Void> ended = new CompletableFuture<>();

    /** Whether the host said which packs it plays, in what was looked at. */
    boolean knowsPacks;

    private final ClientSignIn signIn;
    private HostProof host;
    private final UdpConnection<NetMessage> connection;

    /**
     * Connect, without a word.
     *
     * @param port The port of the game, on this computer.
     * @param secret Any number. It stands for whose computer it is.
     * @param name What the player wants to be called.
     * @param folder Where to remember the host's key.
     * @param dropShare The share of packets to lose.
     */
    TestGuest(int port, int secret, @NonNull String name, @NonNull Path folder, double dropShare)
            throws Exception {
        final byte[] bytes = new byte[Identity.SECRET_BYTES];
        bytes[0] = (byte) secret;
        signIn =
                new ClientSignIn(
                        RpgNetwork.GAME,
                        new Identity(RpgNetwork.GAME, bytes),
                        new KnownHosts(folder.resolve(secret + ".kvt")),
                        name);
        connection =
                UdpClient.connect(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                                new NetCodec(),
                                arrived::add,
                                closed -> ended.complete(null),
                                PacketEndpoint.Settings.DEFAULT.withDropSeed(secret),
                                dropShare)
                        .get(PATIENCE, TimeUnit.SECONDS);
    }

    void send(@NonNull NetMessage message) {
        connection.send(message);
    }

    void ask(@NonNull ToServer message) {
        send(new NetMessage.Play(RecordTrees.toBytes(ToServer.class, message)));
    }

    /** Say hello, and prove who the player is once the host answers. */
    PlayerProof greet() throws Exception {
        send(new NetMessage.Hello(RpgNetwork.PROTOCOL, signIn.nonce()));
        host = next(NetMessage.Host.class).proof();
        return signIn.answer(host);
    }

    /** Join the way one should, playing someone. */
    ToClient.Welcome join(String as) throws Exception {
        return enter(greet(), as, null);
    }

    /** The rest of that, for someone who was greeted. */
    ToClient.Welcome enter(@NonNull PlayerProof proof, String as, String password)
            throws Exception {
        send(new NetMessage.SignIn(proof, password));
        next(NetMessage.Packs.class);
        send(new NetMessage.Enter(as));
        return hear(ToClient.Welcome.class);
    }

    /** Proof of knowing a password, for this connection. */
    String knows(@NonNull String password, @NonNull PlayerProof proof) {
        return new JoinPassword(password, host.serverId())
                .proof(signIn.nonce(), host, proof.publicKey());
    }

    /** The next message of a kind, leaving out all others. */
    <T extends NetMessage> T next(@NonNull Class<T> type) throws InterruptedException {
        while (true) {
            final NetMessage message = arrived.poll(PATIENCE, TimeUnit.SECONDS);
            assertNotNull(message, () -> "No " + type.getSimpleName() + " came");
            knowsPacks |= message instanceof NetMessage.Packs;
            if (type.isInstance(message)) {
                return type.cast(message);
            }
        }
    }

    /** The next thing of a kind that the game says, leaving out all others. */
    <T extends ToClient> T hear(@NonNull Class<T> type) throws InterruptedException {
        while (true) {
            final ToClient message =
                    RecordTrees.fromBytes(ToClient.class, next(NetMessage.Play.class).message());
            if (type.isInstance(message)) {
                return type.cast(message);
            }
        }
    }

    @Override
    public void close() {
        connection.disconnect();
    }
}
