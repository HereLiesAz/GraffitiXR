package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.util.PinnedFile
import java.io.File
import java.io.InputStream

/** One line-drawing network's file (see [PinnedFile]). */
class LineModel(
    file: File,
    url: String = URL_PINNED,
    bytes: Long = BYTES_PINNED,
    sha256: String = SHA256_PINNED,
    open: (String) -> InputStream = { PinnedFile.openHttps(it) },
) : PinnedFile(file, url, bytes, sha256, open) {
    companion object {
        // ── PINNED MODEL ────────────────────────────────────────────────────────────────────────
        // A third-party ONNX export of the authors' `opensketch_style` weights (the authors publish only
        // PyTorch, on Google Drive). Its output matches theirs to 3e-6; see docs/MODELS.md. The
        // revision is fixed and the hash checked, so a changed file is refused, not run.
        const val URL_PINNED = "https://huggingface.co/backnotprop/informative-drawings-image-to-opensketch-onnx/" +
            "resolve/b18595c10a34b8aa5f9a699029a6016602a1be0e/model.onnx"
        const val SHA256_PINNED = "4ed7a5c28aadf8655fbbafe0ed5340be2beab9ad1baa84894bbabeb5d5c9bb4b"
        const val BYTES_PINNED = 17_198_443L

        // The second pass: the authors' `anime_style` weights, exported to ONNX by a third party, checked
        // against the authors' PyTorch output (docs/MODELS.md).
        const val ANIME_URL = "https://huggingface.co/hironow/informative-drawings-anime-ONNX/" +
            "resolve/a692615551d9dcadc11cc5ad755846b767cb506a/onnx/anime_fp32.onnx"
        const val ANIME_SHA256 = "aee6918092a9e685f17c3149267faf27e7e883b8efac4607d966fd5ec685b1c0"
        const val ANIME_BYTES = 17_185_981L
        // ────────────────────────────────────────────────────────────────────────────────────────
    }
}
