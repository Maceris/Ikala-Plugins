package com.ikalagaming.rpg.network;

/** Why a player isn't in a game over a network, or no longer is. Each game puts it into words. */
public enum Parting {
    /** Nobody answers there. */
    NO_ANSWER,
    /** The host didn't prove who it is. */
    HOST_UNPROVEN,
    /** The host has another key than the last time, so it may be someone else. */
    HOST_KEY_CHANGED,
    /** The connection ended, whether somebody quit or it broke. */
    LOST,
    /** The two games are of versions that don't understand each other. */
    OTHER_GAME_VERSION,
    /** The player didn't prove who they are. */
    PLAYER_UNPROVEN,
    /** The host asks for a password, and the player gave none. */
    PASSWORD_NEEDED,
    /** The player gave another password than the host's. */
    PASSWORD_WRONG,
    /** Nobody can be called that. */
    NAME_BAD,
    /** Someone else in the game is called that. */
    NAME_TAKEN,
    /** One can't play what the player asked to. */
    CHARACTER_BAD,
    /** There is nowhere left to put another character. */
    NO_ROOM,
    /** The same player joined again, from here or elsewhere. */
    JOINED_AGAIN,
    /** Something went wrong on the host's side. */
    HOST_FAILED,
    /** The host doesn't want the player in the game. */
    SENT_AWAY
}
