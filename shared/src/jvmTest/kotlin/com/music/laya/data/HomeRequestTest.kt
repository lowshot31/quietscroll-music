package com.music.laya.data
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
class HomeRequestTest {
    @Test fun emptySuccessfulRequestStillCompletes() = runBlocking {
        assertEquals(emptyList(), boundedHomeRequest { Result.success(emptyList<String>()) }.getOrThrow())
    }
    @Test fun stalledRequestReturnsATerminalFailure() = runBlocking {
        assertTrue(boundedHomeRequest<String>(timeoutMillis = 30) { awaitCancellation() }.isFailure)
    }
    @Test fun callerCancellationIsNotChangedIntoAnEmptyPage() = runBlocking {
        assertFailsWith<CancellationException> { boundedHomeRequest<String> { throw CancellationException("cancelled") } }
        Unit
    }
}
