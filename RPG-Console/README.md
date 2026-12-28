# RPG-Console

Plays the RPG in a plain console, with the server in the same process. It needs no graphics.

In the RPG's repository, `bin/play` starts it. `bin/play --help` shows the options, and typing `help` in the game tells what to
do. Games are saved in the `saves` folder of the game's Home. A new game gets a name of its own, so it never replaces
another one's save.

`Play` is what starts, and must not log, since it decides where the log files go. `Console` does the rest: it finds the packs,
starts or loads the game, and passes lines between the console and RPG-Client's `TextPlayer`.
