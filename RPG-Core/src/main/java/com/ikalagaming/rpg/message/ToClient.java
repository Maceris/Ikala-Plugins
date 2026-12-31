package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What a player is told, which is only what their characters could know. None of it is text to
 * show: that is made from message IDs in the player's own language.
 */
public sealed interface ToClient {

    /**
     * The first thing a player hears.
     *
     * @param you The player's ID.
     * @param host The ID of the player whose game it is.
     */
    record Welcome(@NonNull String you, @NonNull String host) implements ToClient {}

    /**
     * Things the player's characters see for the first time, see change or lose sight of.
     *
     * @param things What they know about each now.
     */
    record Seen(@NonNull List<ThingView> things) implements ToClient {
        /** Makes the list unchangeable. */
        public Seen {
            things = List.copyOf(things);
        }
    }

    /**
     * Things that aren't where the player's characters thought they were.
     *
     * @param things What they are called.
     */
    record Forgotten(@NonNull List<ThingId> things) implements ToClient {
        /** Makes the list unchangeable. */
        public Forgotten {
            things = List.copyOf(things);
        }
    }

    /**
     * A thing lost some of what tells how well it is, such as hit points.
     *
     * @param thing The thing.
     * @param amount How much, in thousandths.
     * @param why What was done to it, as the rules call it, or empty if nothing was.
     */
    record Lost(@NonNull ThingId thing, int amount, @NonNull String why) implements ToClient {}

    /** What the clock is doing for a character. */
    enum Mode {
        /** Time passes by itself. */
        REAL_TIME,
        /** It is the characters' turn, until everyone in the encounter has ended it. */
        TURN,
        /** The rest of the world takes its turn. */
        WORLD_TURN,
        /** They wait at the edge of an encounter, and join it when the round ends. */
        JOINING
    }

    /**
     * A character of the party.
     *
     * @param who The character.
     * @param player The ID of the player in charge of it.
     * @param mode What the clock is doing for it.
     * @param encounter The number of the encounter it is in, or 0 without one.
     * @param round Which round of that it is, or 0.
     * @param moveLeft How far it can still walk this turn, in thousandths of a meter.
     * @param actionsLeft How many actions it still has this turn.
     * @param ended Whether its player has ended the turn.
     * @param rolling Whether it is about to do something and its player has yet to roll for that.
     * @param money How much money it has, in the smallest coin.
     */
    record Member(
            @NonNull ThingId who,
            @NonNull String player,
            @NonNull Mode mode,
            int encounter,
            int round,
            int moveLeft,
            int actionsLeft,
            boolean ended,
            boolean rolling,
            int money) {}

    /**
     * The party and the clock.
     *
     * @param paused Whether everything is paused.
     * @param hostPauses Whether only the host may pause.
     * @param party The party.
     */
    record Situation(boolean paused, boolean hostPauses, @NonNull List<Member> party)
            implements ToClient {
        /** Makes the list unchangeable. */
        public Situation {
            party = List.copyOf(party);
        }
    }

    /**
     * What one of the player's own characters has to do.
     *
     * @param who The character.
     * @param steps The steps, the current one first.
     * @param held Whether it waits to be told to carry on.
     */
    record Plan(@NonNull ThingId who, @NonNull List<Step> steps, boolean held) implements ToClient {
        /** Makes the list unchangeable. */
        public Plan {
            steps = List.copyOf(steps);
        }
    }

    /**
     * Who has a part in a conversation.
     *
     * @param role What the dialog calls them.
     * @param who Who they are.
     */
    record Part(@NonNull String role, @NonNull ThingId who) {}

    /**
     * Something was said in a conversation in earshot, which each player reads in their own
     * language.
     *
     * @param who The character who talks.
     * @param with Whom they talk to.
     * @param dialog The ID of the dialog.
     * @param name The name of the line, or of the reply that was picked.
     * @param number How much had been said with it, see {@link Talk#number}. A reply has that of
     *     the line it answers.
     * @param cast Who has which part, of those who are there.
     * @param facts What is true, for the ways to say it that need something.
     * @param roll Any number. It decides between ways to say it.
     */
    record Said(
            @NonNull ThingId who,
            @NonNull ThingId with,
            @NonNull String dialog,
            @NonNull String name,
            int number,
            @NonNull List<Part> cast,
            @NonNull List<String> facts,
            int roll)
            implements ToClient {
        /** Makes the lists unchangeable. */
        public Said {
            cast = List.copyOf(cast);
            facts = List.copyOf(facts);
        }

        /** The fact that someone has heard it before, or has met whoever greets them. */
        public static final String AGAIN = "again";
    }

    /**
     * Someone in earshot said something without being spoken to.
     *
     * @param bark The ID of what they said.
     * @param cast Who says it, what they saw and who else takes part.
     * @param facts What is true, for the ways to say it that need something.
     * @param roll Any number. It decides between ways to say it.
     */
    record Barked(
            @NonNull String bark, @NonNull List<Part> cast, @NonNull List<String> facts, int roll)
            implements ToClient {
        /** Makes the lists unchangeable. */
        public Barked {
            cast = List.copyOf(cast);
            facts = List.copyOf(facts);
        }
    }

    /**
     * Something that can be answered.
     *
     * @param reply The name of the reply.
     * @param menu The name of the reply that is a menu with this in it, or null if it is in none.
     * @param locked The ID of the message about why it can't be picked now, or null if it can.
     * @param price What it costs, in the smallest coin, or 0 if nothing.
     * @param attempt What is tried by it, or null if nothing can go wrong.
     */
    record Offer(@NonNull String reply, String menu, String locked, int price, Attempt attempt) {}

    /**
     * Something that can be tried, and may not work.
     *
     * @param skill What it takes.
     * @param bonus How good the character is at that.
     * @param difficulty How hard it is.
     * @param helps The IDs of messages about what makes it easier.
     * @param hurts The IDs of messages about what makes it harder.
     */
    record Attempt(
            @NonNull String skill,
            int bonus,
            int difficulty,
            @NonNull List<String> helps,
            @NonNull List<String> hurts) {
        /** Makes the lists unchangeable. */
        public Attempt {
            helps = List.copyOf(helps);
            hurts = List.copyOf(hurts);
        }
    }

    /**
     * A conversation that goes on.
     *
     * @param who The character who talks.
     * @param with Whom they talk to.
     * @param dialog The ID of the dialog.
     * @param number How much has been said, which goes up with each line.
     * @param offers What can be answered.
     * @param rolling The name of the reply that was picked and waits for the player to roll, or
     *     null.
     */
    record Talk(
            @NonNull ThingId who,
            @NonNull ThingId with,
            @NonNull String dialog,
            int number,
            @NonNull List<Offer> offers,
            String rolling) {
        /** Makes the list unchangeable. */
        public Talk {
            offers = List.copyOf(offers);
        }
    }

    /**
     * All the conversations in earshot, after one of them went on, started or ended.
     *
     * @param all The conversations.
     */
    record Talking(@NonNull List<Talk> all) implements ToClient {
        /** Makes the list unchangeable. */
        public Talking {
            all = List.copyOf(all);
        }
    }

    /**
     * Something that can be bought or sold.
     *
     * @param thing The thing.
     * @param price What it costs, or what the other gives for it, in the smallest coin. That is
     *     with everything in it.
     */
    record Ware(@NonNull ThingId thing, int price) {}

    /**
     * A character of the player's trades with someone.
     *
     * @param who The character.
     * @param with Whom they trade with.
     * @param attitude What the rules call what those think of the character, or null.
     * @param money How much money those have.
     * @param wares What those sell.
     * @param goods What the character could sell, and what the player's others close by could.
     */
    record Trade(
            @NonNull ThingId who,
            @NonNull ThingId with,
            String attitude,
            int money,
            @NonNull List<Ware> wares,
            @NonNull List<Ware> goods) {
        /** Makes the lists unchangeable. */
        public Trade {
            wares = List.copyOf(wares);
            goods = List.copyOf(goods);
        }
    }

    /**
     * Everyone of the player's who trades, after any of that changed.
     *
     * @param all What they trade in.
     */
    record Trades(@NonNull List<Trade> all) implements ToClient {
        /** Makes the list unchangeable. */
        public Trades {
            all = List.copyOf(all);
        }
    }

    /**
     * How far a quest is.
     *
     * @param quest The ID of the quest.
     * @param state The state it is in.
     * @param before The states it was in before that, the first one first.
     * @param of The character whose it is, or null if it is everyone's.
     */
    record QuestState(
            @NonNull String quest,
            @NonNull String state,
            @NonNull List<String> before,
            ThingId of) {
        /** Makes the list unchangeable. */
        public QuestState {
            before = List.copyOf(before);
        }
    }

    /**
     * Those the party was introduced to, of everything the player knows about, after that changed.
     * Their own characters aren't in it.
     *
     * @param all Whose names they know.
     */
    record Introduced(@NonNull List<ThingId> all) implements ToClient {
        /** Makes the list unchangeable. */
        public Introduced {
            all = List.copyOf(all);
        }
    }

    /**
     * Every quest the player's characters have heard of, after one of them changed.
     *
     * @param all The quests.
     */
    record Quests(@NonNull List<QuestState> all) implements ToClient {
        /** Makes the list unchangeable. */
        public Quests {
            all = List.copyOf(all);
        }
    }

    /**
     * Everything the player asked before their {@link ToServer.Check} was looked at, and they were
     * told what is new.
     *
     * @param number The number they sent.
     */
    record Checked(int number) implements ToClient {}

    /**
     * Something about a message, such as who it is about.
     *
     * @param name What the message calls it.
     * @param value The value, such as the ID of a player or a thing.
     */
    record Value(@NonNull String name, @NonNull String value) {}

    /**
     * Something happened that the transcript should mention.
     *
     * @param message The ID of the message.
     * @param values What it is about.
     * @param roll Any number. It decides between ways to say it, so that players with the same
     *     language hear much the same.
     */
    record Told(@NonNull String message, @NonNull List<Value> values, int roll)
            implements ToClient {
        /** Makes the list unchangeable. */
        public Told {
            values = List.copyOf(values);
        }

        /**
         * Something that happened.
         *
         * @param message The ID of the message.
         * @param values What it is about.
         * @param time When it happened, which is what {@link #roll} comes from.
         * @return It.
         */
        public static Told at(@NonNull String message, @NonNull List<Value> values, long time) {
            return new Told(message, values, rollAt(time));
        }
    }

    /**
     * What decides between ways to say something.
     *
     * @param time When it happened.
     * @return A number that isn't negative.
     */
    static int rollAt(long time) {
        // One step of time is far from the next, so that the ways to say it don't take turns
        return Long.hashCode(time * 0x9E3779B97F4A7C15L) >>> 1;
    }
}
