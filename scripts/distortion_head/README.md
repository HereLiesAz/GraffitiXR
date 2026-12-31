# Distortion Head — training pipeline

Offline, self-supervised training for the viewpoint/partial-aware relocalization head.
Design + integration plan: [`docs/DISTORTION_HEAD.md`](../../docs/DISTORTION_HEAD.md).

The head sits on top of the **frozen** SuperPoint already shipped in the app. It takes two
views — the live frame crop and the canonical doodle patch — and outputs the planar
distortion between them plus a confidence and a coverage (= painting-progress) signal.

## What it predicts

`distortion[13]` = `[corners(8), pose(3), matchability(1), coverage(1)]`
- `corners` — 4-corner offsets of the homography (the distortion), normalised by patch size.
- `pose` — `[tilt°, log2(scale), roll°]`, the interpretable distortion.
- `matchability` — is this the target, at this overlap (drives reject + fusion confidence).
- `coverage` — fraction of the target visible (drives `mPaintingProgress`).

## Setup

```bash
pip install torch opencv-python numpy onnx
```

The backbone is the exact MIT-licensed rpautrat/SuperPoint v6 implementation and checkpoint
used by the shipped `superpoint.onnx`. The model source is pinned to commit
`ccf30088721dba97a9612d1bdd9b8d1bb49ac642`; the checkpoint SHA-256 is
`cd5d19a5061848e248c17728878ea166b66512076d43c77dbcf27f4a88a56084`. Both are cached under
`.cache/rpautrat_superpoint/`. Magic Leap's non-commercial `superpoint_v1.pth` is not accepted.

## Smoke test (no data, procedural textures)

```bash
python3 scripts/distortion_head/superpoint_backbone.py   # backbone forward pass
python3 scripts/distortion_head/data.py                  # dataset sample shapes
python3 scripts/distortion_head/model.py                 # head shapes / param count
python3 scripts/distortion_head/train.py --steps 50 --batch 8 --epochs 1 --workers 0
```

## Colab (GPU)

Open `train_colab.ipynb` in Colab, pick a GPU runtime and **Run all**. It downloads the Describable
Textures Dataset, resumes after a disconnect and writes to `MyDrive/graffitixr_distortion/`.
Regenerate it from the Kaggle builder with `python3 _build_colab_notebook.py`.

## Kaggle (GPU, recommended)

`train_kaggle.ipynb` is a self-contained notebook (inlines the backbone/dataset/model/train/
export — no repo clone needed). On Kaggle: enable **GPU** + **Internet**, optionally attach an
image dataset (auto-discovered under `/kaggle/input`; e.g. *Describable Textures Dataset*), then
**Run All**. Artifacts land in `/kaggle/working`: `head_best.pth`, `head_last.pth`,
`distortion_head.onnx`. Regenerate the notebook from source with `python3 _build_kaggle_notebook.py`.

## Real training (local)

Point `--images` at a corpus of a few thousand wall/texture/mural photos (domain is not
critical — the backbone is frozen and the runtime target is unseen at train time):

```bash
python3 scripts/distortion_head/train.py --images /path/to/corpus --epochs 20 --batch 32
```

Validation reports corner error (px), tilt/log2-scale MAE, and matchability AUC on held-out
synthetic warps. Best checkpoint → `checkpoints/head_best.pth`.

## Export to ONNX (OpenCV DNN compatible)

The exporter embeds the same MIT-licensed rpautrat backbone used by the app. The resulting head
still requires offline validation and the native/device acceptance work below before shipping.

```bash
python3 scripts/distortion_head/export_onnx.py \
    --head scripts/distortion_head/checkpoints/head_best.pth \
    --output scripts/distortion_head/checkpoints/distortion_head.onnx
```

The exported graph is self-contained (frozen SuperPoint + head): native code feeds two gray
images and reads `distortion[13]`. The exporter reloads it in OpenCV DNN and compares its
output against PyTorch; pass `--require-opencv` to make a missing or mismatched OpenCV runtime
fail CI (the smoke workflow does this).

### CI CPU dependency pin

The centrally dispatched one-batch smoke uses `torch==2.9.1+cpu` from the PyTorch CPU wheel
index on Python 3.11. Keep the central workflow source and its registered CI profile aligned;
the previous `2.8.0` CPU wheel is no longer served by that index.

## What is learned

Only `matchability` and `coverage`; `corners` and `pose` are untrained. Train with `train_colab.ipynb`
(`train_kaggle.ipynb` is older and has not been given this change).

## What is learned

Only `matchability` and `coverage`; `corners` and `pose` are untrained. Train with `train_colab.ipynb`
(`train_kaggle.ipynb` is older and has not been given this change).

## Device wiring

The native relocalization pass now runs the self-contained model on the matched live crop and the
persisted canonical Doodle patch, throttled to 0.5 Hz on a dedicated worker. `SlamManager.getDistortionDiagnostics()` returns
`[matchability, coverage]`, or `[-1, -1]` when no inference has succeeded. The current checkpoint
does not gate PnP or overwrite cumulative painting progress: its matchability AUC is 0.6721 and
coverage MAE is 0.1833, and corners/pose were not trained.

The candidate Colab export is 11,769,592 bytes with SHA-256
`95feba5db067328cbed1541fc5492868aba418f98a87fd8bcd68afebcbdf889f`. It has been loaded and run
with OpenCV DNN CPU; the build pins that exact size and digest when the asset is present. The ONNX
binary itself still needs to be placed at `core/nativebridge/src/main/assets/distortion_head.onnx`
before it can be packaged. See `docs/DISTORTION_HEAD.md` and `docs/MODELS.md`.


## CI smoke checkpoint

The centrally managed CPU smoke runs a one-step training pass with a deliberately tiny synthetic validation set. That set may contain only one matchability class, so ROC AUC can be undefined and `head_best.pth` is not guaranteed to be written. CI therefore exports `head_last.pth`, which the trainer saves unconditionally after each epoch, to exercise ONNX export and OpenCV DNN parity. Full training continues to select and export `head_best.pth` when its validation score is defined.
