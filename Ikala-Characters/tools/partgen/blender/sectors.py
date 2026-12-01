"""The four sides round a body slot that body parts' standoffs and layers' form targets are split
into, so a lump on one side of a limb pushes clothing out on that side only.

The sides are named anatomically, round the slot's long axis:
- ventral and dorsal: the side facing the body's front and the one facing its back; for a foot,
  whose long axis runs forward, the sole and the top.
- lateral and medial for a slot with a mirrored twin, like an arm: away from the body's middle
  plane and toward it. On an arm in the rest A pose, lateral is its top and medial its underside.
- left and right for a slot on the middle line, like the torso: the character's own.

A slot's long axis is the way its skin spreads most, except a slot on the middle line, whose axis
is up. Each direction is turned square to the axis (and to the ventral one), so the sides split
each ring round the slot into quarters.

Blender space: Z up, the body facing -Y, its left at +X. Plain numpy, so it runs outside Blender.
"""

import numpy as np

# The sides' names (see BodyPlan.java's side constants)
VENTRAL = "ventral"
DORSAL = "dorsal"
LATERAL = "lateral"
MEDIAL = "medial"
LEFT = "left"
RIGHT = "right"
# Joins a slot and a side in a target's or standoff's key, like "lowerArm.L:lateral"
SEPARATOR = ":"
# The body's front, up and left in Blender space
FRONT = np.array([0.0, -1.0, 0.0])
UP = np.array([0.0, 0.0, 1.0])
BODY_LEFT = np.array([1.0, 0.0, 0.0])
# A slot whose long axis runs this near the front, like a foot, takes the sole as its ventral side
ALONG_FRONT = 0.8


def side_names(paired):
    """A slot's sides in order: the ventral one, its opposite, the other pair's first and
    opposite."""
    return [VENTRAL, DORSAL] + ([LATERAL, MEDIAL] if paired else [LEFT, RIGHT])


def flat(direction, *off):
    """A direction with its parts along some unit directions taken out, of length 1."""
    for d in off:
        direction = direction - (direction @ d) * d
    return direction / max(np.linalg.norm(direction), 1e-9)


def frame(points, paired):
    """A slot's frame from its skin's points: its middle, long axis, ventral direction, the
    direction of the third side in side_names (lateral or left) and whether it is paired."""
    middle = points.mean(0)
    if paired:
        axis = np.linalg.svd(points - middle, full_matrices=False)[2][0]
    else:
        axis = UP
    ventral = flat(-UP if abs(axis @ FRONT) > ALONG_FRONT else FRONT, axis)
    if paired:
        # Away from the body's middle plane, x = 0, and up: on a leg the axis takes up out, and
        # on an arm held straight out, whose axis takes out, the lateral side is its top
        out = np.sign(middle[0]) * BODY_LEFT if middle[0] != 0 else BODY_LEFT
        third = flat(out + UP, axis, ventral)
    else:
        third = flat(BODY_LEFT, axis, ventral)
    return {"middle": middle, "axis": axis, "ventral": ventral, "third": third, "paired": paired}


def weights(points, slot_frame):
    """How much each side owns each point, in side_names order: the squared share of the point's
    offset across the axis lying that way, so the four add up to 1 and ease smoothly from one side
    to the next. A point on the axis is shared evenly."""
    offset = points - slot_frame["middle"]
    across = offset - np.outer(offset @ slot_frame["axis"], slot_frame["axis"])
    x = across @ slot_frame["ventral"]
    y = across @ slot_frame["third"]
    total = x * x + y * y
    even = total < 1e-12
    total = np.where(even, 1.0, total)
    found = np.stack([np.maximum(x, 0) ** 2, np.maximum(-x, 0) ** 2,
                      np.maximum(y, 0) ** 2, np.maximum(-y, 0) ** 2], axis=1) / total[:, None]
    found[even] = 0.25
    return found


def nearest_side(points, slot_frame):
    """The side each point lies most toward, as an index into side_names."""
    return np.argmax(weights(points, slot_frame), axis=1)


def key(slot, side):
    """A slot's side's key, like "lowerArm.L:lateral"."""
    return slot + SEPARATOR + side


def check():
    """Checks the frames on simple shapes; run as a script."""
    ring = np.array([[np.cos(a), np.sin(a), z] for a in np.linspace(0, 2 * np.pi, 16, False)
                     for z in (0.0, 1.0, 2.0)]) * [0.1, 0.1, 1]
    # A slot on the middle line, like a torso: its front is -Y and its left +X
    torso = frame(ring, False)
    assert np.allclose(torso["ventral"], FRONT) and np.allclose(torso["third"], BODY_LEFT)
    w = weights(np.array([[0, -0.1, 1], [0.1, 0, 1], [0, 0, 1]]), torso)
    assert np.allclose(w[0], [1, 0, 0, 0]) and np.allclose(w[1], [0, 0, 1, 0])
    assert np.allclose(w[2], 0.25)
    assert np.allclose(weights(ring, torso).sum(1), 1)
    # A right arm hanging out at -X: lateral is away from the body's middle, up and out
    arm = ring @ np.array([[0, 0, -1], [0, 1, 0], [1, 0, 0]]).T * 0.3 + [-0.5, 0, 1.4]
    arm_frame = frame(arm, True)
    assert abs(arm_frame["axis"][0]) > 0.99
    assert np.allclose(arm_frame["ventral"], FRONT, atol=1e-6)
    assert arm_frame["third"][2] > 0.99
    # A left leg: lateral is +X
    leg = ring + [0.1, 0, 0]
    assert np.allclose(frame(leg, True)["third"], BODY_LEFT, atol=1e-6)
    # A foot, its long axis forward: ventral is the sole
    foot = ring[:, [0, 2, 1]] * [1, -0.1, 1]
    assert np.allclose(frame(foot, True)["ventral"], -UP, atol=1e-6)
    print("sectors: checks passed")


if __name__ == "__main__":
    check()
