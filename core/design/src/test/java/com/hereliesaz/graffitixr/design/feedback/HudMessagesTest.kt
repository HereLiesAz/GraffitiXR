package com.hereliesaz.graffitixr.design.feedback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HudMessagesTest {

    @Test
    fun `a burst keeps the newest messages`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val seen = mutableListOf<String>()
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            HudMessages.messages.collect {
                seen += it.text
                gate.await()
            }
        }
        repeat(20) { HudMessages.show("$it") }
        gate.complete(Unit)
        collector.cancel()
        // The first is taken at once; of the rest only the newest eight wait.
        assertEquals(listOf("0") + (12..19).map { "$it" }, seen)
    }
}
