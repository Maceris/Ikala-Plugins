package com.ikalagaming.rpg.server;

import com.ikalagaming.ecs.ComponentType;

/** What the server keeps beside the state of the maps. Snapshots have it too. */
final class Parts {

    /** Who is in charge of a character. Having one is what makes it part of the party. */
    static final ComponentType<Control> CONTROL =
            ComponentType.simulated("rpg:control", Control.class);

    /** What a character has to do. */
    static final ComponentType<Orders> ORDERS = ComponentType.simulated("rpg:orders", Orders.class);

    /** What a character knows. */
    static final ComponentType<Knowledge> KNOWLEDGE =
            ComponentType.simulated("rpg:knowledge", Knowledge.class);

    /** That a character takes turns. */
    static final ComponentType<InTurns> IN_TURNS =
            ComponentType.simulated("rpg:in_turns", InTurns.class);

    /** That a creature can't do the next thing yet. */
    static final ComponentType<Rest> REST = ComponentType.simulated("rpg:rest", Rest.class);

    /** What a creature has begun and not finished. */
    static final ComponentType<Work> WORK = ComponentType.simulated("rpg:work", Work.class);

    /** That a character waits for its player to roll. */
    static final ComponentType<Rolling> ROLLING =
            ComponentType.simulated("rpg:rolling", Rolling.class);

    /** How long a thing has been in its states. */
    static final ComponentType<Clocks> CLOCKS = ComponentType.simulated("rpg:clocks", Clocks.class);

    /** Where the dice are. */
    static final ComponentType<Rolls> ROLLS = ComponentType.simulated("rpg:rolls", Rolls.class);

    /** What there is one of. */
    static final ComponentType<Session> SESSION =
            ComponentType.simulated("rpg:session", Session.class);

    /** Who has ever joined over a network. */
    static final ComponentType<Accounts> ACCOUNTS =
            ComponentType.simulated("rpg:accounts", Accounts.class);

    /** What someone thinks of others. */
    static final ComponentType<Attitudes> ATTITUDES =
            ComponentType.simulated("rpg:attitudes", Attitudes.class);

    /** What someone said without being spoken to. */
    static final ComponentType<Remarks> REMARKS =
            ComponentType.simulated("rpg:remarks", Remarks.class);

    /** What only one character remembers. */
    static final ComponentType<Memory> MEMORY = ComponentType.simulated("rpg:memory", Memory.class);

    /** What everyone remembers together. */
    static final ComponentType<Memory> STORY = ComponentType.simulated("rpg:story", Memory.class);

    /** The conversation a character has. */
    static final ComponentType<Talk> TALK = ComponentType.simulated("rpg:talk", Talk.class);

    /** Whom a character trades with. */
    static final ComponentType<Bargain> BARGAIN =
            ComponentType.simulated("rpg:bargain", Bargain.class);

    /** How much money someone has, if that isn't what they started with. */
    static final ComponentType<Purse> MONEY = ComponentType.simulated("rpg:money", Purse.class);

    /** What someone who minds the party being somewhere has noticed. */
    static final ComponentType<Guard> GUARD = ComponentType.simulated("rpg:guard", Guard.class);

    /** That a creature attacks someone. */
    static final ComponentType<Foe> FOE = ComponentType.simulated("rpg:foe", Foe.class);

    /** The scripts that run. */
    static final ComponentType<Running.All> SCRIPTS =
            ComponentType.simulated("rpg:scripts", Running.All.class);

    /** The encounters. */
    static final ComponentType<Encounters> ENCOUNTERS =
            ComponentType.simulated("rpg:encounters", Encounters.class);

    private Parts() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
