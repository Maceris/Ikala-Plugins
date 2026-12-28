package com.ikalagaming.characters.registry;

import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.GltfImporter;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes a rig's rest skeleton into its definition file, taken from a glTF file of a body on the
 * rig, like the male mannequin. Rests are rig data, so this runs by hand when the reference body's
 * bones move, not when characters are built.
 *
 * @author Ches Burks
 */
public final class RigRests {
    /**
     * A bone on one line of a rig file, as the rig files write them: its name, the rest of its
     * fields, an old rest if it has one, and a trailing comma.
     */
    private static final Pattern BONE_LINE =
            Pattern.compile(
                    "^(\\s*\\{\"name\": \"([^\"]+)\"(?:, \"(?!rest\")[^\"]+\": \"[^\"]*\")*)"
                            + "(?:, \"rest\": \\[[^\\]]*\\])?(\\},?)\\s*$");

    /** How many decimal places a rest number keeps: micrometers, and rotations to match. */
    private static final int PLACES = 6;

    /** The private constructor so this utility class isn't instantiated. */
    private RigRests() {}

    /**
     * A rig file's lines with each bone's rest set to the one given.
     *
     * @param lines The rig file's lines, each bone on a line of its own.
     * @param rest Rest transforms by bone name, which must cover every bone in the file.
     * @return The new lines.
     * @throws IllegalArgumentException If a bone has no rest.
     */
    public static List<String> withRest(
            @NonNull List<String> lines, @NonNull Map<String, Skeleton.Rest> rest) {
        List<String> out = new ArrayList<>(lines.size());
        int bones = 0;
        for (String line : lines) {
            Matcher matcher = BONE_LINE.matcher(line);
            if (!matcher.matches()) {
                out.add(line);
                continue;
            }
            Skeleton.Rest transform = rest.get(matcher.group(2));
            if (transform == null) {
                throw new IllegalArgumentException(
                        "The body has no bone named " + matcher.group(2));
            }
            ++bones;
            Vector3fc t = transform.translation();
            Quaternionfc r = transform.rotation();
            float[] numbers = {t.x(), t.y(), t.z(), r.x(), r.y(), r.z(), r.w()};
            StringBuilder text = new StringBuilder(matcher.group(1)).append(", \"");
            text.append(Rig.Bone.FIELD_REST).append("\": [");
            for (int i = 0; i < numbers.length; ++i) {
                text.append(i == 0 ? "" : ", ").append(number(numbers[i]));
            }
            out.add(text.append(']').append(matcher.group(3)).toString());
        }
        if (bones == 0) {
            throw new IllegalArgumentException("No bones were found, one to a line");
        }
        return out;
    }

    /**
     * A rest number as it is written: rounded, with no trailing zeros or negative zero.
     *
     * @param value The number.
     * @return Its text.
     */
    static String number(float value) {
        BigDecimal rounded =
                new BigDecimal(Float.toString(value))
                        .setScale(PLACES, RoundingMode.HALF_EVEN)
                        .stripTrailingZeros();
        return rounded.signum() == 0 ? "0" : rounded.toPlainString();
    }

    /**
     * Write the rest of the body in a glTF file into a rig file.
     *
     * @param args The rig's definition file, then the glTF file.
     * @throws IOException If a file can't be read or written.
     */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("Usage: RigRests <rig.json> <body.glb>");
            System.exit(1);
        }
        Path rig = Path.of(args[0]);
        write(rig, Path.of(args[1]));
        System.out.println("Wrote the rest of " + args[1] + " into " + rig);
    }

    /**
     * Write the rest of the body in a glTF file into a rig file.
     *
     * @param rig The rig's definition file.
     * @param body The glTF file.
     * @throws IOException If a file can't be read or written.
     */
    public static void write(Path rig, Path body) throws IOException {
        Map<String, Skeleton.Rest> rest = GltfImporter.read(body).rest();
        List<String> lines = Files.readAllLines(rig, StandardCharsets.UTF_8);
        String end = System.lineSeparator();
        SafeFiles.write(rig, String.join(end, withRest(lines, rest)) + end);
    }
}
