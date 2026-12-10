package io.emeraldpay.dshackle.upstream.lowerbound

import io.emeraldpay.dshackle.Chain
import io.emeraldpay.dshackle.upstream.ChainCallError
import io.emeraldpay.dshackle.upstream.ChainResponse
import io.emeraldpay.dshackle.upstream.Head
import io.emeraldpay.dshackle.upstream.Upstream
import io.emeraldpay.dshackle.upstream.lowerbound.detector.RecursiveLowerBound
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import java.time.Duration

// Bounds from failed client calls are provisional: detection may replace them with lower values.
class ProvisionalLowerBoundTest {

    @Test
    fun `provisional bound is not the detected bound`() {
        val bounds = LowerBounds(Chain.ETHEREUM__MAINNET)
        bounds.updateBound(LowerBoundData(1000L, 100, LowerBoundType.STATE))
        bounds.updateBound(LowerBoundData(5000L, 200, LowerBoundType.STATE), provisional = true)

        assertEquals(5000L, bounds.getLastBound(LowerBoundType.STATE)!!.lowerBound)
        assertEquals(1000L, bounds.getLastDetectedBound(LowerBoundType.STATE)!!.lowerBound)
    }

    @Test
    fun `search starts from the detected bound, not a provisional one`() {
        val head = mock<Head> { on { getCurrentHeight() } doReturn 10_000L }
        val upstream = mock<Upstream> { on { getHead() } doReturn head }
        val bounds = LowerBounds(Chain.ETHEREUM__MAINNET)
        bounds.updateBound(LowerBoundData(1000L, 100, LowerBoundType.STATE))
        bounds.updateBound(LowerBoundData(9000L, 200, LowerBoundType.STATE), provisional = true)
        val search = RecursiveLowerBound(upstream, LowerBoundType.STATE, setOf("missing trie node"), bounds)

        val found = search.recursiveDetectLowerBound { block ->
            if (block >= 3000) {
                Mono.just(ChainResponse("\"0x1\"".toByteArray(), null))
            } else {
                Mono.just(ChainResponse(null, ChainCallError(-32000, "missing trie node", null)))
            }
        }

        StepVerifier.create(found)
            .assertNext { assertEquals(3000L, it.lowerBound) }
            .verifyComplete()
    }

    @Test
    fun `detected value replaces a higher provisional one`() {
        val detector = RepeatingDetector(1000L)

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .then { detector.updateLowerBound(5000, LowerBoundType.STATE) }
            .assertNext { assertEquals(5000L, it.lowerBound) }
            .thenAwait(Duration.ofMinutes(1))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .then { detector.updateLowerBound(4000, LowerBoundType.STATE) }
            .assertNext { assertEquals(4000L, it.lowerBound) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }
}

private class RepeatingDetector(private val bound: Long) : LowerBoundDetector(Chain.ETHEREUM__MAINNET) {
    override fun period(): Long = 1

    override fun internalDetectLowerBound() =
        reactor.core.publisher.Flux.just(LowerBoundData(bound, LowerBoundType.STATE))

    override fun types(): Set<LowerBoundType> = setOf(LowerBoundType.STATE)
}
