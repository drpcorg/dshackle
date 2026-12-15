package io.emeraldpay.dshackle.upstream.lowerbound

import io.emeraldpay.dshackle.Chain
import io.emeraldpay.dshackle.upstream.ChainCallError
import io.emeraldpay.dshackle.upstream.ChainResponse
import io.emeraldpay.dshackle.upstream.Head
import io.emeraldpay.dshackle.upstream.Upstream
import io.emeraldpay.dshackle.upstream.lowerbound.detector.RecursiveLowerBound
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import java.time.Duration

// A bound from a failed client call (live) raises the bound at once; the next search splits there.
class LiveLowerBoundTest {

    @Test
    fun `live bound is not the detected bound`() {
        val bounds = LowerBounds(Chain.ETHEREUM__MAINNET)
        bounds.updateBound(LowerBoundData(1000L, 100, LowerBoundType.STATE))
        bounds.updateBound(LowerBoundData(5000L, 200, LowerBoundType.STATE), live = true)

        assertEquals(5000L, bounds.getLastBound(LowerBoundType.STATE)!!.lowerBound)
        assertEquals(1000L, bounds.getLastDetectedBound(LowerBoundType.STATE)!!.lowerBound)
        assertTrue(bounds.isLive(LowerBoundType.STATE))

        bounds.updateBound(LowerBoundData(1000L, 200, LowerBoundType.STATE))
        assertEquals(1000L, bounds.getLastBound(LowerBoundType.STATE)!!.lowerBound)
        assertFalse(bounds.isLive(LowerBoundType.STATE))
    }

    @Test
    fun `search splits at the live bound and finds the range that ends at the head`() {
        // a request failed at 3000: data at [100, 1000) and (5000, 10000], a hole in between
        val bounds = liveBounds(detected = 500, live = 3001)
        val probed = mutableListOf<Long>()

        StepVerifier.create(retestingSearch(bounds).recursiveDetectLowerBound { block -> probed.add(block); dataAt(block, block in 100 until 1000 || block > 5000) })
            .assertNext { assertEquals(5001L, it.lowerBound) }
            .verifyComplete()
        assertEquals(3000L, probed.first())
        assertTrue(probed.drop(1).all { it > 3000 })
    }

    @Test
    fun `search split at the live bound goes down when the failed block has data`() {
        val bounds = liveBounds(detected = 500, live = 3001)

        StepVerifier.create(retestingSearch(bounds).recursiveDetectLowerBound { block -> dataAt(block, block >= 500) })
            .assertNext { assertEquals(500L, it.lowerBound) }
            .verifyComplete()
    }

    @Test
    fun `lower result of a re-tested type replaces the live bound`() {
        val detector = SequenceDetector(listOf(1000L, 1000L), retested = true)

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .then { detector.updateLowerBound(5000, LowerBoundType.STATE) }
            .assertNext { assertEquals(5000L, it.lowerBound) }
            .thenAwait(Duration.ofMinutes(1))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `live bound that came after the split wins`() {
        val detector = SequenceDetector(listOf(1000L, 1000L), retested = true, liveDuringSearch = 5000L)

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .thenAwait(Duration.ofMinutes(1))
            .assertNext { assertEquals(5000L, it.lowerBound) }
            .expectNoEvent(Duration.ofSeconds(30))
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `live bound stays over a lower value of a type that isn't re-tested`() {
        val detector = SequenceDetector(listOf(1000L, 1000L, 1L))

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .then { detector.updateLowerBound(5000, LowerBoundType.STATE) }
            .assertNext { assertEquals(5000L, it.lowerBound) }
            // neither the lower value nor an archive claim goes below the live bound
            .expectNoEvent(Duration.ofMinutes(2))
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `higher detected value replaces a live bound`() {
        val detector = SequenceDetector(listOf(1000L, 6000L))

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .then { detector.updateLowerBound(5000, LowerBoundType.STATE) }
            .assertNext { assertEquals(5000L, it.lowerBound) }
            .thenAwait(Duration.ofMinutes(1))
            .assertNext { assertEquals(6000L, it.lowerBound) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    private fun liveBounds(detected: Long, live: Long) = LowerBounds(Chain.ETHEREUM__MAINNET).apply {
        updateBound(LowerBoundData(detected, 100, LowerBoundType.STATE))
        updateBound(LowerBoundData(live, 200, LowerBoundType.STATE), live = true)
    }

    private fun retestingSearch(bounds: LowerBounds): RecursiveLowerBound {
        val head = mock<Head> { on { getCurrentHeight() } doReturn 10_000L }
        val upstream = mock<Upstream> { on { getHead() } doReturn head }
        return RecursiveLowerBound(upstream, LowerBoundType.STATE, setOf("missing trie node"), bounds, retest = true)
    }

    private fun dataAt(block: Long, available: Boolean): Mono<ChainResponse> =
        if (available) {
            Mono.just(ChainResponse("\"0x1\"".toByteArray(), null))
        } else {
            Mono.just(ChainResponse(null, ChainCallError(-32000, "missing trie node", null)))
        }
}

// detects the given values in turn, then repeats the last one; a re-testing one records the split
// like RecursiveLowerBound, and may get a failed call (liveDuringSearch) after splitting
private class SequenceDetector(
    private val values: List<Long>,
    private val retested: Boolean = false,
    private val liveDuringSearch: Long? = null,
) : LowerBoundDetector(Chain.ETHEREUM__MAINNET) {
    private var call = 0

    override fun period(): Long = 1

    override fun internalDetectLowerBound(): Flux<LowerBoundData> {
        val value = values[minOf(call++, values.size - 1)]
        lowerBounds.getLastBound(LowerBoundType.STATE)?.let { lowerBounds.setSplitBound(it) }
        if (call > 1) {
            liveDuringSearch?.let { updateLowerBound(it, LowerBoundType.STATE) }
        }
        return Flux.just(LowerBoundData(value, LowerBoundType.STATE))
    }

    override fun retestedTypes(): Set<LowerBoundType> = if (retested) setOf(LowerBoundType.STATE) else emptySet()

    override fun types(): Set<LowerBoundType> = setOf(LowerBoundType.STATE)
}
