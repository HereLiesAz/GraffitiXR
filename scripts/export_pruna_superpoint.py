#!/usr/bin/env python3
"""Export PrunaAI's pruned SuperPoint checkpoint in GraffitiXR's dense-map ONNX contract.

The output deliberately exposes the 65-channel detector logits and 256-channel dense
descriptor map. SuperPointDetector.cpp owns softmax, NMS, keypoint selection and descriptor
sampling, so this model can be compared without changing the production detector.
"""

from __future__ import annotations

import argparse
import hashlib
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
from huggingface_hub import hf_hub_download

UPSTREAM_REPO = "PrunaAI/P-SuperPoint"
UPSTREAM_REVISION = "69790122f85807aaeded838b27b5d9f895c14e97"
CHECKPOINT = "src/superpoint_pruning/weights/16_16_24_32_64.ckpt"
PRUNING_CONFIG = {
    "backbone_0_1": 16,
    "backbone_1_0": 16,
    "backbone_1_1": 24,
    "backbone_2_0": 32,
    "backbone_2_1": 64,
}
WIDTH = 640
HEIGHT = 480


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream-root", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    source = args.upstream_root.resolve()
    if not (source / "src/superpoint_pruning/models/superpoint.py").is_file():
        raise SystemExit(f"Missing pinned Pruna source tree: {source}")
    sys.path.insert(0, str(source / "src"))

    from superpoint_pruning.models.superpoint import SuperPoint

    checkpoint = hf_hub_download(
        repo_id=UPSTREAM_REPO,
        filename=CHECKPOINT,
        revision=UPSTREAM_REVISION,
    )

    torch.set_num_threads(1)
    torch.set_num_interop_threads(1)
    model = SuperPoint(return_dense=True, load_default_weights=False)
    model.prune_backbone(PRUNING_CONFIG)
    model.load_pruned_weights(checkpoint)
    model.eval()

    sample = torch.zeros((1, 1, HEIGHT, WIDTH), dtype=torch.float32)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with torch.inference_mode():
        torch.onnx.export(
            model,
            sample,
            str(args.output),
            input_names=["image"],
            output_names=["semi", "desc"],
            opset_version=12,
            do_constant_folding=True,
            dynamo=False,
        )

    graph = onnx.load(str(args.output))
    onnx.checker.check_model(graph)
    metadata = {
        "graffitixr.model": "PrunaSuperPoint pruned dense-output evaluation build",
        "graffitixr.upstream_repo": UPSTREAM_REPO,
        "graffitixr.upstream_revision": UPSTREAM_REVISION,
        "graffitixr.checkpoint": CHECKPOINT,
        "graffitixr.pruning_config": "16_16_24_32_64",
        "graffitixr.input": "image [1,1,480,640] float32, grayscale normalized to [0,1]",
        "graffitixr.outputs": "semi [1,65,60,80], desc [1,256,60,80]",
    }
    for key, value in metadata.items():
        entry = graph.metadata_props.add()
        entry.key = key
        entry.value = value
    onnx.save(graph, str(args.output))

    session = ort.InferenceSession(str(args.output), providers=["CPUExecutionProvider"])
    if session.get_inputs()[0].name != "image":
        raise RuntimeError(f"Unexpected input: {session.get_inputs()[0].name}")
    outputs = session.run(
        ["semi", "desc"],
        {"image": np.zeros((1, 1, HEIGHT, WIDTH), dtype=np.float32)},
    )
    expected = ((1, 65, HEIGHT // 8, WIDTH // 8), (1, 256, HEIGHT // 8, WIDTH // 8))
    for name, output, shape in zip(("semi", "desc"), outputs, expected):
        if output.shape != shape:
            raise RuntimeError(f"{name} shape {output.shape}, expected {shape}")
        if not np.isfinite(output).all():
            raise RuntimeError(f"{name} contains non-finite values")

    digest = hashlib.sha256(args.output.read_bytes()).hexdigest()
    print(f"Exported {args.output} ({args.output.stat().st_size} bytes)")
    print(f"SHA-256: {digest}")
    print(f"Validated dense outputs: semi={outputs[0].shape}, desc={outputs[1].shape}")


if __name__ == "__main__":
    main()
