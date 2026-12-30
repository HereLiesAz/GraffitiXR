#!/usr/bin/env python3
"""
export_onnx.py — trained DistortionHead → opset-12 ONNX for OpenCV DNN.

Exports a self-contained graph (frozen SuperPoint + head) so the native side only feeds two
gray images and reads back distortion[13]:
    [0:8]=corners, [8:11]=pose(tilt_deg,log2_scale,roll_deg), [11]=matchability, [12]=coverage

Usage:
    python3 scripts/distortion_head/export_onnx.py \
        --head scripts/distortion_head/checkpoints/head_best.pth \
        --patch 256 --grid 32 \
        --output core/nativebridge/src/main/assets/distortion_head.onnx
"""

import argparse
import pathlib

import torch

from model import DistortionHead, ExportWrapper
from superpoint_backbone import FrozenSuperPoint


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--head", type=str, required=True, help="trained head .pth")
    ap.add_argument("--patch", type=int, default=256)
    ap.add_argument("--grid", type=int, default=32)
    ap.add_argument("--output", type=str,
                    default="core/nativebridge/src/main/assets/distortion_head.onnx")
    ap.add_argument("--require-opencv", action="store_true",
                    help="fail unless OpenCV DNN loads the graph and matches PyTorch output")
    args = ap.parse_args()

    backbone = FrozenSuperPoint().eval()
    head = DistortionHead(grid=args.grid).eval()
    head.load_state_dict(torch.load(args.head, map_location="cpu"))

    model = ExportWrapper(backbone, head, grid=args.grid).eval()

    P = args.patch
    dummy_cur = torch.zeros(1, 1, P, P)
    dummy_fp = torch.zeros(1, 1, P, P)

    out_path = pathlib.Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    torch.onnx.export(
        model, (dummy_cur, dummy_fp), str(out_path),
        opset_version=12,
        input_names=["image_cur", "image_fp"],
        output_names=["distortion"],
        dynamic_axes={"image_cur": {0: "B"}, "image_fp": {0: "B"}, "distortion": {0: "B"}},
    )
    size_kb = out_path.stat().st_size // 1024
    print(f"[✓] exported → {out_path} ({size_kb} KB)")
    print("    distortion[13] = [corners(8), pose(3), matchability(1), coverage(1)]")

    # OpenCV DNN is the native runtime. In CI, require it and compare its output against
    # the exact PyTorch graph rather than treating a failed import as a passing smoke test.
    try:
        import cv2
        import numpy as np
        with torch.no_grad():
            expected = model(dummy_cur, dummy_fp).cpu().numpy()
        net = cv2.dnn.readNetFromONNX(str(out_path))
        net.setInput(dummy_cur.numpy(), "image_cur")
        net.setInput(dummy_fp.numpy(), "image_fp")
        actual = net.forward("distortion")
        if actual.shape != (1, 13):
            raise RuntimeError(f"OpenCV DNN output shape {actual.shape}, expected (1, 13)")
        if not np.isfinite(actual).all():
            raise RuntimeError("OpenCV DNN output contains non-finite values")
        max_abs = float(np.max(np.abs(actual - expected)))
        if max_abs > 1e-3:
            raise RuntimeError(f"OpenCV DNN/PyTorch max abs error {max_abs:.6g} exceeds 1e-3")
        print(f"[✓] OpenCV DNN parity OK, shape {actual.shape}, max abs error {max_abs:.3g}")
    except Exception as e:  # noqa: BLE001
        print(f"[!] OpenCV DNN check skipped/failed: {e}")
        if args.require_opencv:
            raise


if __name__ == "__main__":
    main()
