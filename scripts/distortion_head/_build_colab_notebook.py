#!/usr/bin/env python3
"""Emit train_colab.ipynb from _build_kaggle_notebook.py's cells: Drive output, DTD corpus, resume, CPU export.

Regenerate with:  python3 _build_colab_notebook.py
"""
import json
import pathlib

HERE = pathlib.Path(__file__).resolve().parent
# The builder, minus its final write, leaves the notebook in `nb`.
source = (HERE / "_build_kaggle_notebook.py").read_text().split("\nout = pathlib.Path(__file__)")[0]
ns = {}
exec(compile(source, "_build_kaggle_notebook.py", "exec"), ns)
nb = ns["nb"]


def cell(kind, src):
    c = {"cell_type": kind, "metadata": {}, "source": src.strip("\n").splitlines(keepends=True)}
    if kind == "code":
        c.update(outputs=[], execution_count=None)
    return c


def edit(old, new):
    """Replace [old] in the one code cell that has it; a miss means the Kaggle builder moved."""
    hits = [c for c in nb["cells"] if c["cell_type"] == "code" and old in "".join(c["source"])]
    assert len(hits) == 1, (old, len(hits))
    hits[0]["source"] = "".join(hits[0]["source"]).replace(old, new).splitlines(keepends=True)


INTRO = """
# GraffitiXR: distortion head training (Colab)

1. **Runtime → Change runtime type → GPU**.
2. **Runtime → Run all**, and allow the Google Drive prompt.

Trains on synthetic warps of the Describable Textures Dataset, checks the ONNX export against
PyTorch in ONNX Runtime and OpenCV DNN, and leaves `head_best.pth`, `distortion_head.onnx` and
`metrics.json` in `MyDrive/graffitixr_distortion/`. If Colab disconnects, **Run all** again: it
resumes after the last finished epoch. Delete `resume_corr.pth` there to start over.

The numbers are measured on synthetic warps only. They do not show how it behaves on a phone.
"""

SETUP = """
import os, tarfile, urllib.request
from google.colab import drive
drive.mount("/content/drive")
OUT = "/content/drive/MyDrive/graffitixr_distortion"
CORPUS = "/content/dtd"  # local disk: reading images from Drive is far slower
os.makedirs(OUT, exist_ok=True)
if not os.path.isdir(os.path.join(CORPUS, "dtd", "images")):
    urllib.request.urlretrieve(
        "https://www.robots.ox.ac.uk/~vgg/data/dtd/download/dtd-r1.0.1.tar.gz", "/content/dtd.tar.gz")
    with tarfile.open("/content/dtd.tar.gz") as t:
        t.extractall(CORPUS, filter="data")
"""

nb["cells"][0] = cell("markdown", INTRO)
nb["cells"].insert(1, cell("code", SETUP))

# Corpus and outputs.
config = next(c for c in nb["cells"] if "def find_corpus" in "".join(c["source"]))
src = "".join(config["source"])
src = src[src.index("CONFIG = dict("):].replace("images=find_corpus()", "images=CORPUS").replace('out="/kaggle/working"', "out=OUT")
config["source"] = ("import os\n\n" + src).splitlines(keepends=True)
edit('CACHE = pathlib.Path("/kaggle/working/rpautrat_superpoint")', 'CACHE = pathlib.Path("/content/rpautrat_superpoint")')

# Resume after a disconnect.
edit('''    best = float("inf")
    for ep in range(CONFIG["epochs"]):''', '''    best, start = float("inf"), 0
    resume = out_dir / "resume_corr.pth"
    if resume.exists():
        s = torch.load(resume, map_location=DEVICE)
        head.load_state_dict(s["head"]); opt.load_state_dict(s["opt"])
        best, start = s["best"], s["epoch"] + 1
        print(f"resuming at epoch {start}, best corner_px={best:.2f}")
    for ep in range(start, CONFIG["epochs"]):''')
edit('''            print(f"  [*] new best corner_px={best:.2f} -> head_best.pth")
''', '''            print(f"  [*] new best corner_px={best:.2f} -> head_best.pth")
        torch.save({"head": head.state_dict(), "opt": opt.state_dict(), "best": best, "epoch": ep},
                   out_dir / "resume_corr.pth")
''')

# The backbone modules are shared with the training copy on the GPU; export wants everything on the CPU.
edit('ExportWrapper(FrozenSuperPoint(), head, grid=grid).eval()', 'ExportWrapper(FrozenSuperPoint(), head, grid=grid).cpu().eval()')
# The classic exporter keeps opset 12 in one file, which OpenCV DNN reads.
edit('wrapper, (dummy_cur, dummy_fp), onnx_path,', 'wrapper, (dummy_cur, dummy_fp), onnx_path, dynamo=False,')

FINAL = """
import json
best = DistortionHead(grid=CONFIG["grid"]).to(DEVICE)
best.load_state_dict(torch.load(os.path.join(OUT, "head_best.pth"), map_location=DEVICE))
_sp.to(DEVICE)
val = DataLoader(SyntheticHomographyDataset(CONFIG["images"], CONFIG["patch"], CONFIG["val_len"],
                 CONFIG["neg_prob"], CONFIG["max_tilt"], CONFIG["max_log2_scale"],
                 CONFIG["jitter_frac"], seed=12345), CONFIG["batch"], num_workers=CONFIG["workers"])
metrics = evaluate(best, val, CONFIG["grid"], max_batches=len(val))
with open(os.path.join(OUT, "metrics.json"), "w") as f:
    json.dump(metrics, f, indent=2)
print(metrics)
"""
export_at = next(i for i, c in enumerate(nb["cells"]) if "torch.onnx.export(" in "".join(c["source"]))
nb["cells"][export_at - 1:export_at - 1] = [
    cell("markdown", "## Validation of the best head\nThe whole validation set, on warps not used to pick it."),
    cell("code", FINAL),
]
nb["cells"][-2] = cell("markdown", "## 8 · Artifacts\nIn `MyDrive/graffitixr_distortion/`.")
nb["metadata"]["colab"] = {"provenance": []}
nb["metadata"]["accelerator"] = "GPU"
(HERE / "train_colab.ipynb").write_text(json.dumps(nb, indent=1, ensure_ascii=False) + "\n")
print("wrote train_colab.ipynb |", len(nb["cells"]), "cells")
