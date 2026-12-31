package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.client.Conversation;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.Rolled;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

/**
 * The dice that the player's characters wait for, one roll after the other. They are thrown when
 * the player says so, and tumble for a moment before they show what the server rolled. For one
 * thread.
 */
@RequiredArgsConstructor
public final class Rolls {

    /** How long dice tumble, in seconds. */
    static final float TUMBLING = 0.9f;

    /** How long they lie there afterwards. */
    static final float LYING = 2.5f;

    /** How long to wait for a server that doesn't answer. */
    static final float LONGEST = 5;

    /** How often a tumbling die shows something else, in a second. */
    private static final float FLICKER = 14;

    /**
     * What there is to roll for.
     *
     * @param who The character.
     * @param name What it is about to do, or the skill that takes.
     * @param on What it does it to, or whom it talks to.
     * @param about What waits for the dice, which is a {@link Step.Act} or a {@link
     *     Conversation.Answer}.
     * @param trial What is known about the roll, or null if that is nothing.
     */
    public record Question(
            @NonNull ThingId who,
            @NonNull String name,
            @NonNull ThingId on,
            @NonNull Object about,
            KnownWorld.Trial trial) {}

    private final TextPlayer player;

    /** What is rolled for, or null. */
    @Getter private Question question;

    /** How it went, or null as long as the server hasn't said. */
    private Rolled result;

    /** Whether the dice are thrown. */
    @Getter private boolean isThrown;

    /** For how long they have been, in seconds. */
    private float time;

    /** Whether they are thrown without asking. */
    @Getter @Setter private boolean isAutomatic;

    /**
     * Take in how a roll went.
     *
     * @param rolled How.
     */
    public void add(@NonNull Rolled rolled) {
        if (question != null && question.who().equals(rolled.who()) && result == null) {
            // It may have been typed
            isThrown = true;
            result = rolled;
        }
    }

    /**
     * Go on.
     *
     * @param now What the player knows.
     * @param seconds How long it has been.
     */
    public void refresh(@NonNull Moment now, float seconds) {
        if (isThrown) {
            time += seconds;
            if (result == null ? time > LONGEST : time > TUMBLING + LYING) {
                clear();
            }
        } else if (question != null && !question.about().equals(about(now, question.who()))) {
            clear();
        }
        if (question == null) {
            ask(now, now.self());
            now.own().forEach(who -> ask(now, who));
        }
        if (question != null && !isThrown && isAutomatic) {
            click();
        }
    }

    private void ask(@NonNull Moment now, @NonNull ThingId who) {
        final Object about = question == null ? about(now, who) : null;
        if (about instanceof Conversation.Answer answer) {
            question =
                    new Question(
                            who,
                            answer.check().skill(),
                            now.talkOf(who).with(),
                            answer,
                            answer.check().trial());
        } else if (about instanceof Step.Act act) {
            final KnownWorld world = now.world().actingAs(who);
            question =
                    new Question(
                            who,
                            player.label(act.action()).name(),
                            act.patient(),
                            act,
                            world.trial(
                                    act.action(),
                                    act.patient(),
                                    act.instrument(),
                                    (int) world.distance(act.patient())));
        }
    }

    private static Object about(@NonNull Moment now, @NonNull ThingId who) {
        final Step.Act act = now.rolling(who);
        final Conversation talk = act == null ? now.talkOf(who) : null;
        return talk == null ? act : talk.tried();
    }

    private void clear() {
        question = null;
        result = null;
        isThrown = false;
        time = 0;
    }

    /** Throw the dice, have them lie still if they tumble, or be done with them. */
    public void click() {
        if (question == null) {
            return;
        }
        if (!isThrown) {
            isThrown = true;
            player.roll(question.who());
        } else if (result != null && time < TUMBLING) {
            time = TUMBLING;
        } else if (result != null) {
            clear();
        }
    }

    /**
     * Not do what is rolled for.
     *
     * @return Whether there was anything to give up.
     */
    public boolean giveUp() {
        if (question == null || isThrown) {
            return false;
        }
        if (question.about() instanceof Step.Act) {
            player.stop(question.who());
        } else {
            player.takeBack(question.who());
        }
        clear();
        return true;
    }

    /**
     * Whether the player has to roll or call it off, or the dice don't lie still yet. Nothing else
     * is to be clicked until then.
     *
     * @return True if so.
     */
    public boolean isOpen() {
        return question != null && lying() == null;
    }

    /**
     * How it went, once the dice lie still.
     *
     * @return It, or null.
     */
    public Rolled lying() {
        return time < TUMBLING ? null : result;
    }

    /**
     * What a die shows.
     *
     * @param die Which, from 0.
     * @param sides How many sides it has.
     * @return It, or 0 before it is thrown.
     */
    public int face(int die, int sides) {
        if (!isThrown) {
            return 0;
        }
        if (lying() != null) {
            return die < result.dice().size() ? result.dice().get(die) : 0;
        }
        // Looks like chance, and isn't a promise
        final int turns = (int) (time * FLICKER);
        return 1 + Math.floorMod((turns + 1) * 7919 + die * 104_729, Math.max(1, sides));
    }
}
