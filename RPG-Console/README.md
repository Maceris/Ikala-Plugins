# RPG-Console

Plays the RPG in a plain console, with the server in the same process or on another computer. It needs no graphics.

In the RPG's repository, `bin/play` starts it. `bin/play --help` shows the options, and typing `help` in the game tells what to
do. Games are saved in the `saves` folder of the game's Home. A new game gets a name of its own, so it never replaces
another one's save.

`--host` lets others join, and `--join` joins them. The player's secret is in the Home's `identity/identity.key`, the keys of
hosts they joined in `known_hosts.kvt`, and the host's own key in `host`. To try both on one computer, give each a Home of its own
with `JAVA_TOOL_OPTIONS=-Dikala.home=<folder>`. `-Dikala.net.packetLoss=0.1` loses a tenth of all packets.

`Play` is what starts, and must not log, since it decides where the log files go. `Console` does the rest: it finds the packs,
starts or loads the game, and passes lines between the console and RPG-Client's `TextPlayer`.
