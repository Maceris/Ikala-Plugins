# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Noticing when files with conversations are saved while a game with them is played, and reading them again (`ChangedTalks`)
- Hiding (`hiding.yml`), people who mind someone being somewhere (`watches`), which way someone looks and how far they see, with checks
- What people think of each other (`manners.yml`), which formulas about people can ask for
- Shared words (`lang/*/pools`), a person's own (`lang/*/voices`), and facts that decide between them
- What anyone can be asked about (`topics.yml`), and remarks people make unasked (`barks`), with checks
- Trading by a ruleset's `trade.yml`, with commands for it, and conversations that lead to it (`trade`)
- Money (`info.yml`), prices, giving, handing over, paying, starting fights and running scripts in conversations, with checks
- Asking before packs from the player's Home may run scripts (`TrustedPacks`)
- Skills (`skills.yml`), as stats and with one check for all of them, and replies in conversations that take one
- Learning what people are called, from lines (`introduce`) and quests (`introduces`)
- Commands for talking to someone and for telling the quests, and the messages of conversations
- Putting conversations and quests into words
- Conversations, quests and what can be remembered, as files (`dialogs`, `quests`, `memory.yml`), with checks and `packs talk` to show one
- The folder with saves, which keeps the newest quick saves and automatic ones of a playthrough (`SaveFolder`)
- Checks that wait for the player to roll (`asked`), named bonuses (`adds`), and what is in the hotbar (`bar`, `use`)
- Commands for ending one's own turn or all of them, taking that back, and rolling the dice
- Packs: rulesets, campaigns and expansions as folders of YAML, with what they need and overrides
- Maps of rooms, ground and things, joined by links
- The state of a playthrough, and saves that keep what differs from the maps
- A tool that checks packs and draws maps
- How time and moving work, from a ruleset's `turns.yml`
- Messages between a server and its players, as bytes
- Saves and states can hold more than what is on the maps
- Rules as data: numbers of things from their material and size, formulas with dice, checks, actions, and what comes of them
- Actions that need something to be true or in hand, and that move things: taking, dropping, giving, and containers
- Rules for each round something is in a state, for walking into things, and effects on what is on, in or around a thing
- Actions that take several rounds, that take some of a round's walking, and that one does to oneself
- States that slow creatures down or leave them helpless
- Pools such as hit points, which go down and are saved
- What players type, understood with the words of every pack, `packs explain` to see how, and what speaks against a meaning in words
- Which part of a sentence the things in an action are (`said`)
- What the game says, in words: messages, looking at things and maps, with remarks about their state
- Texts and facts about things that a ruleset declares, cards that have all of them, and `packs card` to show one
- Checks for missing texts, messages and ways to say facts, and for holes in lines that nothing goes into
- Packs can rename the things of packs they need, and say their messages in another way
- What someone reads who comes to a map or looks around, texts for things nobody has moved, and `packs look` to show it
- Ways to say what isn't an action of the rules: looking, walking, turns, pausing and saving
- Areas and ways to other maps as something to talk about, and proper names for one's own party
- Wording for questions about what was typed, and what is on or in a thing one looks at
- Whom one plays in a campaign (`start.party`)
- Messages for joining a game over a network, how they travel, and the name in players' keys
- Comparing packs with those of a game elsewhere
- Passwords for joining, which are proven instead of sent
- Looks: which models, drawings, paints and lights things have in each state, from a pack's `looks` and `art`
