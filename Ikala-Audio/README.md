# Ikala-Audio

Plays audio for other plugins, and mixes it. It knows nothing about what the sound is: music, effects and
interface sounds all reach it as streams of samples, on channels each plugin claims for its own purposes.

```java
AudioPlugin.getMixer().ifPresent(mixer -> {
    // As many as this plugin needs; it remembers which is for what
    List<AudioChannel> channels = mixer.claimChannels(plugin, SoundKind.values().length);
    AudioChannel weather = channels.get(SoundKind.WEATHER.ordinal());
    weather.setGain(0.5f);

    AudioStream stream = mixer.open(plugin, weather, AudioMixer.SAMPLE_RATE / 5);
    stream.write(samples, frames); // interleaved stereo floats at 48 kHz
});
```

- `write` never waits. It takes what fits and returns how much, so the writer decides how far ahead to run.
- `finish` says a pause is meant, so running dry isn't counted as a gap.
- Any number of streams can share a channel. Each channel has a volume of its own, under a master volume.
- There are `AudioMixer.MAX_CHANNELS` channels for all plugins together. Claiming more than are free fails.
- Plugins should close their channels when disabled, which closes the streams on them. What a plugin leaves open is
  closed soon after it unloads.
- The mix bends near full scale rather than clipping.
- Sound goes to the system's default output, through the support that comes with Java. With no output, or with
  `-Dikala.audio=false`, it runs in real time and plays nothing.

Not here yet: reading sound files, 3D sounds, sound events, choosing an output device, and an options screen.
