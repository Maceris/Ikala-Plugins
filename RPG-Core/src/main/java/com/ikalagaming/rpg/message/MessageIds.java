package com.ikalagaming.rpg.message;

import lombok.NonNull;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.stream.Collectors;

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

    /** The value for how a check went, as the rules call it. */
    public static final String DEGREE = "degree";

    /** The value for the dice that were rolled for a check, with commas between them. */
    public static final String DICE = "dice";

    /** The value for how much of something there is. */
    public static final String AMOUNT = "amount";

    /** How a check came about. */
    public static final String CHECK_DETAIL = "check.detail";

    /** There is nothing to roll for. */
    public static final String ROLL_NOTHING = "roll.nothing";

    /** Something else has to wait until someone rolled or called that off. */
    public static final String ROLL_FIRST = "roll.first";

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

    /** A word that is close to one typed that nobody knows. */
    public static final String TYPED_SUGGESTION = "typed.suggestion";

    /** The value for the word that is close. */
    public static final String OTHER = "other";

    /** Someone was told what to do who isn't the player's. */
    public static final String TYPED_NOT_THEIRS = "typed.not_theirs";

    /** "It" was typed, and nothing was mentioned yet. */
    public static final String TYPED_NO_IT = "typed.no_it";

    /** It could be one of several, which come after this. */
    public static final String ASK_WHICH = "ask.which";

    /** What goes before a part of a sentence that something has to be said for. */
    public static final String ASK = "ask.";

    /** Someone wants to leave, and there is no way out they know of. */
    public static final String ASK_NO_WAY_OUT = "ask.no_way_out";

    /** One of the things it could be. */
    public static final String OPTION = "option.plain";

    /** One of the things it could be, by how far away it is, if nothing else tells them apart. */
    public static final String OPTION_AWAY = "option.away";

    /** One of the things it could be, on top of another. */
    public static final String OPTION_ON = "option.on";

    /** One of the things it could be, in another. */
    public static final String OPTION_IN = "option.in";

    /** One of the things it could be, which someone has. */
    public static final String OPTION_CARRIED = "option.carried";

    /** The value for what something is on or in, or who has it. */
    public static final String PLACE = "place";

    /** What is on something, after what it looks like. */
    public static final String LOOK_ON = "look.on";

    /** What is in something. */
    public static final String LOOK_IN = "look.in";

    /** Where on the map one can go to. */
    public static final String LOOK_PLACES = "look.places";

    /** Nothing is in something, as far as one can see. */
    public static final String LOOK_EMPTY = "look.empty";

    /** The character starts to walk to something. */
    public static final String WALK_STARTED = "walk.started";

    /** The character starts to follow someone. */
    public static final String FOLLOW_STARTED = "follow.started";

    /** What the character holds. */
    public static final String CARRY_HELD = "carry.held";

    /** What the character wears. */
    public static final String CARRY_WORN = "carry.worn";

    /** What a character has put away. */
    public static final String CARRY_PACKED = "carry.packed";

    /** The character has nothing on them. */
    public static final String CARRY_NOTHING = "carry.nothing";

    /** Someone is in the party. */
    public static final String PARTY_MEMBER = "party.member";

    /** What is typed is for another character from now on. */
    public static final String PARTY_SELECTED = "party.selected";

    /** It is the character's turn. */
    public static final String TURNS_NOW = "turns.now";

    /** The value for which round it is. */
    public static final String ROUND = "round";

    /** The value for how many meters are left to walk. */
    public static final String METERS = "meters";

    /** The value for how many actions are left. */
    public static final String ACTIONS = "actions";

    /** What can be typed. */
    public static final String HELP = "help";

    /** Someone has nothing to say to anyone. */
    public static final String TALK_NOTHING = "talk.nothing";

    /** Someone is talking to another character already. */
    public static final String TALK_BUSY = "talk.busy";

    /** Someone is in no state to talk, or somebody is missing for it. */
    public static final String TALK_NOT_NOW = "talk.not_now";

    /** A conversation was broken off. */
    public static final String TALK_OVER = "talk.over";

    /** What someone says, with who says it. */
    public static final String TALK_SAID = "talk.said";

    /** What someone answers without saying it aloud, with who does. */
    public static final String TALK_PICKED = "talk.picked";

    /** Something that can be answered, but not now, with the reason. */
    public static final String TALK_LOCKED = "talk.locked";

    /** Something that can be answered and may not work, with how likely it is to. */
    public static final String TALK_CHECK = "talk.check";

    /** What makes that easier. */
    public static final String TALK_EASIER = "talk.easier";

    /** What makes that harder. */
    public static final String TALK_HARDER = "talk.harder";

    /** How it went. */
    public static final String TALK_ROLLED = "talk.rolled";

    /** The value for what someone has to be good at. */
    public static final String SKILL = "skill";

    /** The value for how likely something is to go as hoped, from 0 to 100. */
    public static final String CHANCE = "chance";

    /** The value for why something can't be. */
    public static final String REASON = "reason";

    /** Something that can be answered and costs something. */
    public static final String TALK_PRICE = "talk.price";

    /** Someone got something in a conversation. */
    public static final String TRADE_GOT = "trade.got";

    /** Someone paid. */
    public static final String TRADE_PAID = "trade.paid";

    /** Someone got money. */
    public static final String TRADE_EARNED = "trade.earned";

    /** Why something can't be answered: there isn't enough money. */
    public static final String TRADE_TOO_POOR = "trade.too_poor";

    /** Why something can't be answered: one would have too much to carry. */
    public static final String TRADE_TOO_HEAVY = "trade.too_heavy";

    /** Why something can't be answered: someone lacks what it takes. */
    public static final String TRADE_CANNOT = "trade.cannot";

    /** Someone gave things to whom they trade with. */
    public static final String TRADE_GAVE = "trade.gave";

    /** Someone doesn't trade. */
    public static final String TRADE_NOTHING = "trade.nothing";

    /** What closes a menu of answers again. */
    public static final String TALK_BACK = "talk.back";

    /** What someone thinks of the character who trades with them. */
    public static final String TRADE_ATTITUDE = "trade.attitude";

    /** Someone thinks better of a character than before. */
    public static final String ATTITUDE_BETTER = "attitude.better";

    /** Someone thinks worse of a character than before. */
    public static final String ATTITUDE_WORSE = "attitude.worse";

    /** Someone went by without being noticed. */
    public static final String HIDING_KEPT = "hiding.kept";

    /** Someone who hid was noticed. */
    public static final String HIDING_SEEN = "hiding.seen";

    /** Trading was broken off. */
    public static final String TRADE_OVER = "trade.over";

    /** Why a trade can't be: the other has too little money. */
    public static final String TRADE_THEY_POOR = "trade.they_poor";

    /** Why a trade can't be: the other wants more for it. */
    public static final String TRADE_TOO_LITTLE = "trade.too_little";

    /** Why a trade can't be: there is nothing in it. */
    public static final String TRADE_EMPTY = "trade.empty";

    /** Something typed takes someone to trade with, and there is nobody. */
    public static final String TRADE_NOBODY = "trade.nobody";

    /** Something typed can't be bought or sold here. */
    public static final String TRADE_NOT_WARE = "trade.not_ware";

    /** A character trades with someone, who has some money. */
    public static final String TRADE_BEGUN = "trade.begun";

    /** Something for sale, or several things that cost the same each. */
    public static final String TRADE_WARE = "trade.ware";

    /** Someone has nothing to sell. */
    public static final String TRADE_WARES_NONE = "trade.wares_none";

    /** What a character offers, and what it is worth. */
    public static final String TRADE_OFFERED = "trade.offered";

    /** What a character wants for that, and what it is worth. */
    public static final String TRADE_WANTED = "trade.wanted";

    /** How much money is offered with that. */
    public static final String TRADE_OFFERED_MONEY = "trade.offered_money";

    /** How much money is wanted with that. */
    public static final String TRADE_WANTED_MONEY = "trade.wanted_money";

    /** How much money someone has. */
    public static final String CARRY_MONEY = "carry.money";

    /** How much money someone has, where there is little room and it is clear whose it is. */
    public static final String PURSE = "purse";

    /** The value for how much money something is about, in the smallest coin. */
    public static final String MONEY = "money";

    /** What a quest is about now, after what it is called. */
    public static final String QUEST_NEWS = "quest.news";

    /** Nobody has heard of any quest. */
    public static final String QUEST_NONE = "quest.none";

    /** The value for what a quest is called. */
    public static final String TITLE = "title";

    /** The game was saved. */
    public static final String SAVE_DONE = "save.done";

    /** The game couldn't be saved. */
    public static final String SAVE_FAILED = "save.failed";

    /** What the game itself says, whatever the packs, with the values each message has. */
    public static final Map<String, Set<String>> GAME = game();

    /**
     * New things as the value {@link #THINGS} of a message.
     *
     * @param kinds How many of each kind, by the ID of the blueprint.
     * @return The value.
     */
    public static ToClient.Value goods(@NonNull Map<String, Integer> kinds) {
        return new ToClient.Value(
                THINGS,
                kinds.entrySet().stream()
                        .map(one -> one.getValue() + " " + one.getKey())
                        .collect(Collectors.joining(",")));
    }

    /**
     * Read what {@link #goods} made.
     *
     * @param value The value.
     * @return How many of each kind, by the ID of the blueprint.
     */
    public static SequencedMap<String, Integer> goods(@NonNull String value) {
        final SequencedMap<String, Integer> out = new LinkedHashMap<>();
        for (String one : value.split(",")) {
            final int split = one.indexOf(' ');
            out.put(one.substring(split + 1), Integer.valueOf(one.substring(0, split)));
        }
        return out;
    }

    private static Map<String, Set<String>> game() {
        final Map<String, Set<String>> out = new HashMap<>();
        for (String id :
                List.of(
                        ORDER_NOT_YOURS,
                        ORDER_TOO_MANY,
                        ROLL_NOTHING,
                        ROLL_FIRST,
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
        for (String part : List.of("object", "tool", "in", "on", "receiver", "at")) {
            out.put(ASK + part, Set.of());
        }
        for (String id : List.of(TYPED_NO_IT, ASK_WHICH, HELP, SAVE_DONE, SAVE_FAILED)) {
            out.put(id, Set.of());
        }
        for (String id : List.of(ASK_NO_WAY_OUT, CARRY_NOTHING, PARTY_SELECTED)) {
            out.put(id, Set.of(WHO));
        }
        for (String id : List.of(TYPED_NOT_THEIRS, LOOK_EMPTY, OPTION)) {
            out.put(id, Set.of(THING));
        }
        for (String id : List.of(OPTION_ON, OPTION_IN, OPTION_CARRIED)) {
            out.put(id, Set.of(THING, PLACE));
        }
        for (String id : List.of(LOOK_ON, LOOK_IN)) {
            out.put(id, Set.of(THING, THINGS));
        }
        for (String id : List.of(CARRY_HELD, CARRY_WORN, CARRY_PACKED)) {
            out.put(id, Set.of(WHO, THINGS));
        }
        out.put(OPTION_AWAY, Set.of(THING, METERS));
        for (String id : List.of(TALK_NOTHING, TALK_BUSY, TALK_NOT_NOW, TALK_OVER)) {
            out.put(id, Set.of(WHO, THING));
        }
        out.put(TALK_SAID, Set.of(THING, WORDS));
        out.put(TALK_PICKED, Set.of(THING, WORDS));
        out.put(TALK_LOCKED, Set.of(WORDS, REASON));
        out.put(TALK_CHECK, Set.of(WORDS, SKILL, CHANCE, AGAINST));
        out.put(TALK_EASIER, Set.of(REASON));
        out.put(TALK_HARDER, Set.of(REASON));
        out.put(TALK_ROLLED, Set.of(WHO, THING, SKILL, TOTAL, AGAINST, DICE, DEGREE));
        for (String id : List.of(HIDING_KEPT, HIDING_SEEN)) {
            out.put(id, Set.of(WHO, THING, TOTAL, AGAINST, DICE, DEGREE));
        }
        out.put(TALK_PRICE, Set.of(WORDS, MONEY));
        out.put(PURSE, Set.of(MONEY));
        out.put(TRADE_GOT, Set.of(WHO, THINGS));
        for (String id : List.of(TRADE_PAID, TRADE_EARNED, CARRY_MONEY)) {
            out.put(id, Set.of(WHO, MONEY));
        }
        for (String id :
                List.of(
                        TRADE_TOO_POOR,
                        TRADE_TOO_HEAVY,
                        TRADE_CANNOT,
                        TRADE_NOTHING,
                        TRADE_OVER,
                        ATTITUDE_BETTER,
                        ATTITUDE_WORSE,
                        TRADE_THEY_POOR,
                        TRADE_TOO_LITTLE)) {
            out.put(id, Set.of(WHO, THING));
        }
        out.put(TRADE_GAVE, Set.of(WHO, THING, THINGS));
        for (String id : List.of(TRADE_EMPTY, TRADE_NOBODY)) {
            out.put(id, Set.of());
        }
        out.put(TALK_BACK, Set.of());
        out.put(TRADE_ATTITUDE, Set.of(WHO, THING, WORDS));
        out.put(TRADE_NOT_WARE, Set.of(THING));
        out.put(TRADE_WARES_NONE, Set.of(THING));
        out.put(TRADE_BEGUN, Set.of(WHO, THING, MONEY));
        for (String id : List.of(TRADE_WARE, TRADE_OFFERED, TRADE_WANTED)) {
            out.put(id, Set.of(THINGS, MONEY));
        }
        for (String id : List.of(TRADE_OFFERED_MONEY, TRADE_WANTED_MONEY)) {
            out.put(id, Set.of(MONEY));
        }
        out.put(QUEST_NEWS, Set.of(TITLE, WORDS));
        out.put(QUEST_NONE, Set.of());
        out.put(CHECK_DETAIL, Set.of(TOTAL, AGAINST, DICE));
        out.put(LOOK_PLACES, Set.of(THINGS));
        out.put(TYPED_SUGGESTION, Set.of(OTHER));
        out.put(WALK_STARTED, Set.of(WHO, THING));
        out.put(FOLLOW_STARTED, Set.of(WHO, THING));
        out.put(PARTY_MEMBER, Set.of(WHO, PLAYER));
        out.put(TURNS_NOW, Set.of(WHO, ROUND, METERS, ACTIONS));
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
