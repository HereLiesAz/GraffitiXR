package com.hereliesaz.graffitixr.common.model

import android.net.Uri
import androidx.compose.ui.geometry.Offset
import kotlinx.serialization.Serializable
import com.hereliesaz.graffitixr.common.serialization.UriSerializer
import com.hereliesaz.graffitixr.common.serialization.OffsetSerializer
import java.util.UUID

@Serializable
data class OverlayLayer(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Layer",
    @Serializable(with = UriSerializer::class)
    val uri: Uri,
    val scale: Float = 1.0f,
    @Serializable(with = OffsetSerializer::class)
    val offset: Offset = Offset.Zero,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val opacity: Float = 1.0f,
    val blendMode: BlendMode = BlendMode.SrcOver,
    val brightness: Float = 0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    // Neutral colour-balance multiplier is 1.0 (matches Layer/LegacyVisuals). The old 0f default
    // meant a save missing these keys decoded to 0 and rendered every channel black on load.
    val colorBalanceR: Float = 1.0f,
    val colorBalanceG: Float = 1.0f,
    val colorBalanceB: Float = 1.0f,
    val isImageLocked: Boolean = false,
    val isVisible: Boolean = true,
    val isLinked: Boolean = false,
    val isInverted: Boolean = false,
    /** See [Layer.isSketch] — the effects persist as flags and are re-derived from [uri] on load. */
    val isSketch: Boolean = false,
    val isSubjectIsolated: Boolean = false,
    /** See [Layer.isStencil]. */
    val isStencil: Boolean = false,
    val stencilView: StencilView = StencilView.ALL,
    val stencilVisibleLayers: Int? = null,
    val stencilSheets: List<StencilSheetSource> = emptyList(),
    val stencilDark: Boolean = true,
    /** See [Layer.originalUri]. */
    @Serializable(with = UriSerializer::class)
    val originalUri: Uri? = null,
)
