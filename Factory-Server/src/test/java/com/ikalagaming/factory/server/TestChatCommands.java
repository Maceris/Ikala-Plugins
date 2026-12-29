package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.permissions.Subject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Tests for chat, commands and the permissions they need. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestChatCommands {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** What someone without the permission a command needs is told. */
    private static final String NO_PERMISSION = "You don't have permission to do that.";

    /**
     * Everyone hears who joins and what is said, marked with the owner's role and the console's.
     */
    @Test
    void testChat() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            assertTrue(owner.client().chat().contains("Bob joined the game"));

            bob.say("hello there");
            assertEquals("<Bob> hello there", owner.heard());
            owner.say("hi");
            assertEquals("[Owner] <Owner> hi", bob.heard());
            assertEquals(ChatText.GOLD, bob.client().last().spans().getFirst().color());

            session.run(() -> session.world.commands().dispatch(consoleSender(), "say Hello"));
            assertEquals("[Server] Hello", bob.heard());
        }
    }

    /** Game modes need permission, which operators have, and can be set for others. */
    @Test
    void testGameMode() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            assertEquals(NO_PERMISSION, bob.say("/gamemode creative"));
            assertEquals(GameMode.SURVIVAL, gameMode(bob));

            owner.say("/gamemode c Bob");
            assertEquals(GameMode.CREATIVE, gameMode(bob));
            assertEquals("Your game mode is now creative.", bob.heard());

            owner.say("/op bob");
            bob.say("/gamemode spectator");
            assertEquals(GameMode.SPECTATOR, gameMode(bob));
        }
    }

    /** Players are made operators and back, but the owner stays one, and new ones are accepted. */
    @Test
    void testRoles() {
        try (Session session = Session.inAir(saveFolder)) {
            final Accounts accounts = session.world.getAccess().accounts();
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            owner.say("/op bob");
            assertEquals(Accounts.Role.OPERATOR, bob.player().getAccount().role());
            assertEquals("The owner can't be made a player.", bob.say("/deop Owner"));
            owner.say("/deop Bob");
            assertEquals(Accounts.Role.PLAYER, accounts.byName("Bob").orElseThrow().role());

            session.register("Waiting", Accounts.Role.PLAYER, true);
            owner.say("/accept waiting");
            assertFalse(accounts.byName("Waiting").orElseThrow().pending());
        }
    }

    /** Help lists just the commands a player can use. */
    @Test
    void testHelp() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member bob = session.joinPlayer("Bob");
            assertEquals("Unknown command. Type /help for a list.", bob.say("/nonsense"));
            bob.say("/help");
            assertTrue(bob.client().chat().contains("/help - List the commands you can use"));
            assertFalse(bob.client().chat().stream().anyMatch(line -> line.startsWith("/op")));
        }
    }

    /** The time is set and moved on, with permission, and everyone is told. */
    @Test
    void testTime() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            assertEquals(NO_PERMISSION, bob.say("/time set noon"));
            owner.say("/time set 18:30");
            assertEquals("Owner set the time to Day 1, 18:30.", bob.heard());
            owner.say("/time add 1d");
            assertEquals("Day 2, 18:30", owner.say("/time"));
            assertUsage(owner.say("/time set teatime"));
        }
    }

    /** The world's clock is frozen and stepped, with permission, while players' frames go on. */
    @Test
    void testFreeze() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            assertEquals(NO_PERMISSION, bob.say("/tick freeze"));
            owner.say("/tick freeze");
            assertEquals("Owner froze the world.", bob.heard());
            final long frozenAt = session.world.getTime();
            session.frames(10);
            assertEquals(frozenAt, session.world.getTime());
            owner.say("/tick step 2");
            session.frames(10);
            assertEquals(frozenAt + 2, session.world.getTime());
            owner.say("/tick unfreeze");
            session.frames(10);
            assertTrue(session.world.getTime() > frozenAt + 2);
        }
    }

    /** The world's rate is set, but faster than normal only where that is allowed. */
    @Test
    void testTickRate() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            session.world.setSpeedUpAllowed(false);
            assertEquals(
                    "The world can only run faster than normal in single player.",
                    owner.say("/tick rate 40"));
            assertEquals(
                    "The world can only sprint in single player.", owner.say("/tick sprint 100"));
            owner.say("/tick rate 10");
            assertEquals("Owner set the world to 10 ticks a second.", bob.heard());
            assertTrue(owner.say("/tick").startsWith("World: 10 ticks"));
            assertUsage(owner.say("/tick rate 0"));
        }
    }

    /** /locate answers once its search is done, and refuses what the world doesn't have. */
    @Test
    void testLocate() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinOwner();
            final Member bob = session.joinPlayer("Bob");
            assertEquals(NO_PERMISSION, bob.say("/locate biome plain"));
            assertUsage(owner.say("/locate biome"));
            assertEquals(
                    "No structure in this world is called hut.",
                    owner.say("/locate structure hut"));
            assertEquals(
                    "No biome in this world has the tag #t:nothing.",
                    owner.say("/locate biome #t:nothing"));

            // From a place given: the middle of the biome cell there
            assertEquals("Looking for t:plain...", owner.say("/locate biome plain 100 64 -40"));
            final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (owner.heard().startsWith("Looking") && System.nanoTime() < until) {
                session.world.frame();
            }
            assertEquals("Nearest t:plain is at 102 66 -38, 3 blocks away.", owner.heard());
        }
    }

    /**
     * A player's game mode.
     *
     * @param member The player.
     * @return The mode.
     */
    private static GameMode gameMode(Member member) {
        return member.session().ask(() -> member.session().world.gameMode(member.player()));
    }

    /**
     * Check an answer says how a command is used.
     *
     * @param answer The answer.
     */
    private static void assertUsage(String answer) {
        assertTrue(answer.startsWith("Usage"), answer);
    }

    /**
     * The console, for commands.
     *
     * @return A sender with every permission.
     */
    private static CommandSender consoleSender() {
        return new CommandSender() {
            @Override
            public String name() {
                return "Console";
            }

            @Override
            public Subject subject() {
                return Subject.CONSOLE;
            }

            @Override
            public void reply(ChatText text) {
                // Not watched
            }

            @Override
            public ServerPlayer player() {
                return null;
            }
        };
    }
}
