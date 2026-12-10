package io.emeraldpay.dshackle.upstream.lowerbound

import io.emeraldpay.dshackle.Chain
import org.slf4j.LoggerFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

fun Long.toHex() = "0x${this.toString(16)}"

abstract class LowerBoundDetector(
    chain: Chain,
) {
    protected val log = LoggerFactory.getLogger(this::class.java)

    protected val lowerBounds = LowerBounds(chain)
    private val lowerBoundSink = Sinks.many().multicast().directBestEffort<LowerBoundData>()

    fun detectLowerBound(manualBoundsService: ManualLowerBoundService): Flux<LowerBoundData> {
        val notProcessing = AtomicBoolean(true)

        // a bound from a failed client call only raises the bound, never to 1 or over a manual one;
        // it is provisional: the next detected value replaces it, even a lower one
        val provisional = lowerBoundSink.asFlux()
            .filter {
                !manualBoundsService.hasManualBound(it.type) &&
                    it.lowerBound > maxOf(lowerBounds.getLastBound(it.type)?.lowerBound ?: 0, 1L)
            }
            .map {
                lowerBounds.updateBound(it, provisional = true)
                it
            }

        val detected = Flux.interval(
            Duration.ofSeconds(15),
            Duration.ofMinutes(period()),
        )
            .filter { notProcessing.get() }
            .flatMap {
                if (types() == manualBoundsService.manualBoundTypes()) {
                    Flux.fromIterable(types())
                        .mapNotNull { manualBoundsService.manualLowerBound(it) }
                } else {
                    notProcessing.set(false)
                    Flux.merge(
                        internalDetectLowerBound()
                            .filter { !manualBoundsService.hasManualBound(it.type) }
                            .onErrorResume { Mono.just(LowerBoundData.default()) }
                            .switchIfEmpty(Flux.just(LowerBoundData.default()))
                            .doFinally { notProcessing.set(true) },
                        Flux.fromIterable(types())
                            .mapNotNull { manualBoundsService.manualLowerBound(it) },
                    )
                }
            }
            .filter {
                (it.lowerBound >= (lowerBounds.getLastDetectedBound(it.type)?.lowerBound ?: 0)) || it.lowerBound == 1L
            }
            .map {
                lowerBounds.updateBound(it)
                it
            }

        return Flux.merge(provisional, detected)
    }

    // in minutes
    protected abstract fun period(): Long

    protected abstract fun internalDetectLowerBound(): Flux<LowerBoundData>

    protected fun lowerBoundFrom(lowerBoundFrom: LowerBoundData, newType: LowerBoundType): LowerBoundData {
        val currentBound = lowerBounds.getLastDetectedBound(newType)
        if (currentBound == null || lowerBoundFrom.lowerBound >= currentBound.lowerBound) {
            return lowerBoundFrom.copy(type = newType)
        }
        return LowerBoundData(currentBound.lowerBound, newType)
    }

    abstract fun types(): Set<LowerBoundType>

    fun updateLowerBound(lowerBound: Long, type: LowerBoundType) {
        lowerBoundSink.emitNext(LowerBoundData(lowerBound, type)) { _, res -> res == Sinks.EmitResult.FAIL_NON_SERIALIZED }
    }

    fun predictLowerBound(type: LowerBoundType, timeOffsetSeconds: Long): Long {
        return lowerBounds.predictNextBound(type, timeOffsetSeconds)
    }
}
