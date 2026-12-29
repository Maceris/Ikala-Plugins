package com.ikalagaming.rpg.network;

import com.ikalagaming.networking.Compression;
import com.ikalagaming.networking.MessageCodec;
import com.ikalagaming.rpg.message.RecordTrees;

import lombok.NonNull;

import java.util.Arrays;
import java.util.Optional;

/**
 * How messages travel: a byte that says how the rest is written, and the rest. It remembers nothing
 * between them, and all have to arrive.
 */
public final class NetCodec implements MessageCodec<NetMessage> {

    /** A message about joining, as {@link RecordTrees} writes it. */
    private static final byte DOOR = 0;

    /** The same, compressed. */
    private static final byte DOOR_COMPRESSED = 1;

    /** The bytes of a {@link NetMessage.Play}. */
    private static final byte PLAY = 2;

    /** The same, compressed. */
    private static final byte PLAY_COMPRESSED = 3;

    @Override
    public byte[] encode(@NonNull NetMessage message) {
        return message instanceof NetMessage.Play(byte[] bytes)
                ? pack(PLAY, PLAY_COMPRESSED, bytes)
                : pack(DOOR, DOOR_COMPRESSED, RecordTrees.toBytes(NetMessage.class, message));
    }

    private static byte[] pack(byte type, byte compressed, byte @NonNull [] bytes) {
        final byte[] out = new byte[1 + bytes.length];
        out[0] = type;
        System.arraycopy(bytes, 0, out, 1, bytes.length);
        return Compression.compress(out, compressed);
    }

    @Override
    public Optional<NetMessage> decode(byte @NonNull [] data, long now) {
        if (data.length == 0) {
            throw new IllegalArgumentException("Empty");
        }
        return Optional.of(
                switch (data[0]) {
                    case DOOR -> door(Arrays.copyOfRange(data, 1, data.length));
                    case DOOR_COMPRESSED -> door(Compression.inflate(data));
                    case PLAY -> new NetMessage.Play(Arrays.copyOfRange(data, 1, data.length));
                    case PLAY_COMPRESSED -> new NetMessage.Play(Compression.inflate(data));
                    default -> throw new IllegalArgumentException("Written in way " + data[0]);
                });
    }

    private static NetMessage door(byte @NonNull [] bytes) {
        return RecordTrees.fromBytes(NetMessage.class, bytes);
    }

    @Override
    public boolean isReliable(@NonNull NetMessage message) {
        return true;
    }

    @Override
    public boolean isStateful(@NonNull NetMessage message) {
        return false;
    }

    @Override
    public boolean isLast(@NonNull NetMessage message) {
        return message instanceof NetMessage.Goodbye;
    }
}
