# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Going on with changed conversations in the middle of a game (`Game.refresh`)
- People who notice characters where they shouldn't be, walk up to them and go back, and characters who hide from them
- Creatures look where they walk, and at whom they talk to
- What people think of characters, in conversations, prices and saves
- Asking anyone about topics, and people who say something unasked
- Trading with someone: what they sell, what they pay, and deals for things and money
- Prices, simple fights and scripts that come of conversations, and what quests were about before
- Rolling for a skill in a conversation, once for the whole party
- Conversations, quests, whose names the party knows and what is remembered, in the game and in saves
- Sending a guest away, holding time while someone who plays alone is in a menu, and an ID for each playthrough
- Characters whose turns end one by one, which can be taken back, and rolls that wait for the player
- Games for several players, who are told only what their characters could know
- Orders for characters: walking around what is in the way, up to things, after others, and to other maps
- Real time, turns that cover only the encounter, and pausing
- Saves at any moment
- Carrying things, and looking into containers from next to them
- Things that happen by themselves as rounds pass, by the clock of the encounter they are in
- Doing things to things by the rules of the packs, with dice that are saved, the same in real time and in turns
- Messages carry a number that decides between ways to say them
- Walking into areas, bringing in the party a campaign starts with, and telling players when the server is up to date
- A loop that runs a game at its own speed (`GameLoop`)
- Hosting: players on other computers can join a running game, and get their characters back by their key (`GameHost`), with a password if the host wants one
### Changed
- A player's characters tell each other where things are, so any of them can be sent to what the player sees
- Turns no longer wait for players who left
