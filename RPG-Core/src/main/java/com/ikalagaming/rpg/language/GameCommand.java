package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.textcommand.Action;
import com.ikalagaming.textcommand.Language;

import lombok.Getter;
import lombok.NonNull;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What players can say that isn't an action of the rules, because it is the same whatever is
 * played. Languages have ways to say each in their {@link PackLanguage#COMMANDS_FILE}.
 */
public enum GameCommand {
    /** Tell what is around. */
    LOOK_AROUND("look_around", false),
    /** Tell what something looks like. */
    LOOK_AT("look_at", true),
    /** Go up to something and tell what is in it. */
    LOOK_IN("look_in", true),
    /** Tell what the rules know about something. */
    INSPECT("inspect", true),
    /** Walk to a thing, an area or another map. */
    GO_TO("go_to", true),
    /** Go to another map by some way out. */
    LEAVE("leave", true),
    /** Stay close to someone. */
    FOLLOW("follow", true),
    /** Talk to someone. */
    TALK("talk", true),
    /** Trade with someone. */
    TRADE("trade", true),
    /** Buy something at once from whomever the character trades with. */
    BUY("buy", Language.FROM),
    /** Sell something at once. */
    SELL("sell", GameCommand.RECEIVER),
    /** Add something to what is offered, or take it back. */
    OFFER("offer", GameCommand.RECEIVER),
    /** Add something to what is wanted, or take it back. */
    ASK_FOR("ask_for", Language.FROM),
    /** Have money make up for what one side is short of. */
    BALANCE("balance", false),
    /** Swap what is offered for what is wanted. */
    DEAL("deal", false),
    /** Tell what is for sale, and what is offered and wanted. */
    WARES("wares", false),
    /** Forget everything there is to do. */
    STOP("stop", false),
    /** Go on after a pause, or with what turns interrupted. */
    CARRY_ON("carry_on", false),
    /** Take turns. */
    TAKE_TURNS("take_turns", false),
    /** No longer take turns. */
    LEAVE_TURNS("leave_turns", false),
    /** Be done with a turn. */
    END_TURN("end_turn", false),
    /** Be done with the turns of everyone the player plays. */
    END_TURNS("end_turns", false),
    /** Not be done with a turn after all. */
    KEEP_TURN("keep_turn", false),
    /** Roll the dice for what the character is about to do. */
    ROLL("roll_dice", false),
    /** Stop time for everyone. */
    PAUSE("pause", false),
    /** Tell what the character has. */
    INVENTORY("inventory", false),
    /** Tell what there is to do for whom. */
    QUESTS("quests", false),
    /** Tell who is in the party. */
    PARTY("party", false),
    /** Have what is typed be for another character of the player's. */
    PLAY_AS("play_as", true),
    /** Tell what can be typed. */
    HELP("help", false),
    /** Save the game. */
    SAVE("save", false),
    /** Stop playing. */
    QUIT("quit", false);

    /**
     * What files and orders call it. Unlike an action's, it has no pack.
     *
     * @return The ID.
     */
    @Getter private final String id;

    /** The part of a sentence that says who gets something. */
    private static final String RECEIVER = "receiver";

    /** How it is said. */
    private final Action action;

    GameCommand(@NonNull String id, boolean hasObject) {
        this.id = id;
        action =
                new Action(
                        id,
                        hasObject
                                ? List.of(new Action.Role(Rules.PATIENT, Language.OBJECT, true))
                                : List.of());
    }

    /**
     * One about something that someone else takes part in.
     *
     * @param id What files call it.
     * @param part The part of a sentence that says who, which can be left out.
     */
    GameCommand(@NonNull String id, @NonNull String part) {
        this.id = id;
        action =
                new Action(
                        id,
                        List.of(
                                new Action.Role(Rules.PATIENT, Language.OBJECT, true),
                                new Action.Role(Rules.INSTRUMENT, part, false)));
    }

    /**
     * How the parser sees it.
     *
     * @return The action.
     */
    Action action() {
        return action;
    }

    /**
     * Find a command.
     *
     * @param id What files call it.
     * @return The command, or empty if there is none.
     */
    public static Optional<GameCommand> of(@NonNull String id) {
        return Arrays.stream(values()).filter(command -> command.id.equals(id)).findFirst();
    }

    /**
     * Every ID there is, for messages.
     *
     * @return The IDs, separated by commas.
     */
    public static String ids() {
        return Arrays.stream(values()).map(GameCommand::getId).collect(Collectors.joining(", "));
    }
}
