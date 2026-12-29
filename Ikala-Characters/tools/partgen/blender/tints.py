"""Tint masks: a baked color image's color groups as the channels players recolor."""
import bpy
import os
import numpy as np
import json

import texels


# Tint masks: how much lightness counts against hue when grouping colors, how many texels to
# group from, the mean spread (in Lab units) a group may have, the smallest share of the texels
# a group keeps, how close (in Lab units) two groups may be before they merge, and the lightness
# percentile (give or take TINT_BAND) of a group's colors taken as its color: above the median,
# since generated base colors carry baked shadow, but below highlights like a light brim edge
MASK_CHANNELS = ("r", "g", "b", "a")
TINT_LIGHTNESS = 0.35
TINT_SAMPLE = 20000
TINT_SPREAD = 10.0
TINT_SMALLEST = 0.03
TINT_ALIKE = 12.0
# How far apart, in the same weighted color space, a further group's color must be from every
# other to be kept as a color of its own
TINT_DISTINCT = 24.0
TINT_REFERENCE = 80
TINT_BAND = 5
# Two groups are shades of one color, lit and in shadow, and merge (see shades), when their hues
# lie within TINT_HUE degrees, their chroma against lightness within TINT_SATURATION of each
# other's, as a share of the larger, and neither is grayer than TINT_CHROMA (Lab chroma), each
# group's color taken as its tint is (see group_colors): a monk's orange robe made a dark and a
# light orange group, each tinted flat in hard-edged patches. Grays have no hue, so black felt and
# white trim stay apart, as does brown leather beside orange cloth, 27% apart in chroma against
# lightness. A group's mean color is no good for this: a shaded group's reaches into deep shadow
TINT_HUE = 10.0
TINT_SATURATION = 0.2
TINT_CHROMA = 15.0
# How much of the texture's lightness a tinted group keeps, as a power of its lightness against
# the group's color: 0 makes the tint replace the base color outright, as a design's color is
# meant to (the normal and ORM maps still carry the shape and wear); 1 keeps it all. Generated
# base colors carry baked shading, which kept would leave a recolored crown darker than its brim
TINT_DETAIL = 0.0
# A group holding both colorless and colored texels is two materials alike in lightness and hue,
# like a bear paw's glossy black pads and claws in its dark brown fur, which grouping by color
# (where lightness counts little, see TINT_LIGHTNESS) left one gray group. Its texels with less
# than TINT_COLORLESS chroma against lightness (Lab chroma over lightness, the lightness taken
# as at least TINT_DARKEST so near-black texels don't count as colored) are split off when they
# and those with more than TINT_COLORED each make at least TINT_SPLIT_SHARE of the group, the
# two told apart at TINT_SPLIT. A shaded cloth is colored light and dark, so it has no such two
# parts. The colorless group's light and dark are its look, as a glossy surface's highlights
# are, so it keeps its texture's lightness under its tint (TINT_DETAIL 1): flat, its typical
# color, taken high for baked shadow, turned the paw's black pads gray
TINT_COLORLESS = 0.15
TINT_COLORED = 0.35
TINT_SPLIT = 0.25
TINT_SPLIT_SHARE = 0.2
TINT_DARKEST = 10.0
# Fur's pale, nearly colorless hairs fell on the colorless side one by one and showed as light
# specks in the fur: after a split, each covered texel takes the group most of the covered
# texels within this many texels of it are in
TINT_TIDY = 2
# A painted part, like a head, keeps its light and dark under its tints, and a texel whose hue and
# chroma are more than this far, in Lab units, from what its group's tint makes of it keeps its own
# color, out of the masks: a gray wolf's orange eyes and black nose were one group with its fur,
# and all came out flat gray. Its groups' colors are taken PAINTED_REFERENCE percent up their
# lightness, as nothing under a tint can be lighter than it
PAINTED_APART = 14.0
PAINTED_REFERENCE = 92
# Relative luminance of linear sRGB
LUMINANCE = np.array([0.2126, 0.7152, 0.0722])


def srgb_to_linear(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def linear_to_srgb(c):
    c = np.clip(c, 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def lab(linear):
    """CIE Lab of linear sRGB colors, D65, as an n by 3 array."""
    xyz = linear @ np.array([[0.4124, 0.3576, 0.1805],
                             [0.2126, 0.7152, 0.0722],
                             [0.0193, 0.1192, 0.9505]]).T
    xyz /= np.array([0.9505, 1.0, 1.089])
    f = np.where(xyz > 0.008856, np.cbrt(xyz), 7.787 * xyz + 16 / 116)
    return np.stack([116 * f[:, 1] - 16, 500 * (f[:, 0] - f[:, 1]),
                     200 * (f[:, 1] - f[:, 2])], axis=1)


def kmeans(points, k, rounds=30):
    """Plain k-means with farthest-point starts, so it gives the same groups every run."""
    centers = [points[np.argmin(np.linalg.norm(points - np.median(points, 0), axis=1))]]
    for _ in range(1, k):
        distance = np.min([np.linalg.norm(points - c, axis=1) for c in centers], axis=0)
        centers.append(points[np.argmax(distance)])
    centers = np.array(centers)
    for _ in range(rounds):
        labels = np.argmin(((points[:, None, :] - centers[None]) ** 2).sum(2), axis=1)
        moved = np.array([points[labels == c].mean(0) if (labels == c).any() else centers[c]
                          for c in range(k)])
        if np.allclose(moved, centers, atol=1e-3):
            break
        centers = moved
    return labels, centers


def group_colors(features, labels, count):
    """Each group's color as its tint takes it (see tint_masks), in color_groups' weighted Lab:
    the mean of its colors about TINT_REFERENCE percent of the way up its lightness."""
    out = np.empty((count, features.shape[1]))
    for group in range(count):
        mine = features[labels == group]
        if not len(mine):
            out[group] = 0
            continue
        low, high = np.percentile(mine[:, 0], [TINT_REFERENCE - TINT_BAND,
                                               TINT_REFERENCE + TINT_BAND])
        near = (mine[:, 0] >= low) & (mine[:, 0] <= high)
        out[group] = mine[near].mean(0) if near.any() else mine.mean(0)
    return out


def shades(centers):
    """Which pairs of group colors (in color_groups' weighted Lab) are shades of one color (see
    TINT_HUE), as a symmetric boolean matrix, False on the diagonal."""
    lightness = np.maximum(centers[:, 0] / TINT_LIGHTNESS, 1e-6)
    chroma = np.hypot(centers[:, 1], centers[:, 2])
    hue = np.degrees(np.arctan2(centers[:, 2], centers[:, 1]))
    turn = np.abs((hue[:, None] - hue[None] + 180) % 360 - 180)
    saturation = chroma / lightness
    apart = np.abs(saturation[:, None] - saturation[None]) / np.maximum(
        np.maximum(saturation[:, None], saturation[None]), 1e-6)
    colored = chroma >= TINT_CHROMA
    alike = (turn <= TINT_HUE) & (apart <= TINT_SATURATION) & colored[:, None] & colored[None]
    np.fill_diagonal(alike, False)
    return alike


def color_groups(linear, split_share=TINT_SPLIT_SHARE, smallest=TINT_SMALLEST):
    """Split texel colors into up to four groups a tint can recolor alike. Lightness counts
    less than hue, so the shading across one cloth stays in one group; the fewest groups that
    keep each one tight are used, and groups too small or too alike are merged. A group's
    colorless texels are split off at split_share (see TINT_SPLIT_SHARE), and a group keeps at
    least the smallest share of the texels."""
    features = lab(linear) * np.array([TINT_LIGHTNESS, 1, 1])
    sample = features[:: max(1, len(features) // TINT_SAMPLE)]
    for k in range(1, len(MASK_CHANNELS) + 1):
        labels, centers = kmeans(sample, k)
        spread = np.linalg.norm(sample - centers[labels], axis=1).mean()
        if spread < TINT_SPREAD:
            break
    # A minority color, like a hat's gold trim on black felt, barely moves the average spread,
    # so one more group is kept while it is a color of its own: big enough and far from the rest
    while len(centers) < len(MASK_CHANNELS):
        more_labels, more = kmeans(sample, len(centers) + 1)
        counts = np.bincount(more_labels, minlength=len(more))
        gaps = np.linalg.norm(more[:, None] - more[None], axis=2)
        np.fill_diagonal(gaps, np.inf)
        if counts.min() < smallest * len(sample) or gaps.min() < TINT_DISTINCT:
            break
        labels, centers = more_labels, more
    labels = np.argmin(((features[:, None, :] - centers[None]) ** 2).sum(2), axis=1)
    while len(centers) > 1:
        counts = np.bincount(labels, minlength=len(centers))
        gaps = np.linalg.norm(centers[:, None] - centers[None], axis=2)
        np.fill_diagonal(gaps, np.inf)
        small = np.argmin(counts)
        shaded = shades(group_colors(features, labels, len(centers)))
        into = None
        if counts[small] < smallest * len(labels):
            gone = small
        elif gaps.min() < TINT_ALIKE:
            a, b = np.unravel_index(np.argmin(gaps), gaps.shape)
            gone = a if counts[a] < counts[b] else b
        elif shaded.any():
            a, b = np.unravel_index(np.argmax(np.where(shaded, -gaps, -np.inf)), gaps.shape)
            gone, into = (a, b) if counts[a] < counts[b] else (b, a)
        else:
            break
        gaps[gone, gone] = np.inf
        into = np.argmin(gaps[gone]) if into is None else into
        labels[labels == gone] = into
        keep = [c for c in range(len(centers)) if c != gone]
        centers = centers[keep]
        labels = np.searchsorted(keep, labels)
        centers = np.array([features[labels == c].mean(0) for c in range(len(centers))])
    count, split = len(centers), False
    colorful = saturation(linear)
    for group in range(count):
        if count == len(MASK_CHANNELS):
            break
        members = labels == group
        share = members.sum()
        gray = members & (colorful < TINT_COLORLESS)
        colored = members & (colorful > TINT_COLORED)
        if min(gray.sum(), colored.sum()) >= max(split_share * share,
                                                  smallest * len(labels)):
            labels[members & (colorful < TINT_SPLIT)] = count
            count, split = count + 1, True
    # The biggest group takes the first mask channel
    order = np.argsort(-np.bincount(labels, minlength=count))
    return np.argsort(order)[labels], count, split


def tidied(labels, covered, size, groups):
    """Each covered texel's group, one of the given groups' numbers, as the most of the covered
    texels round it take (see TINT_TIDY), on the texture's grid."""
    width = 2 * TINT_TIDY + 1
    votes = []
    for group in groups:
        grid = ((labels == group) & covered).reshape(size, size).astype(np.int32)
        padded = np.pad(grid, TINT_TIDY)
        total = np.zeros_like(grid)
        for dy in range(width):
            for dx in range(width):
                total += padded[dy:dy + size, dx:dx + size]
        votes.append(total.ravel())
    out = labels.copy()
    out[covered] = np.asarray(groups)[np.argmax(np.stack(votes, axis=1), axis=1)[covered]]
    return out


def saturation(linear):
    """Colors' Lab chroma against their lightness (see TINT_COLORLESS)."""
    colors = lab(linear)
    return np.hypot(colors[:, 1], colors[:, 2]) / np.maximum(colors[:, 0], TINT_DARKEST)


def tint_masks(image, covered, folder, match=None, surface=None, kept=None,
               split_share=TINT_SPLIT_SHARE, groups=None, painted=False,
               smallest=TINT_SMALLEST):
    """Make the baked base color recolorable: split it into color groups, turn each group's
    base color white (or gray with some of its lightness, see TINT_DETAIL), and write a mask
    whose channels pick the groups. A group's typical color is its default tint. Given another
    fit's defaults (match), each group takes the mask channel whose color is nearest, so another
    body's version of a part tints alike. Texels not covered take the group of the one they
    would take a color from (see texels.sources), given each texel's place and normal on the
    mesh (surface) where known. Gives the default colors, by mask channel, and the original
    pixels; adds to the list kept, if given, the channels that keep their lightness (see
    TINT_SPLIT). Given each texel's group already (groups, as for a hand-made part whose
    materials are its groups), the colors aren't grouped at all. A painted part keeps its light and
    dark, and the colors its tints can't make (see PAINTED_APART). A group too small a share of
    the texels (smallest) joins another."""
    size = image.size[0]
    pixels = texels.read(image)
    original = pixels.copy()
    linear = srgb_to_linear(pixels[:, :3])
    labels = np.zeros(len(linear), dtype=np.int64)
    if groups is not None:
        present = np.unique(groups[covered])
        found = np.searchsorted(present, groups[covered])
        count, split = len(present), False
    else:
        found, count, split = color_groups(linear[covered], split_share, smallest)
    if match:
        found = matched_channels(found, count, linear[covered], match)
    labels[covered] = found
    # The mask channels the groups take, not always the first ones (see matched_channels)
    channels = np.unique(found)
    if split:
        labels = tidied(labels, covered, size, channels)
    if (~covered).any():
        index = texels.sources(covered, size, *(surface or (None, None)))
        labels[~covered] = labels[index[~covered]]
        linear[~covered] = linear[index[~covered]]
    mask = np.zeros((len(linear), 4))
    defaults = {}
    colorful = saturation(linear)
    own = np.zeros(len(linear), dtype=bool)
    percent = PAINTED_REFERENCE if painted else TINT_REFERENCE
    for group in channels:
        members = labels == group
        # A colorless group split off a colored one keeps its lightness (see TINT_SPLIT)
        detail = 1.0 if split and np.median(colorful[members & covered]) < TINT_SPLIT \
            else TINT_DETAIL
        if detail != TINT_DETAIL and kept is not None:
            kept.append(MASK_CHANNELS[group])
        # The group's color, and what detail it keeps as gray: lightness against the color's
        # own. Dividing each channel instead leaves a saturated red with nothing in green or
        # blue, which a green tint then multiplies into black
        lightness = linear @ LUMINANCE
        low, high = np.percentile(lightness[members & covered],
                                  [percent - TINT_BAND, percent + TINT_BAND])
        near = (lightness[members & covered] >= low) & (lightness[members & covered] <= high)
        reference = linear[members & covered][near].mean(0)
        level = max(float(reference @ LUMINANCE), 1e-4)
        if painted:
            detail = 1.0
            tinted = np.clip(lightness / level, 0, 1)[:, None] * reference
            apart = np.linalg.norm((lab(linear) - lab(tinted))[:, 1:], axis=1) > PAINTED_APART
            apart = tidied(apart.astype(np.int64), covered, size, (0, 1)) == 1
            own |= members & apart
            members &= ~apart
        linear[members] = (np.clip(lightness[members] / level, 0, 1) ** detail)[:, None]
        mask[members, group] = 1
        rgb = np.round(linear_to_srgb(reference) * 255).astype(int)
        defaults[MASK_CHANNELS[group]] = "#%02x%02x%02x" % tuple(rgb)
    pixels[:, :3] = linear_to_srgb(linear)
    image.pixels.foreach_set(pixels.ravel().astype(np.float32))

    folder.mkdir(parents=True, exist_ok=True)
    out = bpy.data.images.new(image.name + "_mask", size, size, alpha=True)
    out.colorspace_settings.name = "Non-Color"
    out.pixels.foreach_set(mask.ravel().astype(np.float32))
    out.filepath_raw = str(folder / (image.name + ".png"))
    out.file_format = "PNG"
    out.save()
    print("[fit] %d tint groups: %s%s" % (count, defaults, ", %.1f%% keeps its own color"
                                          % (own[covered].mean() * 100) if painted else ""))
    return defaults, original


def matched_tints(path):
    """Another body's fit's default tints from a JSON file, or None."""
    if not path or not os.path.exists(path):
        return None
    with open(path, encoding="utf8") as stream:
        return json.load(stream)


def matched_channels(labels, count, linear, match):
    """Renumber color groups so each takes the channel of the nearest of another fit's default
    colors, nearest pairs first; groups left over take the first channels left over. A fit with
    fewer groups than the other can so leave out any channel, not only the last."""
    means = [linear[labels == g].mean(0) for g in range(count)]
    wanted = [(channel, srgb_to_linear(np.array([int(color[i:i + 2], 16) / 255
                                                 for i in (1, 3, 5)])))
              for channel, color in match.items() if channel in MASK_CHANNELS]
    pairs = sorted((float(np.linalg.norm(lab(means[g][None])[0] - lab(c[None])[0])), g, channel)
                   for g in range(count) for channel, c in wanted)
    taken = {}
    for _, group, channel in pairs:
        index = MASK_CHANNELS.index(channel)
        if group not in taken and index not in taken.values():
            taken[group] = index
    free = [i for i in range(len(MASK_CHANNELS)) if i not in taken.values()]
    for group in range(count):
        if group not in taken:
            taken[group] = free.pop(0)
    return np.array([taken[g] for g in range(count)])[labels]
