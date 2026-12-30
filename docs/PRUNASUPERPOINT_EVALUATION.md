# PrunaSuperPoint evaluation

GraffitiXR evaluates the **pruned** PrunaAI SuperPoint checkpoint as a debug-only model.
It does not replace the production model or change saved Doodle descriptors.

## Pinned model

- Repository: [PrunaAI/P-SuperPoint](https://huggingface.co/PrunaAI/P-SuperPoint)
- Upstream revision: `69790122f85807aaeded838b27b5d9f895c14e97`
- Checkpoint: `16_16_24_32_64.ckpt`
- Pruning: `backbone_0_1=16, backbone_1_0=16, backbone_1_1=24, backbone_2_0=32, backbone_2_1=64`
- License metadata: Apache-2.0 for the Pruna repository/checkpoint; its SuperPoint base implementation and base weights derive from [rpautrat/SuperPoint](https://github.com/rpautrat/SuperPoint), MIT.
- The upstream model card reports 817/1024 indoor and 754/1024 outdoor spatial keypoint coverage against its original model, with mean descriptor L2 differences of 0.24 and 0.27 respectively. These are upstream dataset results, not GraffitiXR field results.

## Export contract

`scripts/export_pruna_superpoint.py` exports a **dense** ONNX graph at 640×480:

- Input: `image [1,1,480,640]`, grayscale float32 in [0,1].
- Outputs: `semi [1,65,60,80]` and `desc [1,256,60,80]`.
- Opset 12.

The dense outputs intentionally match the contract consumed by `SuperPointDetector.cpp`: the existing native code still performs softmax, NMS, top-K selection, mask filtering and descriptor sampling. This avoids comparing a second keypoint-selection implementation.

The exporter is pinned to the upstream commit and checkpoint revision. The generated ONNX file is committed only under `app/src/debug/assets/superpoint_bench/`; it is not packaged into release builds. The `PrunaSuperPoint evaluation model` workflow regenerates the asset and builds a debug APK artifact.

Debug builds also try to load this graph into the **real native SuperPoint detector**. If the file is missing or OpenCV rejects it, `SlamManager` logs the failure and falls back to the original model. Release builds always load `superpoint.onnx`. This means Doodle capture and relocalization in the evaluation APK exercise Pruna, not just the isolated latency benchmark.

## On-device measurement

Open **Settings → Developer → SuperPoint speed test**. Compare the `fp32` and `pruna` rows on the same device and provider (CPU, XNNPACK, NNAPI). The benchmark reports median inference latency after warm-up. It is a speed measurement; the debug AR pipeline separately exercises Pruna for actual Doodle creation and relocalization.

Keep the production model unchanged until field evaluation compares, on the same Doodle captures and live sequences:

1. Doodle keypoint count after mask filtering.
2. Spatial distribution and descriptor repeatability under viewpoint and lighting changes.
3. Successful relocalization rate and false-lock rate.
4. Lock stability while paint progressively covers the original Doodle.
5. End-to-end inference latency and memory on target Android devices.

The first APK is an evaluation build. No automatic model switch is enabled.
