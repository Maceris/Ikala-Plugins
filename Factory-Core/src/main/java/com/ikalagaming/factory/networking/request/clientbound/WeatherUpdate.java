package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.world.Weather;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The world's weather (see {@link Weather}): its seed, any weather a command forced, and which
 * biomes get snow or nothing when it rains. Sent when a player joins and when a command changes the
 * weather; between updates the client works the weather out from the clock on its own.
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WeatherUpdate implements Request {
    /** The weather's seed, see {@link Weather#seedFor}. */
    private long seed;

    /** Whether weather is forced. */
    private boolean forced;

    /** The forced storminess, if forced. */
    private double forcedStorminess;

    /** When forced weather starts, in ticks. */
    private long forcedFrom;

    /** When forced weather ends, in ticks. */
    private long forcedUntil;

    /** The biomes where snow falls instead of rain. */
    private List<String> snowy = new ArrayList<>();

    /** The biomes where nothing falls. */
    private List<String> dry = new ArrayList<>();

    /**
     * An update for a world's weather.
     *
     * @param weather The weather.
     * @param climates What falls where.
     * @return The update.
     */
    public static WeatherUpdate of(@NonNull Weather weather, Weather.@NonNull Climates climates) {
        final Weather.Forced held = weather.forced();
        return new WeatherUpdate(
                weather.seed(),
                held != null,
                held == null ? 0 : held.storminess(),
                held == null ? 0 : held.from(),
                held == null ? 0 : held.until(),
                new ArrayList<>(climates.snowy()),
                new ArrayList<>(climates.dry()));
    }

    /**
     * The weather this describes.
     *
     * @return The weather.
     */
    public Weather weather() {
        return new Weather(
                seed,
                forced ? new Weather.Forced(forcedStorminess, forcedFrom, forcedUntil) : null);
    }

    /**
     * What falls where.
     *
     * @return The climates.
     */
    public Weather.Climates climates() {
        return Weather.Climates.of(snowy, dry);
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
