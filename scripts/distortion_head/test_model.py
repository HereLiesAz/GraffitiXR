"""Regression tests for the head. Run with: python -m pytest test_model.py"""
import torch

from model import DistortionHead, ExportWrapper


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


def test_export_passes_coverage_through_as_trained():
    # Training regresses coverage directly against 0..1; a sigmoid on export squashed it to 0.5..0.73.
    class Backbone:
        def features_at(self, image, grid):
            return image

    class Head:
        def __call__(self, cur, fp):
            zero = torch.zeros(3)
            return {"corners": torch.zeros(3, 8), "pose": torch.zeros(3, 3), "matchability": zero,
                    "coverage": torch.tensor([-0.2, 0.3, 1.4])}

    wrapper = ExportWrapper.__new__(ExportWrapper)
    torch.nn.Module.__init__(wrapper)
    wrapper.backbone, wrapper.head, wrapper.grid = Backbone(), Head(), 32
    out = wrapper(torch.zeros(3), torch.zeros(3))
    assert torch.allclose(out[:, 12], torch.tensor([0.0, 0.3, 1.0]))
