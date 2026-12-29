package com.hereliesaz.graffitixr

/** What to do with a `.fux` another app handed in. The activity is exported, so any app can. */
internal object SharedProjectPolicy {
    /** Held while frozen: importing could swap the traced artwork out from under the artist. */
    fun shouldImport(pending: Boolean, frozen: Boolean): Boolean = pending && !frozen

    /** Another app must not switch the artist away from the project they have open. */
    fun openAfterImport(openProjectId: String?): Boolean = openProjectId == null
}
