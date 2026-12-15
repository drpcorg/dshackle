package io.emeraldpay.dshackle.upstream.error

import io.emeraldpay.dshackle.upstream.ChainRequest
import io.emeraldpay.dshackle.upstream.Head
import io.emeraldpay.dshackle.upstream.Upstream
import io.emeraldpay.dshackle.upstream.lowerbound.LowerBoundType
import io.emeraldpay.dshackle.upstream.rpcclient.ListParams
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.of
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.Mockito.anyLong
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class EthereumStateLowerBoundErrorHandlerTest {

    @ParameterizedTest
    @MethodSource("requests")
    fun `update lower bound`(request: ChainRequest) {
        val upstream = mockUpstreamWithHead(300_000_000L)
        val handler = EthereumStateLowerBoundErrorHandler

        handler.handle(upstream, request, "missing trie node d5648cc9aef48154159d53800f2f")

        verify(upstream).updateLowerBound(213229737, LowerBoundType.STATE)
    }

    @Test
    fun `no update lower bound if parsed tag exceeds head`() {
        val upstream = mockUpstreamWithHead(100_000_000L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_getBalance", ListParams("0x343", "0xCB5A0A8")),
            "missing trie node d5648cc9aef48154159d53800f2f",
        )

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `no update lower bound if parsed tag is the head`() {
        val upstream = mockUpstreamWithHead(0xCB5A0A8L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_getBalance", ListParams("0x343", "0xCB5A0A8")),
            "missing trie node d5648cc9aef48154159d53800f2f",
        )

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `reth pruned history error updates lower bound`() {
        val upstream = mockUpstreamWithHead(300_000_000L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_getBalance", ListParams("0x343", "0xCB5A0A8")),
            "pruned history unavailable: requested 213229736, earliest available 299990000",
        )

        verify(upstream).updateLowerBound(213229737, LowerBoundType.STATE)
    }

    @ParameterizedTest
    @MethodSource("notPrunedErrors")
    fun `no update lower bound for errors that don't mean pruned data`(error: String) {
        val upstream = mockUpstreamWithHead(300_000_000L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_call", ListParams("0x343", "0xCB5A0A8")),
            error,
        )

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `pruned state at block updates lower bound`() {
        val upstream = mockUpstreamWithHead(300_000_000L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_call", ListParams("0x343", "0xCB5A0A8")),
            "state at block #213229736 is pruned",
        )

        verify(upstream).updateLowerBound(213229737, LowerBoundType.STATE)
    }

    @Test
    fun `no update lower bound if head height is null`() {
        val upstream = mockUpstreamWithHead(null)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_getBalance", ListParams("0x343", "0xCB5A0A8")),
            "missing trie node d5648cc9aef48154159d53800f2f",
        )

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `no update lower bound for the Base prod incident value`() {
        val upstream = mockUpstreamWithHead(30_000_000L)

        EthereumStateLowerBoundErrorHandler.handle(
            upstream,
            ChainRequest("eth_getBalance", ListParams("0x343", "0xD150C7F1")),
            "missing trie node d5648cc9aef48154159d53800f2f",
        )

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    private fun mockUpstreamWithHead(height: Long?): Upstream {
        val head = mock<Head>()
        whenever(head.getCurrentHeight()).thenReturn(height)
        val upstream = mock<Upstream>()
        whenever(upstream.getHead()).thenReturn(head)
        return upstream
    }

    @Test
    fun `no update lower bound if error is not about state`() {
        val upstream = mock<Upstream>()
        val request = ChainRequest(
            "eth_getTransactionCount",
            ListParams("0x343", "0xCB5A0A8"),
        )
        val handler = EthereumStateLowerBoundErrorHandler

        handler.handle(upstream, request, "strange error")

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `no update lower bound if execution reverted`() {
        val upstream = mock<Upstream>()
        val request = ChainRequest(
            "eth_call",
            ListParams("0x343", "0xCB5A0A8"),
        )
        val handler = EthereumStateLowerBoundErrorHandler

        handler.handle(upstream, request, "execution reverted: Fallback not supported")

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    @Test
    fun `no update lower bound if there is a non-state method`() {
        val upstream = mock<Upstream>()
        val request = ChainRequest(
            "eth_getBlockByNumber",
            ListParams("0xCB5A0A8", true),
        )
        val handler = EthereumStateLowerBoundErrorHandler

        handler.handle(upstream, request, "missing trie node d5648cc9aef48154159d53800f2f")

        verify(upstream, never()).updateLowerBound(anyLong(), any())
    }

    companion object {
        @JvmStatic
        fun notPrunedErrors(): List<String> = listOf(
            "header not found",
            "block not found: 213229736",
            "block not found: not accepted yet: block 213229736",
            "state at block #213229736 is not available, block has not been executed yet (latest executed: #213229700)",
            "historical state at block #213229736 is inconsistent during pipeline sync: execution tip is #213229700",
            "classic execution not supported",
            "quantity not supported, just support tag as latest",
        )

        @JvmStatic
        fun requests(): List<Arguments> =
            listOf(
                of(ChainRequest("eth_getTransactionCount", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("eth_getCode", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("eth_estimateGas", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("eth_getBalance", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("debug_traceCall", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("eth_call", ListParams("0x343", "0xCB5A0A8"))),
                of(ChainRequest("eth_getProof", ListParams("0x343", "test", "0xCB5A0A8"))),
                of(ChainRequest("eth_getStorageAt", ListParams("0x343", "test", "0xCB5A0A8"))),
            )
    }
}
