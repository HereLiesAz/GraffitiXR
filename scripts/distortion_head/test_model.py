"""Regression tests for the head. Run with: python -m pytest test_model.py"""
import torch

from model import DistortionHead


def test_output_shapes():
    out = DistortionHead()(torch.rand(2, 256, 32, 32), torch.rand(2, 256, 32, 32))
    assert out["corners"].shape == (2, 8) and out["pose"].shape == (2, 3)
    assert out["matchability"].shape == (2,) and out["coverage"].shape == (2,)


def test_correlation_sees_a_match_across_the_whole_patch():
    fp = torch.zeros(1, 256, 32, 32)
    cur = torch.zeros(1, 256, 32, 32)
    fp[0, 7, :2, :2] = 1.0       # top-left cell of the 16x16 grid
    cur[0, 7, -2:, -2:] = 1.0    # bottom-right cell
    corr = DistortionHead().correlate(cur, fp)
    assert corr[0, 0, 15, 15] > 0.99
