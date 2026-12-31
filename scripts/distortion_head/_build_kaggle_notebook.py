#!/usr/bin/env python3
"""
_build_kaggle_notebook.py — emit train_kaggle.ipynb (a self-contained Kaggle
notebook for training + exporting the distortion head).

The notebook mirrors the modules in this directory (superpoint_backbone.py,
data.py, model.py, train.py, export_onnx.py) but inlines them so it runs on
Kaggle with no repo clone. Regenerate with:  python3 _build_kaggle_notebook.py
"""

import json
import pathlib

CELLS: list[tuple[str, str]] = []


def md(src: str) -> None:
    CELLS.append(("markdown", src.strip("\n")))


def code(src: str) -> None:
    CELLS.append(("code", src.strip("\n")))


# --------------------------------------------------------------------------- #
md(r"""
# GraffitiXR — Distortion Head training (Kaggle)

Trains the viewpoint/partial-aware **distortion head** that sits on top of the frozen
SuperPoint backbone, then exports it to ONNX. Self-supervised on synthetic homographies —
**no labelled data required** (a corpus of wall/texture images helps; a procedural fallback
runs without one).

Outputs (in `/kaggle/working`): `head_best.pth`, `head_last.pth`, `distortion_head.onnx`.

**Before running — in the Kaggle sidebar:**
1. **Settings → Accelerator → GPU** (T4/P100).
2. **Settings → Internet → On** (needed once, to fetch SuperPoint weights).
3. *(Optional, recommended)* **Add Input** → attach an image dataset (e.g. *Describable
   Textures Dataset (DTD)*, or any wall/graffiti photos). The notebook auto-discovers any
   images under `/kaggle/input`. Without one it falls back to procedural textures (lower
   quality, fine for a smoke test).

Then **Run All**. Mirrors `scripts/distortion_head/` in the repo.
""")

# --------------------------------------------------------------------------- #
md("## 1 · Environment")
code(r"""
import sys, subprocess
import torch
print("python", sys.version.split()[0], "| torch", torch.__version__,
      "| cuda", torch.cuda.is_available(),
      "|", (torch.cuda.get_device_name(0) if torch.cuda.is_available() else "CPU"))
for pkg in ("onnx", "onnxruntime"):
    try:
        __import__(pkg)
    except Exception:
        subprocess.run([sys.executable, "-m", "pip", "install", "-q", pkg], check=False)
import cv2, numpy as np
print("cv2", cv2.__version__, "| numpy", np.__version__)
DEVICE = "cuda" if torch.cuda.is_available() else "cpu"
if DEVICE == "cpu":
    print("WARNING: no GPU — enable Accelerator → GPU for a usable training speed.")
""")

# --------------------------------------------------------------------------- #
md("## 2 · Config")
code(r"""
import os

def find_corpus():
    base = "/kaggle/input"
    if not os.path.isdir(base):
        return None
    exts = (".jpg", ".jpeg", ".png", ".bmp", ".webp")
    for _root, _dirs, files in os.walk(base):
        if any(f.lower().endswith(exts) for f in files):
            return base  # dataset.rglob below will find every image under here
    return None

CONFIG = dict(
    patch=256,          # input patch size (multiple of 8)
    grid=32,            # desc grid = patch // 8
    batch=32,
    epochs=20,          # bump for a real run; lower for a quick look
    lr=1e-3,
    train_len=20000,    # synthetic samples per epoch
    val_len=2000,
    neg_prob=0.25,
    max_tilt=70.0,      # degrees
    max_log2_scale=2.0,  # scale range 0.25x .. 4x
    jitter_frac=0.08,
    workers=2,
    images=find_corpus(),
    out="/kaggle/working",
)
print("corpus:", CONFIG["images"] or "(none — procedural fallback)")
print(CONFIG)
""")

# --------------------------------------------------------------------------- #
md("## 3 · Frozen MIT rpautrat SuperPoint backbone\nExact reference architecture and pinned checkpoint used by the shipped app. Never trained — only its dense descriptor map is read.")
code(r"""
import hashlib, importlib.util, pathlib, urllib.request
import torch.nn as nn
import torch.nn.functional as F

UPSTREAM_COMMIT = "ccf30088721dba97a9612d1bdd9b8d1bb49ac642"
MODEL_URL = f"https://raw.githubusercontent.com/rpautrat/SuperPoint/{UPSTREAM_COMMIT}/superpoint_pytorch.py"
WEIGHTS_URL = f"https://raw.githubusercontent.com/rpautrat/SuperPoint/{UPSTREAM_COMMIT}/weights/superpoint_v6_from_tf.pth"
WEIGHTS_SHA256 = "cd5d19a5061848e248c17728878ea166b66512076d43c77dbcf27f4a88a56084"
CACHE = pathlib.Path("/kaggle/working/rpautrat_superpoint")
CACHE.mkdir(parents=True, exist_ok=True)
MODEL_PATH, WEIGHTS_PATH = CACHE / "superpoint_pytorch.py", CACHE / "superpoint_v6_from_tf.pth"


def download(url, path):
    if not path.exists():
        urllib.request.urlretrieve(url, path)


download(MODEL_URL, MODEL_PATH)
download(WEIGHTS_URL, WEIGHTS_PATH)
digest = hashlib.sha256(WEIGHTS_PATH.read_bytes()).hexdigest()
if digest != WEIGHTS_SHA256:
    raise RuntimeError(f"MIT SuperPoint checkpoint SHA-256 mismatch: {digest}")

spec = importlib.util.spec_from_file_location("rpautrat_superpoint", MODEL_PATH)
ref_module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ref_module)
_reference = ref_module.SuperPoint()
_reference.load_state_dict(torch.load(WEIGHTS_PATH, map_location="cpu", weights_only=True), strict=True)
_reference.eval()


class DenseSuperPoint(nn.Module):
    def __init__(self, ref):
        super().__init__()
        self.backbone, self.detector, self.descriptor = ref.backbone, ref.detector, ref.descriptor

    def forward(self, image):
        features = self.backbone(image)
        semi = self.detector(features)
        raw = self.descriptor(features)
        desc = raw / raw.norm(p=2, dim=1, keepdim=True).clamp(min=1e-12)
        return semi, desc


class FrozenSuperPoint(nn.Module):
    DESC_DIM = 256

    def __init__(self):
        super().__init__()
        self.net = DenseSuperPoint(_reference).eval()
        for p in self.net.parameters():
            p.requires_grad_(False)

    @torch.no_grad()
    def forward(self, gray):
        _, desc = self.net(gray)
        return desc

    @torch.no_grad()
    def features_at(self, gray, out_hw):
        d = self.forward(gray)
        d = F.interpolate(d, size=(out_hw, out_hw), mode="bilinear", align_corners=False)
        return F.normalize(d, p=2, dim=1)


_sp = FrozenSuperPoint().to(DEVICE).eval()
print("MIT rpautrat SuperPoint ready | frozen params:", sum(p.numel() for p in _sp.parameters()))

""")

# --------------------------------------------------------------------------- #
md("## 4 · Synthetic-homography dataset\nPlane-induced `H` (tilt/scale/roll) + occlusion + photometric aug. All labels derived exactly from the synthetic warp.")
code(r"""
import math, random
from torch.utils.data import Dataset, DataLoader

_IMG_EXTS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def _rot_xyz(yaw, pitch, roll):
    cy, sy = math.cos(yaw), math.sin(yaw)
    cx, sx = math.cos(pitch), math.sin(pitch)
    cz, sz = math.cos(roll), math.sin(roll)
    Rz = np.array([[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]], np.float64)
    Ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]], np.float64)
    Rx = np.array([[1, 0, 0], [0, cx, -sx], [0, sx, cx]], np.float64)
    return Rz @ Ry @ Rx


def build_homography(P, tilt_deg, azimuth_deg, roll_deg, log2_scale, tx, ty):
    f = float(P); c = P / 2.0
    K = np.array([[f, 0, c], [0, f, c], [0, 0, 1]], np.float64)
    az = math.radians(azimuth_deg); t = math.radians(tilt_deg)
    R = _rot_xyz(t * math.sin(az), t * math.cos(az), math.radians(roll_deg))
    # A flat wall patch, centred f ahead of the camera and turned about its own centre, so every
    # corner stays in front of the lens (half-diagonal 0.71 P < f). Turning the camera instead
    # (K R K^-1) threw corners behind it and made the corner targets unbounded.
    plane = np.column_stack((R[:, 0], R[:, 1], (0.0, 0.0, f)))
    from_centre = np.array([[1, 0, -c], [0, 1, -c], [0, 0, 1]], np.float64)
    H_rot = K @ plane @ from_centre
    s = 2.0 ** log2_scale
    T_neg = np.array([[1, 0, -c], [0, 1, -c], [0, 0, 1]], np.float64)
    S = np.array([[s, 0, 0], [0, s, 0], [0, 0, 1]], np.float64)
    T_pos = np.array([[1, 0, c + tx], [0, 1, c + ty], [0, 0, 1]], np.float64)
    H = T_pos @ S @ T_neg @ H_rot
    return H / H[2, 2]


def corner_offsets(H, P):
    corners = np.array([[0, 0], [P, 0], [P, P], [0, P]], np.float64)
    warped = cv2.perspectiveTransform(corners.reshape(1, 4, 2), H).reshape(4, 2)
    return ((warped - corners) / float(P)).astype(np.float32).reshape(-1)


def photometric(img, rng):
    out = np.clip(img.astype(np.float32) * rng.uniform(0.6, 1.4) + rng.uniform(-40, 40), 0, 255)
    if rng.random() < 0.5:
        out = 255.0 * np.power(out / 255.0, rng.uniform(1.2, 2.4))
    if rng.random() < 0.5:
        out += rng.uniform(2, 12) * np.random.randn(*out.shape).astype(np.float32)
    return np.clip(out, 0, 255).astype(np.uint8)


def occlude(patch, footprint, texture, rng):
    # Strokes and washes, flat or textured. Returns (patch, coverage): the fraction of the
    # target's footprint still showing through.
    P = patch.shape[0]
    out = patch.astype(np.float32)
    seen = np.ones((P, P), np.float32)
    for _ in range(rng.randint(0, 4)):
        alpha = np.zeros((P, P), np.float32)
        opacity = rng.uniform(0.6, 1.0)
        points = np.array([[rng.randint(0, P), rng.randint(0, P)] for _ in range(rng.randint(3, 7))], np.int32)
        if rng.random() < 0.5:
            cv2.polylines(alpha, [points], False, opacity, rng.randint(P // 24, P // 6))
        else:
            cv2.fillConvexPoly(alpha, cv2.convexHull(points), opacity)
        paint = texture.astype(np.float32) if rng.random() < 0.5 else np.full((P, P), rng.uniform(0, 255), np.float32)
        out += alpha * (paint - out)
        seen *= 1.0 - alpha
    visible = float(seen[footprint].mean()) if footprint.any() else 0.0
    return out.astype(np.uint8), visible


class SyntheticHomographyDataset(Dataset):
    def __init__(self, image_dir, patch=256, length=20000, neg_prob=0.25,
                 max_tilt=70.0, max_log2_scale=2.0, jitter_frac=0.08, seed=0, max_roll=30.0):
        self.P = patch; self.length = length; self.neg_prob = neg_prob
        self.max_tilt = max_tilt; self.max_log2_scale = max_log2_scale
        self.max_roll = max_roll  # the two views are levelled by gravity before the head sees them
        self.jitter = jitter_frac * patch; self.base_seed = seed
        self.paths = []
        if image_dir:
            self.paths = sorted(p for p in pathlib.Path(image_dir).rglob("*")
                                if p.suffix.lower() in _IMG_EXTS)
        if not self.paths:
            print("[data] no corpus — procedural-texture fallback.")

        self.by_dir = {}
        for p in self.paths:
            self.by_dir.setdefault(p.parent, []).append(p)

    def __len__(self):
        return self.length

    def _procedural(self, rng):
        P = self.P
        img = (np.random.rand(P // 8, P // 8) * 255).astype(np.uint8)
        img = cv2.resize(img, (P, P), interpolation=cv2.INTER_NEAREST)
        for _ in range(rng.randint(6, 20)):
            cv2.line(img, (rng.randint(0, P), rng.randint(0, P)),
                     (rng.randint(0, P), rng.randint(0, P)),
                     rng.randint(0, 255), rng.randint(1, 6))
        return cv2.GaussianBlur(img, (3, 3), 0)

    def _load_gray(self, path, rng):
        img = cv2.imread(str(path), cv2.IMREAD_GRAYSCALE)
        if img is None:
            return self._procedural(rng)
        h, w = img.shape
        if min(h, w) < self.P:
            img = cv2.resize(img, (max(self.P, w), max(self.P, h))); h, w = img.shape
        y = rng.randint(0, h - self.P); x = rng.randint(0, w - self.P)
        return img[y:y + self.P, x:x + self.P]

    def __getitem__(self, idx):
        rng = random.Random(self.base_seed * 1_000_003 + idx)
        np.random.seed((self.base_seed * 1_000_003 + idx) % (2**32))
        P = self.P

        def load(path):
            return self._load_gray(path, rng) if path else self._procedural(rng)

        def any_image():
            return load(rng.choice(self.paths) if self.paths else None)

        path = rng.choice(self.paths) if self.paths else None
        canonical = load(path)
        # A wrong answer is another picture of the same kind (a DTD category is one folder), warped
        # and painted like a right one, so neither the texture nor the warp gives it away.
        alike = [p for p in self.by_dir.get(path.parent, []) if p != path] if path else []

        is_pos = rng.random() > self.neg_prob
        tilt = rng.uniform(0, self.max_tilt)
        azimuth = rng.uniform(0, 360)
        roll = rng.uniform(-self.max_roll, self.max_roll)
        log2s = rng.uniform(-self.max_log2_scale, self.max_log2_scale)
        tx = rng.uniform(-self.jitter, self.jitter)
        ty = rng.uniform(-self.jitter, self.jitter)

        H = build_homography(P, tilt, azimuth, roll, log2s, tx, ty)
        source = canonical if is_pos else load(rng.choice(alike) if alike else None)
        warped = cv2.warpPerspective(source, H, (P, P), flags=cv2.INTER_LINEAR)
        footprint = cv2.warpPerspective(np.ones((P, P), np.uint8), H, (P, P), flags=cv2.INTER_NEAREST) > 0
        warped = np.where(footprint, warped, any_image())  # surrounding wall, not black
        warped, visible = occlude(warped, footprint, any_image(), rng)
        corners = corner_offsets(H, P) if is_pos else np.zeros(8, np.float32)
        coverage = visible if is_pos else 0.0

        canonical = photometric(canonical, rng); warped = photometric(warped, rng)
        tt = lambda g: torch.from_numpy(g.astype(np.float32) / 255.0).unsqueeze(0)
        return {
            "cur": tt(warped), "fp": tt(canonical),
            "corners": torch.from_numpy(corners),
            "pose": torch.from_numpy(np.array([tilt, log2s, roll], np.float32)),
            "coverage": torch.tensor(coverage, dtype=torch.float32),
            "matchable": torch.tensor(1.0 if is_pos else 0.0, dtype=torch.float32),
        }


_probe = SyntheticHomographyDataset(CONFIG["images"], CONFIG["patch"], length=4)[0]
print({k: tuple(v.shape) for k, v in _probe.items()})
""")

# --------------------------------------------------------------------------- #
md("## 5 · Distortion head\nHead on the correlation of the two desc maps. Plain conv/relu/maxpool/gemm → opset-12 ONNX (OpenCV-DNN / ONNX-Runtime compatible).")
code(r"""
class DistortionHead(nn.Module):
    DESC_DIM = 256
    CORR = 16  # side of the grid the two views are compared on

    def __init__(self, grid=32, drop=0.2):
        super().__init__()
        n = self.CORR * self.CORR
        self.pool = grid // self.CORR
        self.features = nn.Sequential(
            nn.Conv2d(n, 256, 3, padding=1), nn.ReLU(inplace=True), nn.MaxPool2d(2),    # 8
            nn.Conv2d(256, 128, 3, padding=1), nn.ReLU(inplace=True), nn.MaxPool2d(2),  # 4
        )
        self.trunk = nn.Sequential(
            nn.Flatten(), nn.Linear(128 * 4 * 4, 512), nn.ReLU(inplace=True), nn.Dropout(drop),
        )
        self.corners = nn.Linear(512, 8)
        self.pose = nn.Linear(512, 3)
        self.matchability = nn.Linear(512, 1)
        self.coverage = nn.Linear(512, 1)

    def correlate(self, desc_cur, desc_fp):
        # Every cell of one view against every cell of the other: channels index the fingerprint
        # cell, the spatial axes the current-frame cell. Stacking the maps and convolving only ever
        # compared neighbouring cells, so the head learned nothing about where points had moved.
        n = self.CORR * self.CORR
        a, b = (F.normalize(F.avg_pool2d(d, self.pool), p=2, dim=1) for d in (desc_fp, desc_cur))
        corr = torch.matmul(a.flatten(2).transpose(1, 2), b.flatten(2))
        return F.normalize(F.relu(corr.reshape(-1, n, self.CORR, self.CORR)), p=2, dim=1)

    def forward(self, desc_cur, desc_fp):
        z = self.trunk(self.features(self.correlate(desc_cur, desc_fp)))
        return {
            "corners": self.corners(z),
            "pose": self.pose(z),
            "matchability": self.matchability(z).squeeze(-1),
            "coverage": self.coverage(z).squeeze(-1),
        }


class ExportWrapper(nn.Module):
    # image_cur, image_fp -> distortion[13] = [corners(8), pose(3), match, coverage].
    def __init__(self, backbone, head, grid=32):
        super().__init__()
        self.backbone = backbone; self.head = head; self.grid = grid

    def forward(self, image_cur, image_fp):
        out = self.head(self.backbone.features_at(image_cur, self.grid),
                        self.backbone.features_at(image_fp, self.grid))
        match = torch.sigmoid(out["matchability"]).unsqueeze(-1)
        cov = out["coverage"].clamp(0.0, 1.0).unsqueeze(-1)
        return torch.cat([out["corners"], out["pose"], match, cov], dim=-1)


_head_probe = DistortionHead(grid=CONFIG["grid"])
print("head params:", sum(p.numel() for p in _head_probe.parameters()))
""")

# --------------------------------------------------------------------------- #
md("## 6 · Train\nMasked multi-task loss (corners/pose/coverage on positives; matchability on all). Validates each epoch: corner error (px), tilt/log2-scale MAE, matchability AUC.")
code(r"""
POSE_NORM = torch.tensor([90.0, 2.0, 30.0])


def masked_smooth_l1(pred, tgt, mask):
    per = F.smooth_l1_loss(pred, tgt, reduction="none")
    per = per.mean(dim=tuple(range(1, per.dim()))) if per.dim() > 1 else per
    return (per * mask).sum() / mask.sum().clamp(min=1.0)


def step_loss(out, b, w):
    pn = POSE_NORM.to(out["pose"].device); m = b["matchable"]
    losses = {
        "corners": masked_smooth_l1(out["corners"], b["corners"], m),
        "pose": masked_smooth_l1(out["pose"] / pn, b["pose"] / pn, m),
        "coverage": masked_smooth_l1(out["coverage"], b["coverage"], m),
        "match": F.binary_cross_entropy_with_logits(out["matchability"], m),
    }
    return sum(w[k] * v for k, v in losses.items()), losses


def roc_auc(scores, labels):
    if (labels > 0.5).sum() == 0 or (labels <= 0.5).sum() == 0:
        return float("nan")
    order = torch.argsort(scores)
    ranks = torch.empty_like(order, dtype=torch.float)
    ranks[order] = torch.arange(1, len(scores) + 1, dtype=torch.float)
    n_p = int((labels > 0.5).sum()); n_n = len(scores) - n_p
    r_pos = ranks[labels > 0.5].sum()
    return float((r_pos - n_p * (n_p + 1) / 2) / (n_p * n_n))


@torch.no_grad()
def evaluate(head, loader, grid, max_batches=20):
    head.eval()
    cov_e, n_pos = 0.0, 0
    probs, labels = [], []
    for i, b in enumerate(loader):
        if i >= max_batches:
            break
        out = head(_sp.features_at(b["cur"].to(DEVICE), grid), _sp.features_at(b["fp"].to(DEVICE), grid))
        m = b["matchable"].bool()
        probs.append(torch.sigmoid(out["matchability"]).cpu())
        labels.append(b["matchable"])
        cov_e += (out["coverage"][m].cpu().clamp(0, 1) - b["coverage"][m]).abs().sum().item()
        n_pos += int(m.sum())
    head.train()
    auc = roc_auc(torch.cat(probs), torch.cat(labels))
    coverage = cov_e / max(n_pos, 1)
    # Lower is better: the best head is the one that tells the target apart and reads its coverage.
    return {"match_auc": auc, "coverage_mae": coverage, "score": (1.0 - auc) + coverage}


def train():
    out_dir = pathlib.Path(CONFIG["out"]); out_dir.mkdir(parents=True, exist_ok=True)
    head = DistortionHead(grid=CONFIG["grid"]).to(DEVICE)
    opt = torch.optim.AdamW(head.parameters(), lr=CONFIG["lr"], weight_decay=1e-4)
    tr = DataLoader(SyntheticHomographyDataset(CONFIG["images"], CONFIG["patch"],
                    CONFIG["train_len"], CONFIG["neg_prob"], CONFIG["max_tilt"],
                    CONFIG["max_log2_scale"], CONFIG["jitter_frac"], seed=1),
                    CONFIG["batch"], shuffle=True, num_workers=CONFIG["workers"], drop_last=True)
    va = DataLoader(SyntheticHomographyDataset(CONFIG["images"], CONFIG["patch"],
                    CONFIG["val_len"], CONFIG["neg_prob"], CONFIG["max_tilt"],
                    CONFIG["max_log2_scale"], CONFIG["jitter_frac"], seed=999),
                    CONFIG["batch"], shuffle=False, num_workers=CONFIG["workers"])
    w = {"corners": 0.0, "pose": 0.0, "coverage": 5.0, "match": 1.0}  # only matchability and coverage are learned
    best = float("inf")
    for ep in range(CONFIG["epochs"]):
        head.train()
        for it, b in enumerate(tr):
            out = head(_sp.features_at(b["cur"].to(DEVICE), CONFIG["grid"]),
                       _sp.features_at(b["fp"].to(DEVICE), CONFIG["grid"]))
            b = {k: (v.to(DEVICE) if torch.is_tensor(v) else v) for k, v in b.items()}
            total, parts = step_loss(out, b, w)
            opt.zero_grad(); total.backward(); opt.step()
            if it % 100 == 0:
                msg = " ".join(f"{k}={v.item():.3f}" for k, v in parts.items())
                print(f"  ep{ep} it{it} loss={total.item():.3f} | {msg}")
        mtr = evaluate(head, va, CONFIG["grid"])
        print(f"[val] ep{ep} " + " ".join(f"{k}={v:.3f}" for k, v in mtr.items()))
        torch.save(head.state_dict(), out_dir / "head_last.pth")
        if mtr["score"] < best:
            best = mtr["score"]
            torch.save(head.state_dict(), out_dir / "head_best.pth")
            print(f"  [*] new best score={best:.3f} -> head_best.pth")
    print(f"[done] best score={best:.3f}")
    return head


trained_head = train()
""")

# --------------------------------------------------------------------------- #
md("## 7 · Export ONNX\nSelf-contained graph (frozen MIT SuperPoint + head): two gray images → `distortion[13]`. Both ONNX Runtime and OpenCV DNN must match PyTorch.")
code(r"""
P, grid = CONFIG["patch"], CONFIG["grid"]
best_path = pathlib.Path(CONFIG["out"]) / "head_best.pth"
head = DistortionHead(grid=grid).eval()
head.load_state_dict(torch.load(best_path, map_location="cpu"))
wrapper = ExportWrapper(FrozenSuperPoint(), head, grid=grid).eval()

onnx_path = str(pathlib.Path(CONFIG["out"]) / "distortion_head.onnx")
dummy_cur = torch.zeros(1, 1, P, P)
dummy_fp = torch.zeros(1, 1, P, P)
with torch.no_grad():
    expected = wrapper(dummy_cur, dummy_fp).cpu().numpy()

torch.onnx.export(
    wrapper, (dummy_cur, dummy_fp), onnx_path,
    opset_version=12, input_names=["image_cur", "image_fp"], output_names=["distortion"],
    dynamic_axes={"image_cur": {0: "B"}, "image_fp": {0: "B"}, "distortion": {0: "B"}},
)
print("exported", onnx_path, "|", os.path.getsize(onnx_path) // 1024, "KB")
print("distortion[13] = [corners(8), pose(3), matchability(1), coverage(1)]")

import onnx
onnx.checker.check_model(onnx.load(onnx_path))
import onnxruntime as ort
sess = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
ort_y = sess.run(["distortion"], {"image_cur": dummy_cur.numpy(),
                                  "image_fp": dummy_fp.numpy()})[0]
if ort_y.shape != (1, 13) or not np.isfinite(ort_y).all():
    raise RuntimeError(f"ONNX Runtime invalid output: shape={ort_y.shape}")
ort_error = float(np.max(np.abs(ort_y - expected)))
if ort_error > 1e-3:
    raise RuntimeError(f"ONNX Runtime/PyTorch max abs error {ort_error:.6g} exceeds 1e-3")
print(f"ONNX Runtime parity OK | max abs error {ort_error:.3g}")

net = cv2.dnn.readNetFromONNX(onnx_path)
net.setInput(dummy_cur.numpy(), "image_cur")
net.setInput(dummy_fp.numpy(), "image_fp")
cv_y = net.forward("distortion")
if cv_y.shape != (1, 13) or not np.isfinite(cv_y).all():
    raise RuntimeError(f"OpenCV DNN invalid output: shape={cv_y.shape}")
cv_error = float(np.max(np.abs(cv_y - expected)))
if cv_error > 1e-3:
    raise RuntimeError(f"OpenCV DNN/PyTorch max abs error {cv_error:.6g} exceeds 1e-3")
print(f"OpenCV DNN parity OK | max abs error {cv_error:.3g}")

""")

# --------------------------------------------------------------------------- #
md("## 8 · Artifacts\nDownload these from the **Output** tab (or the `/kaggle/working` panel).")
code(r"""
for f in sorted(pathlib.Path(CONFIG["out"]).glob("*")):
    print(f.name, f.stat().st_size // 1024, "KB")
""")

# --------------------------------------------------------------------------- #

nb = {
    "cells": [
        {"cell_type": t, "metadata": {},
         **({"source": s.splitlines(keepends=True)} if t == "markdown"
            else {"source": s.splitlines(keepends=True), "outputs": [], "execution_count": None})}
        for (t, s) in CELLS
    ],
    "metadata": {
        "kernelspec": {"display_name": "Python 3", "language": "python", "name": "python3"},
        "language_info": {"name": "python"},
        "accelerator": "GPU",
    },
    "nbformat": 4,
    "nbformat_minor": 5,
}

out = pathlib.Path(__file__).resolve().parent / "train_kaggle.ipynb"
out.write_text(json.dumps(nb, indent=1, ensure_ascii=False))
print("wrote", out, "|", len(CELLS), "cells")
