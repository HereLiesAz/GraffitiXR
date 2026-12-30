#!/usr/bin/env python3
"""
Frozen, MIT-licensed rpautrat SuperPoint backbone for DistortionHead training.

Uses the exact reference architecture and checkpoint used by GraffitiXR's shipped
superpoint.onnx. The old Magic Leap superpoint_v1.pth path is intentionally not accepted:
those weights are non-commercial and must never enter a training/export artifact.
"""
from __future__ import annotations

import hashlib
import importlib.util
import pathlib
import urllib.request

import torch
import torch.nn as nn
import torch.nn.functional as F

_THIS = pathlib.Path(__file__).resolve()
_EXPORTER = _THIS.parents[1] / "export_superpoint_rpautrat.py"
UPSTREAM_COMMIT = "ccf30088721dba97a9612d1bdd9b8d1bb49ac642"
MODEL_URL = f"https://raw.githubusercontent.com/rpautrat/SuperPoint/{UPSTREAM_COMMIT}/superpoint_pytorch.py"
WEIGHTS_URL = f"https://raw.githubusercontent.com/rpautrat/SuperPoint/{UPSTREAM_COMMIT}/weights/superpoint_v6_from_tf.pth"
WEIGHTS_SHA256 = "cd5d19a5061848e248c17728878ea166b66512076d43c77dbcf27f4a88a56084"
CACHE_DIR = _THIS.parents[2] / ".cache" / "rpautrat_superpoint"


def _download(url: str, destination: pathlib.Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.is_file():
        return
    temporary = destination.with_suffix(destination.suffix + ".part")
    try:
        with urllib.request.urlopen(url, timeout=60) as response, temporary.open("wb") as out:
            while chunk := response.read(1 << 20):
                out.write(chunk)
        temporary.replace(destination)
    finally:
        temporary.unlink(missing_ok=True)


def _load_exporter():
    spec = importlib.util.spec_from_file_location("graffitixr_superpoint_exporter", _EXPORTER)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Cannot load pinned SuperPoint exporter: {_EXPORTER}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class FrozenSuperPoint(nn.Module):
    """Dense L2-normalised descriptors from the exact shipped MIT SuperPoint."""

    DESC_DIM = 256
    STRIDE = 8

    def __init__(self):
        super().__init__()
        model_path = CACHE_DIR / "superpoint_pytorch.py"
        weights_path = CACHE_DIR / "superpoint_v6_from_tf.pth"
        _download(MODEL_URL, model_path)
        _download(WEIGHTS_URL, weights_path)
        digest = hashlib.sha256(weights_path.read_bytes()).hexdigest()
        if digest != WEIGHTS_SHA256:
            raise RuntimeError(f"rpautrat SuperPoint checkpoint SHA-256 mismatch: {digest}")
        exporter = _load_exporter()
        reference = exporter.load_reference(model_path, weights_path)
        self.net = exporter.DenseSuperPoint(reference).eval()
        for parameter in self.net.parameters():
            parameter.requires_grad_(False)

    @torch.no_grad()
    def forward(self, gray: torch.Tensor) -> torch.Tensor:
        _, desc = self.net(gray)
        return desc

    @torch.no_grad()
    def features_at(self, gray: torch.Tensor, out_hw: int) -> torch.Tensor:
        desc = self.forward(gray)
        desc = F.interpolate(desc, size=(out_hw, out_hw), mode="bilinear", align_corners=False)
        return F.normalize(desc, p=2, dim=1)


if __name__ == "__main__":
    backbone = FrozenSuperPoint()
    sample = torch.rand(2, 1, 256, 256)
    descriptors = backbone.features_at(sample, out_hw=32)
    print("desc:", tuple(descriptors.shape),
          "| frozen params:", sum(p.numel() for p in backbone.parameters()))
