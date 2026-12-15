package io.emeraldpay.dshackle.upstream.error

import io.emeraldpay.dshackle.upstream.ChainRequest
import io.emeraldpay.dshackle.upstream.Upstream
import io.emeraldpay.dshackle.upstream.lowerbound.LowerBoundType
import io.emeraldpay.dshackle.upstream.rpcclient.ListParams
import org.slf4j.LoggerFactory

abstract class EthereumLowerBoundErrorHandler : ErrorHandler {
    protected val log = LoggerFactory.getLogger(this::class.java)

    // the block exists but the node hasn't reached it yet: says nothing about pruned data
    private val notYetErrors = setOf("executed yet", "accepted yet", "during pipeline sync")

    override fun handle(upstream: Upstream, request: ChainRequest, errorMessage: String?) {
        try {
            if (canHandle(request, errorMessage) && notYetErrors.none { errorMessage?.contains(it) ?: false }) {
                parseTagParam(request, tagIndex(request.method))?.let { parsed ->
                    val currentHeight = upstream.getHead().getCurrentHeight()
                    if (currentHeight == null) {
                        log.warn(
                            "Skip {} lower bound update for {}: head height unknown (parsed={})",
                            type(),
                            upstream.getId(),
                            parsed,
                        )
                        return@let
                    }
                    if (parsed >= currentHeight) {
                        log.warn(
                            "Skip {} lower bound update for {}: parsed tag {} is not below head {}",
                            type(),
                            upstream.getId(),
                            parsed,
                            currentHeight,
                        )
                        return@let
                    }
                    // the failed block has no data, so data can start at the next one at the earliest
                    upstream.updateLowerBound(parsed + 1, type())
                }
            }
        } catch (e: RuntimeException) {
            log.warn("Couldn't update the {} lower bound of {}, reason - {}", type(), upstream.getId(), e.message)
        }
    }

    protected abstract fun tagIndex(method: String): Int

    protected abstract fun type(): LowerBoundType

    private fun parseTagParam(request: ChainRequest, tagIndex: Int): Long? {
        if (tagIndex != -1 && request.params is ListParams) {
            val params = request.params.list
            if (params.size >= tagIndex) {
                val tag = params[tagIndex]
                if (tag is String && tag.startsWith("0x")) {
                    return tag.substring(2).toLong(16)
                }
            }
        }
        return null
    }
}
