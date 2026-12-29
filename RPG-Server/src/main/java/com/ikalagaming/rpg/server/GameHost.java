package com.ikalagaming.rpg.server;

import com.ikalagaming.networking.MessageHandler;
import com.ikalagaming.networking.auth.HostIdentity;
import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.PlayerProof;
import com.ikalagaming.networking.auth.ServerSignIn;
import com.ikalagaming.networking.auth.SignInException;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpConnection;
import com.ikalagaming.networking.udp.UdpServer;
import com.ikalagaming.rpg.network.JoinPassword;
import com.ikalagaming.rpg.network.NetCodec;
import com.ikalagaming.rpg.network.NetMessage;
import com.ikalagaming.rpg.network.PackPrint;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.network.RpgNetwork;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * Opens a running game to players on other computers, until it is closed. The game itself doesn't
 * notice a difference between them and those in this process.
 *
 * <p>Whoever can reach the port can join, unless there is a password. They are known by their key,
 * and get a character the first time. Until someone may join, they aren't told what is played.
 */
@Slf4j
public final class GameHost implements AutoCloseable {

    /** The game. */
    private final Game game;

    /** The game's thread. */
    private final GameLoop loop;

    /** Who this is, to players. */
    private final HostIdentity identity;

    /** What everyone who joins has to know, or null to let anyone in. */
    private final JoinPassword password;

    /** The packs of the game. */
    private final List<PackPrint> packs;

    /** The socket. */
    private final UdpServer<NetMessage> server;

    /** The guests who are in the game, by player. Only for the game's thread. */
    private final Map<String, Guest> guests = new HashMap<>();

    /**
     * Open a game.
     *
     * @param game The game.
     * @param loop What runs it. It has to be closed after this.
     * @param identity Who this is. Players' keys depend on it, so with another one nobody is known.
     * @param password What everyone has to know to join, or null to let anyone in.
     * @param address Where to listen.
     * @param settings How fast each connection may go.
     * @param dropShare The share of packets to lose, for testing. Usually 0.
     * @throws IOException If the packs can't be read.
     * @throws IllegalStateException If it can't listen there, as when something else does.
     */
    public GameHost(
            @NonNull Game game,
            @NonNull GameLoop loop,
            @NonNull HostIdentity identity,
            String password,
            @NonNull InetSocketAddress address,
            @NonNull PacketEndpoint.Settings settings,
            double dropShare)
            throws IOException {
        this.game = game;
        this.loop = loop;
        this.identity = identity;
        this.password =
                password == null
                        ? null
                        : new JoinPassword(
                                password,
                                Base64.getEncoder().encodeToString(identity.getServerId()));
        packs = PackPrint.of(game.getState().getPacks().packs());
        server =
                new UdpServer<>(
                        address, NetCodec::new, Guest::new, GameHost::left, settings, dropShare);
    }

    /**
     * The port it listens on.
     *
     * @return The port.
     */
    public int getPort() {
        return server.getPort();
    }

    /** Send everyone away, and stop listening. */
    @Override
    public void close() {
        server.close();
    }

    /**
     * Someone's connection ended.
     *
     * @param connection The connection.
     */
    private static void left(@NonNull UdpConnection<NetMessage> connection) {
        // Its handler is whoever is at the other end
        if (connection.getLocal() instanceof GameHost.Guest guest) {
            guest.leave();
        }
    }

    /** Someone at the other end of a connection, who isn't in the game before signing in. */
    @RequiredArgsConstructor
    private final class Guest implements MessageHandler<NetMessage> {

        /** The way to them. */
        private final UdpConnection<NetMessage> connection;

        /** Checks who they are, or null before they say hello. Only for the network thread. */
        private ServerSignIn signIn;

        /** What they greeted this with. Only for the network thread. */
        private String greeting;

        /** What this answered. Only for the network thread. */
        private HostProof answer;

        /** Whether they tried to sign in, well or not. Only for the network thread. */
        private boolean isSignedIn;

        /** Their key, from when they may join until they do. Only for the network thread. */
        private String key;

        /** What they want to be called. Only for the network thread. */
        private String wanted;

        /** The player's ID, or null while they aren't in the game. Set on the game's thread. */
        private volatile String player;

        @Override
        public void process(@NonNull NetMessage message) {
            switch (message) {
                case NetMessage.Hello(int protocol, String nonce) -> greet(protocol, nonce);
                case NetMessage.SignIn(PlayerProof proof, String known) -> signIn(proof, known);
                case NetMessage.Enter(String as) -> enter(as);
                case NetMessage.Play(byte[] bytes) -> {
                    final String sender = player;
                    if (sender != null) {
                        game.receive(sender, bytes);
                    }
                }
                case NetMessage.Host host -> log.debug("A guest claims to be a host");
                case NetMessage.Packs theirs -> log.debug("A guest claims to be a host");
                case NetMessage.Goodbye goodbye -> connection.disconnect();
            }
        }

        private void greet(int protocol, @NonNull String nonce) {
            if (signIn != null) {
                return;
            }
            if (protocol != RpgNetwork.PROTOCOL) {
                refuse(Parting.OTHER_GAME_VERSION);
                return;
            }
            try {
                signIn = new ServerSignIn(RpgNetwork.GAME, identity, nonce);
            } catch (SignInException e) {
                refuse(Parting.PLAYER_UNPROVEN);
                return;
            }
            greeting = nonce;
            answer = signIn.proof();
            connection.send(new NetMessage.Host(answer));
        }

        private void signIn(@NonNull PlayerProof proof, String known) {
            if (signIn == null || isSignedIn) {
                return;
            }
            isSignedIn = true;
            final String proven;
            try {
                proven = Base64.getEncoder().encodeToString(signIn.verify(proof));
            } catch (SignInException e) {
                refuse(Parting.PLAYER_UNPROVEN);
                return;
            }
            if (password != null && known == null) {
                refuse(Parting.PASSWORD_NEEDED);
                return;
            }
            if (password != null
                    && !password.isProven(known, greeting, answer, proof.publicKey())) {
                refuse(Parting.PASSWORD_WRONG);
                return;
            }
            key = proven;
            wanted = proof.username();
            connection.send(new NetMessage.Packs(packs));
        }

        private void enter(String as) {
            if (key == null) {
                return;
            }
            final String theirs = key;
            final String name = wanted;
            key = null;
            inGame(
                    () -> {
                        try {
                            admit(theirs, name, as);
                        } catch (RuntimeException e) {
                            log.error("{} can't be let in", connection.getRemote(), e);
                            refuse(Parting.HOST_FAILED);
                        }
                    });
        }

        /**
         * Let someone into the game who proved who they are, if they can be.
         *
         * @param key Their key.
         * @param wanted What they want to be called, which only counts the first time.
         * @param as The blueprint of whom they want to play, or null. It only counts if they have
         *     no character.
         */
        private void admit(@NonNull String key, @NonNull String wanted, String as) {
            if (connection.isClosed()) {
                return;
            }
            final String known = game.playerWith(key).orElse(null);
            final String name = known == null ? RpgNetwork.name(wanted).orElse(null) : known;
            if (name == null) {
                refuse(Parting.NAME_BAD);
                return;
            }
            if (known == null && game.isTaken(name)) {
                refuse(Parting.NAME_TAKEN);
                return;
            }
            if (!game.hasCharacter(name)) {
                final String blueprint = as == null ? game.nextCharacter().orElse(null) : as;
                if (blueprint == null || !game.getState().getPacks().canBePlayed(blueprint)) {
                    refuse(Parting.CHARACTER_BAD);
                    return;
                }
                try {
                    game.enter(blueprint, name);
                } catch (IllegalStateException e) {
                    log.info("There is no room for {}", name, e);
                    refuse(Parting.NO_ROOM);
                    return;
                }
            }
            if (known == null) {
                game.register(name, key);
            }
            // Someone whose connection broke can be back before this end notices
            final Guest before = guests.put(name, this);
            if (before != null) {
                before.player = null;
                before.refuse(Parting.JOINED_AGAIN);
            }
            player = name;
            game.join(name, bytes -> connection.send(new NetMessage.Play(bytes)));
        }

        private void refuse(@NonNull Parting why) {
            log.info("Sent {} away: {}", connection.getRemote(), why);
            connection.send(new NetMessage.Goodbye(why));
        }

        /** They are gone. */
        private void leave() {
            inGame(
                    () -> {
                        final String name = player;
                        if (name != null && guests.remove(name, this)) {
                            player = null;
                            game.leave(name);
                        }
                    });
        }

        private void inGame(@NonNull Runnable task) {
            try {
                loop.submit(
                        () -> {
                            task.run();
                            return null;
                        });
            } catch (RejectedExecutionException e) {
                log.debug("The game is over already", e);
            }
        }
    }
}
