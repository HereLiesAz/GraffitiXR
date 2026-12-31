# Depth Anything 3 relocalization test

`da3_reloc_test.ipynb` (Colab, GPU) asks whether DA3-Small finds a saved wall where the app's matcher cannot.
It scores three things against spots you click: the matcher (SuperPoint, ratio test, homography), DA3's depth
and pose alone, and the matcher restricted to DA3's guess. No metric scale is used.

Put the photos in `MyDrive/graffitixr_da3/`, with the saved view named `reference.jpg`. It writes
`metrics.json` and marked-up photos in `out/`.

The matcher here is a stand-in for the engine's, not a copy of it. A DA3 win is a reason to try it on the
phone, not proof that it will run or help there.
