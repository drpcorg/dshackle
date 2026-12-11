package io.emeraldpay.dshackle.upstream.lowerbound

import com.google.common.util.concurrent.AtomicDouble
import io.emeraldpay.dshackle.Chain
import org.apache.commons.math3.stat.regression.SimpleRegression
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.roundToLong

class LowerBounds(
    val chain: Chain,
) {
    companion object {
        private const val MAX_BOUNDS = 3
    }

    private val averageSpeed = chain.averageRemoveDataSpeed

    private val lowerBounds = ConcurrentHashMap<LowerBoundType, LowerBoundCoeffs>()

    // last bound found by detection or set manually; live bounds from failed calls are not here
    private val detectedBounds = ConcurrentHashMap<LowerBoundType, LowerBoundData>()
    private val liveTypes = ConcurrentHashMap.newKeySet<LowerBoundType>()

    fun updateBound(newBound: LowerBoundData, live: Boolean = false) {
        val replacesLive = if (live) {
            liveTypes.add(newBound.type)
            false
        } else {
            detectedBounds[newBound.type] = newBound
            liveTypes.remove(newBound.type)
        }
        if (lowerBounds.containsKey(newBound.type)) {
            val lowerBoundCoeffs = lowerBounds[newBound.type]!!
            val lastBound = lowerBoundCoeffs.getLastBound()

            if (live || replacesLive) {
                // live bounds and the detection replacing them restart the prediction, even in the same second
                lowerBoundCoeffs.updateCoeffs(
                    if (newBound.lowerBound == 1L) 0.0 else averageSpeed,
                    if (newBound.lowerBound == 1L) 1.0 else calculateB(newBound),
                )
                lowerBoundCoeffs.clearBounds()
                lowerBoundCoeffs.addBound(newBound)
            } else if (newBound.timestamp != lastBound.timestamp) {
                // we add only bounds with different timestamps
                if (newBound.lowerBound == 1L) {
                    // this is the fully archival node, so there is no need to accumulate bounds and calculate the coeffs
                    lowerBoundCoeffs.updateCoeffs(0.0, 1.0)
                    lowerBoundCoeffs.clearBounds()
                    lowerBoundCoeffs.addBound(newBound)
                } else if (newBound.lowerBound < lastBound.lowerBound || (newBound.lowerBound - lastBound.lowerBound) >= 100000) {
                    lowerBoundCoeffs.updateCoeffs(averageSpeed, calculateB(newBound))
                    lowerBoundCoeffs.clearBounds()
                    lowerBoundCoeffs.addBound(newBound)
                } else {
                    // accumulate up to MAX_BOUNDS and preserve this size
                    if (lowerBoundCoeffs.boundsSize() == MAX_BOUNDS) {
                        lowerBoundCoeffs.removeFirst()
                    }
                    lowerBoundCoeffs.addBound(newBound)
                    if (lowerBoundCoeffs.boundsSize() < MAX_BOUNDS) {
                        // calculate coeffs based on the average speed until we accumulate al least MAX_BOUNDS bounds
                        lowerBoundCoeffs.updateCoeffs(averageSpeed, calculateB(newBound))
                    } else {
                        // having MAX_BOUNDS bounds we can use linear regression
                        lowerBoundCoeffs.train()
                    }
                }
            }
        } else {
            // add new bound if it hasn't existed yet
            lowerBounds[newBound.type] = LowerBoundCoeffs()
                .apply {
                    addBound(newBound)
                    if (newBound.lowerBound == 1L) {
                        // this is the fully archival node
                        updateCoeffs(0.0, 1.0)
                    } else {
                        // otherwise we calculate the coeffs based on the average speed
                        updateCoeffs(averageSpeed, calculateB(newBound))
                    }
                }
        }
    }

    fun predictNextBound(type: LowerBoundType, timeOffsetSeconds: Long): Long {
        val lowerBoundCoeffs = lowerBounds[type] ?: return 0

        val xTime = Instant.now().plus(timeOffsetSeconds, ChronoUnit.SECONDS).epochSecond

        return (lowerBoundCoeffs.k.get() * xTime + lowerBoundCoeffs.b.get()).roundToLong()
    }

    fun predictNextBoundAtSpecificTime(type: LowerBoundType, timestamp: Long): Long {
        val lowerBoundCoeffs = lowerBounds[type] ?: return 0

        return (lowerBoundCoeffs.k.get() * timestamp + lowerBoundCoeffs.b.get()).roundToLong()
    }

    fun getLastBound(type: LowerBoundType): LowerBoundData? {
        return lowerBounds[type]?.getLastBound()
    }

    fun getLastDetectedBound(type: LowerBoundType): LowerBoundData? {
        return detectedBounds[type]
    }

    // the last bound came from a failed client call
    fun isLive(type: LowerBoundType): Boolean = type in liveTypes

    // the bound the last re-testing search split at
    private val splitBounds = ConcurrentHashMap<LowerBoundType, LowerBoundData>()

    fun setSplitBound(bound: LowerBoundData) {
        splitBounds[bound.type] = bound
    }

    fun getSplitBound(type: LowerBoundType): LowerBoundData? = splitBounds[type]

    fun getAllBounds(type: LowerBoundType): List<LowerBoundData> {
        return lowerBounds[type]?.lowerBounds?.toList() ?: emptyList()
    }

    private fun calculateB(bound: LowerBoundData): Double {
        return bound.lowerBound.toDouble() - (averageSpeed * bound.timestamp)
    }

    // to predict the next lower bound we use linear regression, y = kx + b,
    // where x - current time, y - the predicted bound, k and b - coefficients
    // to achieve that we accumulate up to max bounds (3 by default) and then calculate the coefficients using the regression lib
    // having these coeffs we can predict the next bound in the predictNextBound() method
    private class LowerBoundCoeffs {
        val lowerBounds = ConcurrentLinkedDeque<LowerBoundData>()
        val k = AtomicDouble()
        val b = AtomicDouble()

        fun addBound(bound: LowerBoundData) {
            lowerBounds.add(bound)
        }

        fun updateCoeffs(newK: Double, newB: Double) {
            k.set(newK)
            b.set(newB)
        }

        fun clearBounds() {
            lowerBounds.clear()
        }

        fun removeFirst() {
            lowerBounds.removeFirst()
        }

        fun boundsSize(): Int = lowerBounds.size

        fun getLastBound(): LowerBoundData = lowerBounds.last

        fun train() {
            val regression = SimpleRegression()

            lowerBounds.forEach {
                regression.addObservation(doubleArrayOf(it.timestamp.toDouble()), it.lowerBound.toDouble())
            }

            // we want our line to go through the last point in terms of the function k(y-y(t))+b
            updateCoeffs(regression.slope, lowerBounds.last.lowerBound.toDouble() - regression.slope * lowerBounds.last.timestamp)
        }
    }
}
