# Ikala-Music

Composes music while it plays, and plays it through Ikala-Audio. Nothing plays until something asks for it.

The music is never planned to the end. At each phrase it looks at what is playing, what is wanted and what the
listener has heard, and decides what comes next. A big change in what is wanted cuts the phrase short and changes the
layers from the next bar.

```java
MusicPlugin.getPlayer().ifPresent(player -> {
    player.changeTarget(old -> new Target("techno", 8, 4, false)); // genre, energy, tension, silent
    player.setPlaying(true);
});
```

The asset editor has a panel for trying it: **Windows > Music**.

## Scripts and the console

Scripts get a `music` global. The console command `music` does the common ones, like `music play techno`.

| Call | Does |
| --- | --- |
| `play()`, `stop()` | Play or pause |
| `genre(id)`, `genres()` | Change genre, or list the IDs |
| `energy(0-10)`, `tension(0-10)` | How much is going on, and how unsettled it is |
| `silence(true)` | Fade the parts out one by one and stop, until set back to false |
| `way(name)` | How genres change: `auto`, `morph`, `bridge`, `crossfade`, `segue` or `cut` |
| `seed(number)` | Start over. The same seed and changes give the same music |
| `newTheme()` | Move on to a new theme soon |
| `reload()` | Read the genre files again, returning any mistakes |
| `status()` | A line about what is playing |
| `rate(name)` | Note how the last change of genre sounded: `seamless`, `fine` or `forced` |
| `render(file, seconds)` | Record to a WAV file, faster than real time |
| `renderChange(file, from, to, energy, before, after)` | Record a change of genre, to compare ways |

Recordings and `ratings.csv` go in the `music` folder of the app's home.

## Genres

Each genre is a file in `src/main/resources/music/genres`, with instruments in `instruments.yml` and chord habits in
`harmony.yml`. Files of the same name in the home folder's `music/genres` replace them, and new genres can be added
there. The panel's **Copy to edit** puts copies there, and **Reload** picks up changes without stopping the music.

```yaml
name: Techno
family: loop                 # loop, song, theme, solo or process
tempo: [126, 144]
scales: [dorian, minor]      # brightest first; tension moves along the list
harmony: vamp                # chord odds from harmony.yml
parts:
  # Plays while the energy is in its range, by a style and a rhythm
  kick: {patch: kick_hard, style: pattern, energy: [1.5, 10], level: 1,
         patterns: [{energy: 3, grid: "x...x...x...x..."}]}
```

| A genre's setting | Does |
| --- | --- |
| `forms` | Chord sequences to go round, a chord a bar, like `"1 4 1 1 4 4 1 1 5 4 1 5"` |
| `borrowing` | `none`, `blues` (chords are dominant sevenths) or `classical` (chords pull to the next, even in minor) |
| `cadence` | Phrases pause halfway on the fifth chord and end at home |
| `volume` | Decibels to turn the whole genre up or down, so that all are equally loud at the same energy |
| `modulates` | New themes may arrive in a neighboring key; old ones return in the first key |
| `expression` | How far players bend the tempo and swell through a phrase, from 0 to 1 |

In a rhythm, `x` is a hit, `X` a loud one, `o` a quiet one played now and then, `a` a hit on the part's `alt` instrument,
and `.` a rest. Rhythms are starting points: a step or two changes each phrase.

| A part's setting | Does |
| --- | --- |
| `style` | Bass: `root`, `offbeat`, `eighths`, `rumble`, `riff`, `kick`, `walk`, `boogie`, `line`, `long` or `held`. Keys and arp: `picked`, `stabs`, `updown`, `repeated` (a string section bowing each note for a beat), `riff`, `drops`, `interlock`, `backing` (a second guitar ringing over the first), `shuffle`, `accompany` (a pianist's left hand), `runs`, `voice` (one player of a group) or `answer` (fills the holes between licks). Lead: `motif`, `sung` (held notes, some slid into), or `lick` with a form. Kick: `timpani` plays the home note and its fifth, and makes the whole band swell and roll into a lift. Snare: `field` only plays in those rolls and where they land |
| `alt` | A second instrument for steps marked `a`, such as an open hat or a muted guitar. A lead passes its tune to it now and then, and both play when it is loud |
| `ring` | How much a piano's other strings ring along, from 0 to 1 |
| `amp` | Sends the whole part through a guitar amplifier, this hard. Chords growl because their notes distort together |
| `duck` | How far the part drops when the kick hits, from 0 to 1 |
| `level`, `pan`, `reverb`, `delay` | Where it sits in the sound |

## How music moves

- **Layers.** Every part has its own level and filter. New ones fade in over a few bars while opening up, and old ones fade
  out, so during a blend two versions of a part can play at once. Kick and bass swap in one go, since two of either is mud.
- **Sections.** Each phrase is a groove, a lift (a chorus or a drop) or a breakdown, chosen from what came before.
- **Slow movement.** Filters open and close over 16 to 48 bars, each layer at its own pace. Rhythms and riffs drift.
- **Forms.** A blues keeps its place in its twelve bars whatever else changes, and new licks wait for the next time round.
- **Rests.** After a few minutes parts leave one by one and there is a short silence. Music comes back quietly and builds.

## Layout

| Package | Holds |
| --- | --- |
| `theory` | Scales and chords |
| `genre` | Genre files |
| `compose` | Choosing phrases, chords, themes, layers and notes. No sound |
| `synth` | Turning notes into sound |
| `play` | Running both together, live or into a file |

## Credits

The overtones of strings, oboe and horn in `spectra.yml` are from SHARC by Gregory Sandell, by way of the
[sharc-timbre](https://hackage.haskell.org/package/sharc-timbre) package by Anton Kholomiov, under the BSD 3-Clause
License in `licenses/sharc-timbre.txt`. The harmonica's were measured
from recordings in the [Versilian Community Sample Library](https://github.com/sgossner/VCSL), which is in the public
domain. The file names its other sources.
