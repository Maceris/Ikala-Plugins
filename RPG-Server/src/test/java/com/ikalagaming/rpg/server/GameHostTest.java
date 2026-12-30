package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.networking.auth.HostIdentity;
import com.ikalagaming.networking.auth.PlayerProof;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.NetMessage;
import com.ikalagaming.rpg.network.PackPrint;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.network.RpgNetwork;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/** Lets players from elsewhere into Ann's game, over real sockets. */
@Timeout(60)
class GameHostTest extends GameFixture {

    private static final int BEN = 1;
    private static final int CAT = 2;

    /** Why someone can't sign in. */
    private static final Set<Parting> STRANGERS =
            EnumSet.of(Parting.PLAYER_UNPROVEN, Parting.PASSWORD_NEEDED, Parting.PASSWORD_WRONG);

    private GameLoop loop;
    private GameHost host;

    /** Open the game, on a network that loses some packets. */
    private void open(double dropShare) throws Exception {
        open(dropShare, null);
    }

    private void open(double dropShare, String password) throws Exception {
        loop = new GameLoop(game);
        host =
                new GameHost(
                        game,
                        loop,
                        HostIdentity.loadOrCreate(RpgNetwork.GAME, folder.resolve("home")),
                        password,
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                        PacketEndpoint.Settings.DEFAULT.withDropSeed(7),
                        dropShare);
        loop.start(10);
    }

    @AfterEach
    void stop() {
        if (host != null) {
            host.close();
            loop.close();
        }
    }

    private TestGuest guest(int secret, String name) throws Exception {
        return new TestGuest(host.getPort(), secret, name, folder, 0);
    }

    /** Look into the game, which only its own thread may. */
    private <T> T inGame(Callable<T> task) throws Exception {
        return loop.submit(task).get(20, TimeUnit.SECONDS);
    }

    private void await(BooleanSupplier isSo) throws Exception {
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!inGame(isSo::getAsBoolean)) {
            if (System.nanoTime() > end) {
                throw new TimeoutException("It never happened");
            }
            Thread.sleep(5);
        }
    }

    /** Whether Ann was told something about another player. */
    private boolean heard(String message, String player) {
        return ann.all.stream()
                .anyMatch(
                        one ->
                                one instanceof ToClient.Told told
                                        && told.message().equals(message)
                                        && told.values()
                                                .contains(
                                                        new ToClient.Value(
                                                                MessageIds.PLAYER, player)));
    }

    private void assertRefused(Parting why, TestGuest guest, PlayerProof proof, String as)
            throws Exception {
        assertRefused(why, guest, proof, as, null);
    }

    private void assertRefused(
            Parting why, TestGuest guest, PlayerProof proof, String as, String password)
            throws Exception {
        final int before = inGame(() -> ann.situation.party().size());
        guest.send(new NetMessage.SignIn(proof, password));
        guest.send(new NetMessage.Enter(as));
        assertEquals(why, guest.next(NetMessage.Goodbye.class).why());
        // Whoever can't sign in doesn't even learn what is played
        assertEquals(!STRANGERS.contains(why), guest.knowsPacks);
        guest.ended.get(20, TimeUnit.SECONDS);
        assertEquals(before, inGame(() -> ann.situation.party().size()));
    }

    /** Joining and playing works, even if a third of all packets gets lost. */
    @Test
    void guestsPlayAlong() throws Exception {
        open(0.3);
        try (TestGuest ben = new TestGuest(host.getPort(), BEN, "ben", folder, 0.3)) {
            final ToClient.Welcome welcome = ben.join(PERSON);
            assertEquals(new ToClient.Welcome("ben", "ann"), welcome);
            final ToClient.Situation party = ben.hear(ToClient.Situation.class);
            final ThingId his =
                    party.party().stream()
                            .filter(member -> "ben".equals(member.player()))
                            .findFirst()
                            .orElseThrow()
                            .who();
            assertNotEquals(mira, his);
            final Step walk = new Step.WalkTo(TestPacks.HOUSE, at(1000, 6500).at());
            ben.ask(new ToServer.Order(his, walk, false));
            await(() -> state.whereIs(entity(his)).at().equals(at(1000, 6500).at()));
            // Mira is Ann's
            ben.ask(new ToServer.Order(mira, walk, false));
            while (!MessageIds.ORDER_NOT_YOURS.equals(ben.hear(ToClient.Told.class).message())) {
                // Something else was told first
            }
        }
        await(() -> ann.told.contains(MessageIds.PLAYER_LEFT));
        assertTrue(heard(MessageIds.PLAYER_JOINED, "ben"));
    }

    /** Guests are told which packs they need before they are in the game. */
    @Test
    void packsAreNamed() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.send(new NetMessage.SignIn(ben.greet(), null));
            assertEquals(
                    List.of("rules", "trip"),
                    ben.next(NetMessage.Packs.class).packs().stream().map(PackPrint::id).toList());
        }
        assertFalse(inGame(() -> heard(MessageIds.PLAYER_JOINED, "ben")));
    }

    /** The key says who someone is, not the name, and the save knows it too. */
    @Test
    void guestsGetTheirCharactersBack() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.join(PERSON);
        }
        await(() -> ann.told.contains(MessageIds.PLAYER_LEFT));
        final Path save = folder.resolve("one.save");
        inGame(
                () -> {
                    game.save(save);
                    return null;
                });
        stop();

        load(save);
        open(0);
        final int before = inGame(() -> ann.situation.party().size());
        try (TestGuest ben = guest(BEN, "someone else")) {
            assertEquals("ben", ben.join(PERSON).you());
            assertEquals(before, ben.hear(ToClient.Situation.class).party().size());
        }
    }

    @Test
    void someAreTurnedAway() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.join(PERSON);
            try (TestGuest cat = guest(CAT, "Ann")) {
                assertRefused(Parting.NAME_TAKEN, cat, cat.greet(), PERSON);
            }
            try (TestGuest cat = guest(CAT, "BEN")) {
                assertRefused(Parting.NAME_TAKEN, cat, cat.greet(), PERSON);
            }
            try (TestGuest cat = guest(CAT, "\u001b[2J")) {
                assertRefused(Parting.NAME_BAD, cat, cat.greet(), PERSON);
            }
            try (TestGuest cat = guest(CAT, "cat")) {
                assertRefused(Parting.CHARACTER_BAD, cat, cat.greet(), "rules:zeppelin");
            }
            try (TestGuest cat = guest(CAT, "cat")) {
                final PlayerProof proof = cat.greet();
                assertRefused(
                        Parting.PLAYER_UNPROVEN,
                        cat,
                        new PlayerProof("cat2", proof.publicKey(), proof.signature()),
                        PERSON);
            }
        }
        // None of that keeps her from joining properly
        try (TestGuest cat = guest(CAT, "cat")) {
            assertEquals("cat", cat.join(PERSON).you());
        }
    }

    @Test
    void otherVersionsAreTurnedAway() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.send(new NetMessage.Hello(RpgNetwork.PROTOCOL + 1, ""));
            assertEquals(Parting.OTHER_GAME_VERSION, ben.next(NetMessage.Goodbye.class).why());
        }
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.send(new NetMessage.Hello(RpgNetwork.PROTOCOL, "nonsense"));
            assertEquals(Parting.PLAYER_UNPROVEN, ben.next(NetMessage.Goodbye.class).why());
        }
    }

    /** Everyone needs the password, and an overheard proof of it is of no use to anyone. */
    @Test
    void passwordsKeepOthersOut() throws Exception {
        open(0, "Caf\u00e9 goose");
        final String overheard;
        try (TestGuest ben = guest(BEN, "ben")) {
            final PlayerProof proof = ben.greet();
            // The same letters, typed in another way
            overheard = ben.knows("Cafe\u0301 goose", proof);
            assertEquals("ben", ben.enter(proof, PERSON, overheard).you());
        }
        await(() -> heard(MessageIds.PLAYER_LEFT, "ben"));
        try (TestGuest cat = guest(CAT, "cat")) {
            assertRefused(Parting.PASSWORD_NEEDED, cat, cat.greet(), PERSON);
        }
        try (TestGuest cat = guest(CAT, "cat")) {
            final PlayerProof proof = cat.greet();
            final String wrong = cat.knows("caf\u00e9 goose", proof);
            assertRefused(Parting.PASSWORD_WRONG, cat, proof, PERSON, wrong);
        }
        try (TestGuest cat = guest(CAT, "cat")) {
            assertRefused(Parting.PASSWORD_WRONG, cat, cat.greet(), PERSON, overheard);
        }
        // Not even for whoever made it, and having played before isn't enough either
        try (TestGuest ben = guest(BEN, "ben")) {
            assertRefused(Parting.PASSWORD_WRONG, ben, ben.greet(), PERSON, overheard);
        }
        try (TestGuest ben = guest(BEN, "ben")) {
            assertRefused(Parting.PASSWORD_NEEDED, ben, ben.greet(), PERSON);
        }
    }

    /** Nobody can do anything before they signed in, whatever they send. */
    @Test
    void strangersCantPlay() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            final PlayerProof early = new PlayerProof("ben", "", "");
            ben.send(new NetMessage.SignIn(early, null));
            ben.send(new NetMessage.Enter(PERSON));
            ben.ask(new ToServer.Pause(true));
            ben.greet();
            ben.send(new NetMessage.Enter(PERSON));
            ben.ask(new ToServer.Pause(true));
        }
        ann.ask(new ToServer.Check(5));
        await(() -> ann.checked == 5);
        assertFalse(inGame(() -> ann.situation.paused()));
        assertFalse(inGame(() -> heard(MessageIds.PLAYER_JOINED, "ben")));
    }

    /** Someone whose connection broke can come back at once, and the old one is closed. */
    @Test
    void joiningAgainReplacesTheFirst() throws Exception {
        open(0);
        try (TestGuest first = guest(BEN, "ben");
                TestGuest second = guest(BEN, "ben")) {
            first.join(PERSON);
            second.join(null);
            assertEquals(Parting.JOINED_AGAIN, first.next(NetMessage.Goodbye.class).why());
            first.ended.get(20, TimeUnit.SECONDS);
            second.ask(new ToServer.Check(3));
            assertEquals(3, second.hear(ToClient.Checked.class).number());
            assertFalse(inGame(() -> ann.told.contains(MessageIds.PLAYER_LEFT)));
        }
        await(() -> ann.told.contains(MessageIds.PLAYER_LEFT));
    }

    /**
     * Whoever is sent away can't come back while the game is open, whatever they call themselves.
     */
    @Test
    void sendingAwayLasts() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.join(PERSON);
            await(() -> host.getPlayers().equals(List.of("ben")));
            host.sendAway("ben");
            assertEquals(Parting.SENT_AWAY, ben.next(NetMessage.Goodbye.class).why());
            ben.ended.get(20, TimeUnit.SECONDS);
        }
        await(() -> host.getPlayers().isEmpty());
        try (TestGuest ben = guest(BEN, "someone else")) {
            ben.send(new NetMessage.SignIn(ben.greet(), null));
            ben.send(new NetMessage.Enter(PERSON));
            assertEquals(Parting.SENT_AWAY, ben.next(NetMessage.Goodbye.class).why());
        }
        try (TestGuest cat = guest(CAT, "cat")) {
            assertEquals("cat", cat.join(PERSON).you());
        }
    }

    /** Closing the game ends every connection. */
    @Test
    void closingSendsEveryoneAway() throws Exception {
        open(0);
        try (TestGuest ben = guest(BEN, "ben")) {
            ben.join(PERSON);
            host.close();
            ben.ended.get(20, TimeUnit.SECONDS);
        }
        final int port = host.getPort();
        assertTrue(port > 0);
        assertThrows(IllegalArgumentException.class, () -> game.register("Ben", "other key"));
    }
}
