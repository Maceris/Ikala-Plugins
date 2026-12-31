package com.ikalagaming.rpg.pack;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** What can be wrong with a pack or a save. Each has a message of the same name in the strings. */
@Getter
@RequiredArgsConstructor
public enum ProblemKind {
    /** A file or folder can't be read. */
    FILE_UNREADABLE(true),
    /** A file isn't valid YAML. */
    FILE_BAD_YAML(true),
    /** A file holds a list or a single value. */
    FILE_NOT_FIELDS(true),
    /** A file in a folder of definitions isn't one. */
    FILE_WRONG_KIND(false),
    /** A file's name can't be part of an ID. */
    FILE_BAD_NAME(true),
    /** A field's value can't be used. */
    FIELD_BAD(true),
    /** A field nobody reads, often a typo. */
    FIELD_UNKNOWN(false),
    /** A pack isn't installed. */
    PACK_MISSING(true),
    /** Two folders hold the same pack. */
    PACK_TWICE(false),
    /** A pack's ID can't be one. */
    PACK_BAD_ID(true),
    /** A pack's ID isn't its folder's name. */
    PACK_NOT_FOLDER(true),
    /** A version can't be read. */
    PACK_BAD_VERSION(true),
    /** A range of versions can't be read. */
    PACK_BAD_RANGE(true),
    /** A pack that is needed has the wrong version. */
    PACK_WRONG_VERSION(true),
    /** A pack isn't of the version that a game elsewhere has. */
    PACK_OTHER_VERSION(true),
    /** A pack isn't the same as in a game elsewhere. */
    PACK_OTHER_CONTENTS(true),
    /** Packs need each other. */
    PACK_LOOP(true),
    /** A campaign doesn't say where it starts. */
    PACK_NO_START(true),
    /** A campaign starts somewhere that doesn't exist. */
    PACK_START_NOWHERE(true),
    /** A campaign starts with someone who can't be played. */
    PACK_START_NOBODY(true),
    /** A campaign's rules don't say how time and moving work. */
    TURNS_MISSING(true),
    /** A ruleset needs something other than one ruleset. */
    PACK_RULESET_NEEDS(true),
    /** A campaign doesn't need exactly one ruleset. */
    PACK_CAMPAIGN_NEEDS(true),
    /** An expansion doesn't say what it extends. */
    PACK_EXPANSION_NEEDS(true),
    /** More than one campaign was picked. */
    PACK_TWO_CAMPAIGNS(true),
    /** An ID nothing has. */
    ID_UNKNOWN(true),
    /** An ID from a pack this one doesn't need. */
    ID_NOT_NEEDED(true),
    /** An override of a pack this one doesn't need. */
    OVERRIDE_NOT_NEEDED(true),
    /** An override of a file that doesn't exist. */
    OVERRIDE_NOTHING(false),
    /** Two packs override the same file. */
    OVERRIDE_TWICE(false),
    /** A tag can't be declared like this. */
    TAG_BAD(true),
    /** Two packs put a tag under different ones. */
    TAG_PARENT_DIFFERS(false),
    /** A tag nobody declared. */
    TAG_UNKNOWN(true),
    /** A material that doesn't exist. */
    MATERIAL_UNKNOWN(true),
    /** Two packs have a material of the same name. */
    MATERIAL_TWICE(false),
    /** A group of states isn't written as one. */
    STATES_NOT_FIELDS(true),
    /** Two packs declare the same group of states. */
    STATES_TWICE(true),
    /** A group's states can't be used. */
    STATES_BAD(true),
    /** A state isn't written as one. */
    STATE_NOT_WRITTEN(true),
    /** A state that doesn't exist. */
    STATE_UNKNOWN(true),
    /** A state for other kinds of things. */
    STATE_NOT_FOR(true),
    /** Two states of one group. */
    STATE_TWICE(true),
    /** A blueprint and a person with the same ID. */
    BLUEPRINT_TWICE(true),
    /** Blueprints build on each other. */
    BLUEPRINT_LOOP(true),
    /** A blueprint with several sizes. */
    SIZE_TWICE(true),
    /** A blueprint without a size. */
    SIZE_MISSING(true),
    /** A length of nothing. */
    LENGTH_NOTHING(true),
    /** A map without anywhere to be. */
    MAP_EMPTY(true),
    /** A room or area without exactly one shape. */
    SHAPE_BOX_OR_OUTLINE(true),
    /** A box without any room in it. */
    SHAPE_FLAT(true),
    /** An outline that isn't one. */
    SHAPE_CROSSES(true),
    /** Something on a map can't be called this. */
    LOCAL_ID_BAD(true),
    /** Two rooms, areas or fences with one ID. */
    AREA_TWICE(true),
    /** An area that isn't on the map. */
    AREA_UNKNOWN(true),
    /** A fence that goes nowhere. */
    FENCE_SHORT(true),
    /** Ground that doesn't start on a whole meter. */
    GROUND_NOT_WHOLE(true),
    /** A character that isn't in the legend. */
    GROUND_UNKNOWN(true),
    /** A height between steps. */
    GROUND_HEIGHT(true),
    /** A legend entry that isn't one character. */
    LEGEND_ONE_CHARACTER(true),
    /** Two things with one ID. */
    THING_TWICE(true),
    /** A thing that isn't on the map. */
    THING_UNKNOWN(true),
    /** A thing of a kind that is only for others to build on. */
    THING_ABSTRACT(true),
    /** Something in a wall that isn't an opening. */
    OPENING_NEEDS_WIDTH(true),
    /** An opening that isn't in a wall. */
    OPENING_NOT_IN_WALL(true),
    /** An opening that isn't on the map. */
    OPENING_UNKNOWN(true),
    /** A thing in no place or several. */
    PLACE_ONE_WAY(true),
    /** Something hangs below the floor. */
    PLACE_BELOW(true),
    /** An offset from nothing. */
    PLACE_OFFSET(true),
    /** A height for something that isn't on the map itself. */
    PLACE_UP(true),
    /** Something that can't hold others. */
    HOLDER_CANNOT(true),
    /** Things that are on each other. */
    HOLDER_LOOP(true),
    /** Added links that aren't written as ones. */
    LINKS_NOT_FIELDS(true),
    /** An added link that doesn't leave from one place. */
    LINK_AREA_OR_ANCHOR(true),
    /** An anchor that isn't on the map. */
    ANCHOR_UNKNOWN(true),
    /** Sizes that don't cover everything. */
    SIZES_BAD(true),
    /** Something a stat can't be called. */
    STAT_BAD_NAME(true),
    /** Stats that need each other. */
    STAT_LOOP(true),
    /** A property nothing uses. */
    STAT_UNKNOWN(false),
    /** A stat that doesn't go down, or doesn't exist. */
    POOL_UNKNOWN(true),
    /** A formula that isn't one. */
    FORMULA_BAD(true),
    /** A name in a formula that means nothing there. */
    FORMULA_NAME(true),
    /** A check that may not say how it went. */
    CHECK_NO_DEFAULT(true),
    /** A check for skills that an action uses. */
    ACTION_SKILL_CHECK(true),
    /** A check for skills that asks about people or things. */
    SKILLS_CHECK(true),
    /** Skills without something that all of them need. */
    SKILLS_LACK(true),
    /** A skill called like a stat. */
    SKILL_IS_STAT(true),
    /** A skill that there isn't. */
    SKILL_UNKNOWN(true),
    /** An outcome for a degree a check doesn't have. */
    DEGREE_UNKNOWN(true),
    /** Outcomes where an action doesn't look for them. */
    ACTION_OUTCOMES(true),
    /** An action nobody can ever do. */
    ACTION_TOO_DEAR(true),
    /** An action that is offered somewhere there is no such place. */
    ACTION_MENU(true),
    /** A rule that isn't written as fields. */
    RULE_NOT_FIELDS(true),
    /** A rule that nothing, or several things, set off. */
    TRIGGER_BAD(true),
    /** A rule about a thing that isn't on any map. */
    RULE_THING(true),
    /** An effect that does nothing or several things. */
    EFFECT_ONE(true),
    /** An effect on something that can't be a target. */
    EFFECT_TO(true),
    /** An action that is unclear about whether one can do it to oneself. */
    ACTION_SELF(true),
    /** An action whose patient and instrument can't be told apart in a sentence. */
    ACTION_SAID(true),
    /** Something a language can't be read from. */
    LANGUAGE_BAD(true),
    /** Words in a language without a grammar. */
    LANGUAGE_MISSING(false),
    /** An action there is no way to say. */
    VERB_MISSING(false),
    /** A group of states nobody declares. */
    STATES_UNKNOWN(true),
    /** A product no material has. */
    PRODUCT_UNKNOWN(true),
    /** Something that can't be made in play. */
    PRODUCT_NOT_MADE(true),
    /** Two rules, and nothing says which goes first. */
    RULES_CLASH(false),
    /** A rule nothing sets off. */
    RULE_NEVER(false),
    /** Something is done to things and nothing comes of it. */
    APPLY_UNANSWERED(false),
    /** A message nobody wrote. */
    MESSAGE_MISSING(false),
    /** A message no rule says. */
    MESSAGE_UNUSED(false),
    /** The game says something nobody wrote. */
    GAME_MESSAGE_MISSING(false),
    /** A hole in a line that nothing goes into. */
    LINE_HOLE(false),
    /** A kind of text the ruleset doesn't have. */
    TEXT_UNKNOWN(false),
    /** An item without a text it needs. */
    TEXT_MISSING(false),
    /** Something the rules know about things that can't be said. */
    INFO_MISSING(false),
    /** A way to say something the rules don't know. */
    INFO_UNUSED(false),
    /** Something to do that has no name. */
    LABEL_MISSING(false),
    /** A name for something nobody can do. */
    LABEL_UNUSED(false),

    /** A conversation that can't be used as it is written. */
    DIALOG_BAD(true),
    /** Something in a conversation that is probably a mistake. */
    DIALOG_ODD(false),
    /** Two conversations with the same person. */
    DIALOG_TWICE(false),
    /** Someone in a conversation who isn't anybody. */
    TALK_NOBODY(true),
    /** Something a memory can't be called. */
    TALK_NAME(true),
    /** Words for a conversation or a quest there isn't. */
    TALK_UNUSED(false),
    /** Something to remember that isn't written as fields. */
    MEMORY_NOT_FIELDS(true),
    /** Someone is asked about what isn't theirs to remember. */
    MEMORY_WHOSE(true),
    /** Something a step of a quest can't be called. */
    QUEST_STEP(true),
    /** A quest isn't written with a state. */
    QUEST_NOT_WRITTEN(true),
    /** A state a quest doesn't have. */
    QUEST_STATE(true),
    /** A quest is to be forgotten. */
    QUEST_BACK(true),
    /** A state of a quest that nothing gets it to. */
    QUEST_UNSET(false),
    /** A quest without some of its texts. */
    QUEST_WORDS_MISSING(false),
    /** Someone a quest introduces who has no name to be known by. */
    INTRODUCED_NAMELESS(false),
    /** Something to give that isn't an item. */
    GIVE_NOT_ITEM(true),
    /** Something is to change hands, but not into anyone's. */
    MOVE_WHERE(true),
    /** There is no smallest coin. */
    MONEY_COINS(true),
    /** Money is asked for, but there is none. */
    MONEY_NONE(true),
    /** People are to fight, but nothing says how. */
    FIGHT_NO_ATTACK(true),
    /** A conversation opens a trade, but nobody trades. */
    TRADE_NONE(true),
    /** The words for what people think of each other aren't in order. */
    ATTITUDE_ORDER(true),
    /** A manner that comes after one that always fits. */
    MANNER_HIDES(false),
    /** A voice for someone there isn't. */
    VOICE_NOBODY(false),
    /** A pool there isn't. */
    TALK_POOL_UNKNOWN(false),
    /** Something people can be asked about that a menu can't name. */
    TOPIC_NAMELESS(false),
    /** Something to remark on that isn't written as fields. */
    BARK_NOT_FIELDS(true),
    /** The game can't find that to talk about. */
    USE_UNKNOWN(true),
    /** What sets off a remark isn't one thing. */
    BARK_TRIGGER(true),
    /** A remark nobody wrote. */
    BARK_WORDLESS(false),
    /** Someone minds something, but has no such line for it. */
    WATCH_LINE(true),
    /** A script that can't be run. */
    SCRIPT_BAD(true),
    /** A script isn't written with a label. */
    SCRIPT_NOT_WRITTEN(true),
    /** A label a script doesn't have. */
    SCRIPT_LABEL(true),
    /** A map nobody can get to. */
    MAP_UNREACHABLE(false),
    /** An area without any floor. */
    AREA_NO_FLOOR(true),
    /** An area that goes past the floor. */
    AREA_PAST_FLOOR(false),
    /** Rooms that share a wall of different kinds. */
    WALLS_DIFFER(false),
    /** An opening that isn't on a wall. */
    OPENING_OFF_WALL(true),
    /** An opening that goes past its wall. */
    OPENING_TOO_WIDE(true),
    /** An opening that goes over its wall. */
    OPENING_TOO_HIGH(true),
    /** Two openings in one place. */
    OPENINGS_OVERLAP(true),
    /** A thing outside any floor. */
    THING_NO_FLOOR(false),
    /** A thing that stands in a wall. */
    THING_IN_WALL(false),
    /** Two things in one place. */
    THINGS_OVERLAP(false),
    /** A thing that goes through the ceiling. */
    THING_IN_CEILING(false),
    /** A thing past the edge of what it is on. */
    THING_HANGS_OFF(false),
    /** A ruleset with a place or a person in it. */
    RULESET_SETTING(false),
    /** Something without a name. */
    NAME_MISSING(false),
    /** A name for something that doesn't exist. */
    NAME_UNUSED(false),
    /** A description needs a fact nobody declares. */
    FACT_UNKNOWN(true),
    /** A line that can never be chosen. */
    LINE_NEVER(false),
    /** A line that needs a state its thing can't have. */
    LINE_NOT_FOR(false),
    /** A pool where no line always fits. */
    POOL_NO_DEFAULT(true),
    /** A description of something that doesn't exist. */
    POOL_UNUSED(false),
    /** A pool without a note for translators. */
    POOL_NO_NOTE(false),
    /** A look for something that doesn't exist. */
    LOOK_UNUSED(false),
    /** A look with a model and a drawing, or neither. */
    LOOK_ONE_OF(true),
    /** A line that isn't text or fields. */
    LINE_BAD(true),
    /** A state without a remark. */
    REMARK_MISSING(false),
    /** A playthrough that changes when it is saved and loaded. */
    SAVE_DIFFERS(true),
    /** A file that isn't a save. */
    SAVE_UNREADABLE(true),
    /** A save from a newer game. */
    SAVE_NEWER(true),
    /** A save from a version of a pack that can't be loaded. */
    SAVE_PACK_VERSION(true),
    /** An effect that moves something nowhere. */
    MOVE_BAD(true),
    /** An action that moves its instrument, but works without one. */
    MOVE_NO_INSTRUMENT(true),
    /** Something a save changed that is no longer in the pack. */
    SAVE_THING_GONE(false),
    /** A state a save has that no longer exists. */
    SAVE_STATE_GONE(false),
    /** A pool a save has that no longer exists. */
    SAVE_POOL_GONE(false),
    /** What something was on no longer exists. */
    SAVE_HOLDER_GONE(false),
    /** A map a save has that no longer exists. */
    SAVE_MAP_GONE(false);

    /**
     * Whether it keeps the pack from being used.
     *
     * @return True for an error, false for a warning.
     */
    private final boolean error;
}
