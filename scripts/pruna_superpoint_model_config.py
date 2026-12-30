"""Pinned PrunaSuperPoint checkpoint and GraffitiXR export dimensions."""

UPSTREAM_REPO = "PrunaAI/P-SuperPoint"
UPSTREAM_REVISION = "69790122f85807aaeded838b27b5d9f895c14e97"
CHECKPOINT = "src/superpoint_pruning/weights/16_16_24_32_64.ckpt"

# The checkpoint filename encodes these channel widths in PRUNABLE_LAYERS order.
PRUNING_CONFIG = {
    "backbone_0_1": 16,
    "backbone_1_0": 16,
    "backbone_1_1": 24,
    "backbone_2_0": 32,
    "backbone_2_1": 64,
}

# Matches the existing developer benchmark input. This is an evaluation graph, not the
# dynamic-resolution production graph.
WIDTH = 640
HEIGHT = 480
