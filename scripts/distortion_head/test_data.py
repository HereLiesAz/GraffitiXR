"""Regression tests for the synthetic warps. Run with: python -m pytest test_data.py"""
import itertools
import math
import random
import random

import numpy as np

from data import SyntheticHomographyDataset, build_homography, corner_offsets, occlude

P = 256


def test_every_corner_stays_in_front_and_bounded():
    corners = np.array([[0, 0, 1], [P, 0, 1], [P, P, 1], [0, P, 1]], np.float64).T
    for tilt, azimuth, roll, scale in itertools.product(
            (0, 45, 70, 80), range(0, 360, 15), (-180, -45, 0, 90), (-2.5, 0, 2.5)):
        H = build_homography(P, tilt, azimuth, roll, scale, 0.0, 0.0)
        assert (H @ corners)[2].min() * np.sign((H @ np.array([P / 2, P / 2, 1.0]))[2]) > 0
        assert np.abs(corner_offsets(H, P)).max() < 2.5 * 2 ** max(scale, 0) + 1


def test_no_warp_is_identity():
    H = build_homography(P, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    assert np.allclose(H, np.eye(3), atol=1e-9)


def test_tilt_foreshortens_the_patch():
    offsets = corner_offsets(build_homography(P, 60.0, 0.0, 0.0, 0.0, 0.0, 0.0), P).reshape(4, 2)
    height = P * (1 + offsets[3, 1] - offsets[0, 1])
    assert height < P * math.cos(math.radians(60.0)) * 1.3


def test_roll_stays_within_what_gravity_levelling_leaves():
    data = SyntheticHomographyDataset(None, length=50)
    assert max(abs(float(data[i]["pose"][2])) for i in range(50)) <= 30.0


def test_positional_arguments_still_reach_jitter_and_seed():
    # The notebooks pass these by position: a parameter added before them once turned
    # jitter_frac=0.08 into a roll range of 0.08 degrees.
    data = SyntheticHomographyDataset(None, 256, 10, 0.25, 70.0, 2.0, 0.08, seed=1)
    assert data.max_roll == 30.0
    assert data.jitter == 0.08 * 256


def test_paint_lowers_coverage_and_nothing_else_does():
    patch = np.full((P, P), 128, np.uint8)
    everywhere = np.ones((P, P), bool)
    rng = random.Random(0)
    values = [occlude(patch, everywhere, patch, rng)[1] for _ in range(50)]
    assert all(0.0 <= v <= 1.0 for v in values)
    assert max(values) == 1.0 and min(values) < 0.9
