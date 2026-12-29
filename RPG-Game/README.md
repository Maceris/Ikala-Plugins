# RPG-Game

Plays the RPG in a window. RPG-Server runs the game and RPG-Client shows it, both in this process. The two never use each
other, so this brings them together, and does little else.

In the RPG's repository, `bin/game [campaign]` starts it, and `bin/look <map>` shows a map as its file has it, with everything
on it known. The options are:

| Java option | Is |
| --- | --- |
| `rpg.play` | The campaign to play, such as `test_world` |
| `rpg.look` | A map to look at instead, such as `test_world:fire`. Nothing moves, as there is no server |
| `rpg.look.at` | A place on the map in meters, such as `6.5,1.8`, for pictures close to it |
| `rpg.pictures` | A folder to save pictures to, of the start of the campaign, or of the map. `all` instead of a map takes them of every map of `rpg.play`. The game stops afterwards |

Without the first two, nothing happens. With `-Dikala.headless=1920x1080`, pictures need no window.
