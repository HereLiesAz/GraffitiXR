# Bundled ML models — provenance and licenses

The ONNX models shipped in `core/nativebridge/src/main/assets/` (and `u2netp.onnx` in
`feature/editor/src/main/assets/`) and where their weights come from.
Third-party weights keep their upstream license (see `docs/LICENSING.md`, "Bundled third parties").

| Asset | Weights | License | Notes |
|---|---|---|---|
| `superpoint.onnx` | [rpautrat/SuperPoint](https://github.com/rpautrat/SuperPoint) `weights/superpoint_v6_from_tf.pth` (PyTorch conversion of the authors' TensorFlow `sp_v6` model) | MIT, © 2018 Paul-Edouard Sarlin & Rémi Pautrat — full text in `core/nativebridge/src/main/assets/superpoint.LICENSE.txt` | Keypoints + 256-d descriptors for doodling and relocalization (`SuperPointDetector.cpp`). Input `image [1,1,H,W]` (dynamic H/W), outputs `semi [1,65,H/8,W/8]`, `desc [1,256,H/8,W/8]`. |
| `zerodce.onnx` | Trained independently by the GraffitiXR author | Same as the app (PolyForm Noncommercial 1.0.0, see `/LICENSE`) | Low-light enhancement before feature detection (`LowLightEnhancer.cpp`). |
| `distortion_head.onnx` (candidate export; not yet committed to the repository) | User-provided Colab export; embeds the MIT rpautrat SuperPoint v6 backbone listed above | Backbone MIT; the trained head and training-corpus redistribution rights remain subject to the export's provenance | Two raw grayscale 256×256 views → `distortion[13]`; only matchability and coverage were trained. Candidate size 11,769,592 B, SHA-256 `95feba5db067328cbed1541fc5492868aba418f98a87fd8bcd68afebcbdf889f`. Validation: matchability AUC 0.6721, coverage MAE 0.1833.
| `midas_v21_small_256_fp16.tflite` (from SphereSLAM `:models`) | [isl-org/MiDaS](https://github.com/isl-org/MiDaS) v2.1 Small | MIT — text beside it (`midas_v21_small_256_fp16.LICENSE.txt`) | Monocular depth for the standalone (non-ARCore) map, on LiteRT. |
| `u2netp.onnx` (editor) | [xuebinqin/U-2-Net](https://github.com/xuebinqin/U-2-Net) small model `u2netp`, ONNX export from [danielgatis/rembg](https://github.com/danielgatis/rembg) release v0.0.0 | U²-Net Apache-2.0; rembg export MIT — full texts in `feature/editor/src/main/assets/u2netp.LICENSE.txt` | Subject isolation (`SubjectIsolator.kt`, OpenCV DNN). Input `[1,3,320,320]` RGB, ImageNet-normalised; first output is the fused saliency map, min-max normalised. 4,574,861 B, sha256 `309c8469…ddd8`. Pinned by `SubjectModelTest` (native host tests). |

## Downloaded after install

Not in the APK: fetched into `noBackupFilesDir` only when the artist agrees (`LineModel.kt`), checked against the
pinned size and SHA-256 before it is kept and again before it is loaded.

| File | Weights | License | Notes |
|---|---|---|---|
| `informative_drawings_anime.onnx` (editor) | [carolineec/informative-drawings](https://github.com/carolineec/informative-drawings) `anime_style/netG_A_latest.pth`, ONNX export from [hironow/informative-drawings-anime-ONNX](https://huggingface.co/hironow/informative-drawings-anime-ONNX) `onnx/anime_fp32.onnx` @ `a6926155…` | Same as below (the export's card: MIT, © Caroline Chan). | Lines, second pass. Same input and output as below. 17,185,981 B, sha256 `aee69180…c1b0`. |
| `informative_drawings_opensketch.onnx` (editor) | [carolineec/informative-drawings](https://github.com/carolineec/informative-drawings) `opensketch_style/netG_A_latest.pth`, ONNX export from [backnotprop/informative-drawings-image-to-opensketch-onnx](https://huggingface.co/backnotprop/informative-drawings-image-to-opensketch-onnx) `model.onnx` @ `b18595c1…` | Code MIT, © 2022 Caroline Chan (`feature/editor/src/main/assets/informative_drawings.LICENSE.txt`). The authors state no separate weight licence and the training drawings are a third-party set; the app's use is non-commercial. | Lines (`LineArtExtractor.kt`, OpenCV DNN). Input `[1,3,H,W]` RGB 0..1, longer side 768 (512 under 4 GB RAM), multiples of 8; output `[1,1,H,W]`, lines dark, shown as it comes out. 17,198,443 B, sha256 `4ed7a5c2…bb4b`. |
| `da3/model.onnx` + `model.onnx_data` (AR) | [ByteDance-Seed Depth Anything 3 Small](https://github.com/ByteDance-Seed/Depth-Anything-3), multi-view ONNX export with pose from [onnx-community/depth-anything-v3-small](https://huggingface.co/onnx-community/depth-anything-v3-small) at revision `0b6a7f3bf5595f9950b91389e0da3a0de130324c` | Apache-2.0 | About 105 MB. SHA-256 pinned in `Da3Model`. The second Doodle search (`Da3RelocFallback`): a pose guess that `MobileGS` must confirm. The export's camera convention is taken from upstream (world-to-camera) and has not been checked against PyTorch |

Checked 2026-12-30: the authors' `model.zip` (sha256 `00e845f8…d1b2`, linked from their README) holds
`opensketch_style` with sha256 `30a53478…74e0`; the ONNX file's output in OpenCV 5.1.0 differs from those
weights in PyTorch by at most 3e-6. The anime export against `anime_style` (sha256 `c686ced2…f0c6` in the same
zip) differs by at most 2e-6. Opensketch is the first pass, anime the second; the owner rejected contour. If a
mirror goes away, change its URL, SHA-256 and size in `LineModel.kt`.

## Corrections

- `superpoint.onnx` is **not** Magic Leap's `SuperPointPretrainedNetwork` (`superpoint_v1.pth`, a
  non-commercial license). Earlier docs and `scripts/convert_superpoint.py` said it was; that script
  targets the Magic Leap checkpoint and layer layout and stays disabled (it is kept only because the
  offline distortion-head training tools import it).
- The shipped asset is now exported by `scripts/export_superpoint_rpautrat.py`, which reproduces the
  rpautrat reference forward exactly (conv→ReLU→BN, no ReLU on `semi` or before the descriptor L2
  norm). The previous asset (sha256 `f78be883…`) folded BN through the ReLU and added two ReLUs; on
  HPatches it reached 5.6% homography accuracy @3 px against 72.8% for the corrected export. Full
  provenance, verification and benchmark: `docs/models/SUPERPOINT_PROVENANCE.md`.
- `scripts/convert_superpoint.py` is a disabled historical Magic Leap-layout exporter. It is not
  imported by the current distortion-head training pipeline; that pipeline now imports the supported
  rpautrat exporter and pinned MIT checkpoint.
- Bundled file: 5,236,740 B, sha256 `a95d3b7ae1e21833e5eb5cc7e7a99b07b04a9be0ed628f173171d82ec92a7107`.
- SuperPoint descriptors saved by the previous asset (`doodle`, `sphereSlamFingerprint`,
  `wallFeatureMap`, `sphereSlamWallFeatureMap`, `paintMarks` in `project.json`) no longer match;
  recapture the target. There is no migration.
- The former `distortion_head.onnx` was removed (2026-12-29) because its embedded backbone was
  byte-identical to Magic Leap's non-commercial `superpoint_v1.pth`. The newly trained Colab export uses the
  pinned MIT rpautrat backbone and was loaded and executed by OpenCV DNN on CPU; its graph accepts
  `image_cur` / `image_fp` and returns fp32 `distortion[13]`. Only matchability and coverage were trained,
  so corners and pose remain unused. The runtime now evaluates the model on the live matched crop and exposes
  its two trained outputs as diagnostics; it does not let this checkpoint gate PnP or overwrite cumulative
  painting progress. The binary is not yet in this branch: add the exact candidate artifact at
  `core/nativebridge/src/main/assets/distortion_head.onnx`; `checkNoForbiddenAssets` pins its size and SHA-256
  before it can ship.
- When redistributing the app or the asset, keep `superpoint.LICENSE.txt` with it (the MIT notice
  must accompany copies of the weights).
