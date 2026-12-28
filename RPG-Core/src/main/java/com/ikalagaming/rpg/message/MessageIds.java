package com.ikalagaming.rpg.message;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What {@link ToClient.Told} can say, and what its values are called. */
public final class MessageIds {

    /** The value for a character. */
    public static final String WHO = "who";

    /** The value for a player. */
    public static final String PLAYER = "player";

    /** The value for a thing. */
    public static final String THING = "thing";

    /** Someone else is in charge of the character. */
    public static final String ORDER_NOT_YOURS = "order.not_yours";

    /** The character has too much to do already. */
    public static final String ORDER_TOO_MANY = "order.too_many";

    /** The character doesn't know of such a thing. */
    public static final String THING_UNKNOWN = "thing.unknown";

    /** The thing isn't where the character thought it was. */
    public static final String THING_GONE = "thing.gone";

    /** The value for what something is done with. */
    public static final String INSTRUMENT = "instrument";

    /** The value for the total of a check. */
    public static final String TOTAL = "total";

    /** The value for what the total of a check was compared with. */
    public static final String AGAINST = "against";

    /** There is no such action. */
    public static final String ACTION_UNKNOWN = "action.unknown";

    /** The action doesn't make sense with such a thing. */
    public static final String ACTION_CANNOT = "action.cannot";

    /** Someone else has the thing. */
    public static final String ACTION_CARRIED = "action.carried";

    /** The character doesn't hold what it was meant to use. */
    public static final String ACTION_NOT_HELD = "action.not_held";

    /** It takes something to do this with. */
    public static final String ACTION_NEEDS_INSTRUMENT = "action.needs_instrument";

    /** The thing is where it was meant to go already. */
    public static final String ACTION_ALREADY = "action.already";

    /** Something is in the way of the thing, so it can't be closed. */
    public static final String ACTION_BLOCKED = "action.blocked";

    /** The character is in no state to do anything. */
    public static final String ACTION_HELPLESS = "action.helpless";

    /** There is no free place to put the thing. */
    public static final String ACTION_NO_ROOM = "action.no_room";

    /** The character can't do any more this turn. */
    public static final String ACTION_OUT_OF_ACTIONS = "action.out_of_actions";

    /** There is no way there. */
    public static final String WALK_NO_WAY = "walk.no_way";

    /** Someone is in the way and doesn't move. */
    public static final String WALK_BLOCKED = "walk.blocked";

    /** The character can't walk any further this turn. */
    public static final String WALK_OUT_OF_MOVE = "walk.out_of_move";

    /** The place is on a map the character isn't on. */
    public static final String WALK_OTHER_MAP = "walk.other_map";

    /** There is no such way out, or it leads nowhere. */
    public static final String LEAVE_NOWHERE = "leave.nowhere";

    /** The way out is closed. */
    public static final String LEAVE_CLOSED = "leave.closed";

    /** There is no room to stand on the other side. */
    public static final String LEAVE_FULL = "leave.full";

    /** The character takes turns from now on. */
    public static final String TURNS_STARTED = "turns.started";

    /** The character joins others who take turns when their round ends. */
    public static final String TURNS_JOINING = "turns.joining";

    /** The character no longer takes turns. */
    public static final String TURNS_OVER = "turns.over";

    /** A player paused. */
    public static final String PAUSE_ON = "pause.on";

    /** A player let time go on. */
    public static final String PAUSE_OFF = "pause.off";

    /** Only the host may do that. */
    public static final String HOST_ONLY = "host.only";

    /** The host keeps pausing to themselves. */
    public static final String PAUSE_KEPT = "pause.kept";

    /** Anyone may pause again. */
    public static final String PAUSE_SHARED = "pause.shared";

    /** A player is now in charge of the character. */
    public static final String GIVEN = "give.done";

    /** There is no such player to give the character to. */
    public static final String GIVE_NOBODY = "give.nobody";

    /** A player joined. */
    public static final String PLAYER_JOINED = "player.joined";

    /** A player left. */
    public static final String PLAYER_LEFT = "player.left";

    /** Nobody wrote anything about what someone looks at. */
    public static final String LOOK_PLAIN = "look.plain";

    /** What else there is when someone looks around. */
    public static final String LOOK_OTHERS = "look.others";

    /** The value for several things. */
    public static final String THINGS = "things";

    /** What a card about a thing has at its top. */
    public static final String CARD_TITLE = "card.title";

    /** Something typed that the character doesn't know, whether or not there is such a word. */
    public static final String TYPED_UNKNOWN = "typed.unknown";

    /** Something typed of words that make no sense together. */
    public static final String TYPED_SENSELESS = "typed.senseless";

    /** The value for words that were typed. */
    public static final String WORDS = "words";

    /** What the game itself says, whatever the packs, with the values each message has. */
    public static final Map<String, Set<String>> GAME = game();

    private static Map<String, Set<String>> game() {
        final Map<String, Set<String>> out = new HashMap<>();
        for (String id :
                List.of(
                        ORDER_NOT_YOURS,
                        ORDER_TOO_MANY,
                        ACTION_HELPLESS,
                        ACTION_OUT_OF_ACTIONS,
                        WALK_NO_WAY,
                        WALK_BLOCKED,
                        WALK_OUT_OF_MOVE,
                        WALK_OTHER_MAP,
                        LEAVE_NOWHERE,
                        LEAVE_CLOSED,
                        LEAVE_FULL,
                        TURNS_STARTED,
                        TURNS_JOINING,
                        TURNS_OVER)) {
            out.put(id, Set.of(WHO));
        }
        for (String id :
                List.of(
                        THING_UNKNOWN,
                        THING_GONE,
                        ACTION_CANNOT,
                        ACTION_CARRIED,
                        ACTION_ALREADY,
                        ACTION_BLOCKED,
                        ACTION_NEEDS_INSTRUMENT,
                        ACTION_NO_ROOM)) {
            out.put(id, Set.of(WHO, THING));
        }
        for (String id : List.of(PAUSE_ON, PAUSE_OFF, GIVE_NOBODY, PLAYER_JOINED, PLAYER_LEFT)) {
            out.put(id, Set.of(PLAYER));
        }
        for (String id :
                List.of(HOST_ONLY, PAUSE_KEPT, PAUSE_SHARED, ACTION_UNKNOWN, TYPED_SENSELESS)) {
            out.put(id, Set.of());
        }
        out.put(ACTION_NOT_HELD, Set.of(WHO, INSTRUMENT));
        out.put(GIVEN, Set.of(WHO, PLAYER));
        out.put(LOOK_PLAIN, Set.of(THING));
        out.put(LOOK_OTHERS, Set.of(THINGS));
        out.put(CARD_TITLE, Set.of(THING));
        out.put(TYPED_UNKNOWN, Set.of(WORDS));
        return Map.copyOf(out);
    }

    private MessageIds() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
