package io.emeraldpay.dshackle.upstream.lowerbound

import io.emeraldpay.dshackle.Chain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import reactor.core.publisher.Flux
import reactor.test.StepVerifier
import java.time.Duration

class LowerBoundDetectorTest {

    @Test
    fun `receive only manual bounds`() {
        val detector = TestLowerBoundDetector()
        val manualBoundService = mock<ManualLowerBoundService> {
            on { manualBoundTypes() } doReturn setOf(LowerBoundType.STATE, LowerBoundType.BLOCK)
            on { hasManualBound(LowerBoundType.STATE) } doReturn true
            on { hasManualBound(LowerBoundType.BLOCK) } doReturn true
            on { manualLowerBound(LowerBoundType.STATE) } doReturn LowerBoundData(50L, 1000, LowerBoundType.STATE)
            on { manualLowerBound(LowerBoundType.BLOCK) } doReturn LowerBoundData(80L, 1000, LowerBoundType.BLOCK)
        }

        StepVerifier.withVirtualTime { detector.detectLowerBound(manualBoundService) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .expectNextSequence(
                setOf(
                    LowerBoundData(50L, 1000, LowerBoundType.STATE),
                    LowerBoundData(80L, 1000, LowerBoundType.BLOCK),
                ),
            )
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `receive one manual and one calculated bounds`() {
        val detector = TestLowerBoundDetector()
        val manualBoundService = mock<ManualLowerBoundService> {
            on { manualBoundTypes() } doReturn setOf(LowerBoundType.STATE)
            on { hasManualBound(LowerBoundType.STATE) } doReturn true
            on { hasManualBound(LowerBoundType.BLOCK) } doReturn false
            on { manualLowerBound(LowerBoundType.STATE) } doReturn LowerBoundData(50L, 1000, LowerBoundType.STATE)
            on { manualLowerBound(LowerBoundType.BLOCK) } doReturn null
        }

        StepVerifier.withVirtualTime { detector.detectLowerBound(manualBoundService) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .expectNextSequence(
                setOf(
                    LowerBoundData(5000L, 1000, LowerBoundType.BLOCK),
                    LowerBoundData(50L, 1000, LowerBoundType.STATE),
                ),
            )
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `receive only calculated bounds`() {
        val detector = TestLowerBoundDetector()
        val manualBoundService = BaseManualLowerBoundService(mock(), emptyMap())

        StepVerifier.withVirtualTime { detector.detectLowerBound(manualBoundService) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .expectNextSequence(
                setOf(
                    LowerBoundData(1000L, 1000, LowerBoundType.STATE),
                    LowerBoundData(5000L, 1000, LowerBoundType.BLOCK),
                ),
            )
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `pushed bounds only raise the bound and never reset it to 1`() {
        val detector = TestLowerBoundDetector()

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .expectNextCount(2)
            .then {
                detector.updateLowerBound(1, LowerBoundType.STATE)
                detector.updateLowerBound(500, LowerBoundType.STATE)
                detector.updateLowerBound(1000, LowerBoundType.STATE)
                detector.updateLowerBound(2000, LowerBoundType.STATE)
            }
            .assertNext { assertEquals(LowerBoundData(2000L, it.timestamp, LowerBoundType.STATE), it) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `pushed 1 is ignored before the first bound`() {
        val detector = TestLowerBoundDetector()

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .then { detector.updateLowerBound(1, LowerBoundType.STATE) }
            .expectNoEvent(Duration.ofSeconds(14))
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `pushed bounds are ignored for a manual type`() {
        val detector = TestLowerBoundDetector()
        val manualBoundService = mock<ManualLowerBoundService> {
            on { manualBoundTypes() } doReturn setOf(LowerBoundType.STATE)
            on { hasManualBound(LowerBoundType.STATE) } doReturn true
            on { hasManualBound(LowerBoundType.BLOCK) } doReturn false
            on { manualLowerBound(LowerBoundType.STATE) } doReturn LowerBoundData(50L, 1000, LowerBoundType.STATE)
            on { manualLowerBound(LowerBoundType.BLOCK) } doReturn null
        }

        StepVerifier.withVirtualTime { detector.detectLowerBound(manualBoundService) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .expectNextCount(2)
            .then {
                detector.updateLowerBound(1, LowerBoundType.STATE)
                detector.updateLowerBound(9000, LowerBoundType.STATE)
                detector.updateLowerBound(6000, LowerBoundType.BLOCK)
            }
            .assertNext { assertEquals(LowerBoundData(6000L, it.timestamp, LowerBoundType.BLOCK), it) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }

    @Test
    fun `detected 1 still resets the bound`() {
        val detector = SequenceLowerBoundDetector(listOf(1000L, 1L))

        StepVerifier.withVirtualTime { detector.detectLowerBound(NoopManualLowerBoundService()) }
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(15))
            .assertNext { assertEquals(1000L, it.lowerBound) }
            .thenAwait(Duration.ofMinutes(1))
            .assertNext { assertEquals(1L, it.lowerBound) }
            .thenCancel()
            .verify(Duration.ofSeconds(3))
    }
}

private class SequenceLowerBoundDetector(private val bounds: List<Long>) : LowerBoundDetector(Chain.CORE__MAINNET) {
    private var call = 0

    override fun period(): Long = 1

    override fun internalDetectLowerBound(): Flux<LowerBoundData> =
        Flux.just(LowerBoundData(bounds[minOf(call++, bounds.size - 1)], 1000, LowerBoundType.STATE))

    override fun types(): Set<LowerBoundType> = setOf(LowerBoundType.STATE)
}

private class TestLowerBoundDetector : LowerBoundDetector(Chain.CORE__MAINNET) {
    override fun period(): Long {
        return 1
    }

    override fun internalDetectLowerBound(): Flux<LowerBoundData> {
        return Flux.just(
            LowerBoundData(1000L, 1000, LowerBoundType.STATE),
            LowerBoundData(5000L, 1000, LowerBoundType.BLOCK),
        )
    }

    override fun types(): Set<LowerBoundType> {
        return setOf(LowerBoundType.STATE, LowerBoundType.BLOCK)
    }
}
