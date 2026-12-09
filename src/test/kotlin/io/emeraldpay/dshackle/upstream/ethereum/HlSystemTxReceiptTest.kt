package io.emeraldpay.dshackle.upstream.ethereum

import io.emeraldpay.dshackle.Global
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class HlSystemTxReceiptTest {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            """{"from":"0x2222222222222222222222222222222222222222"}                               | true""",
            """{"from":"0x6b9e773128f453f5c2c60935ee2de2cbc5390a24","cumulativeGasUsed":"0x0"}    | true""",
            """{"from":"0x200000000000000000000000000000000000012b","cumulativeGasUsed":"0x00"}   | true""",
            """{"from":"0x1111111111111111111111111111111111111111","cumulativeGasUsed":"0x5208"} | false""",
            """{"from":"0x1111111111111111111111111111111111111111","cumulativeGasUsed":"0x"}     | false""",
            """{"from":"0x1111111111111111111111111111111111111111"}                               | false""",
        ],
    )
    fun `system tx receipt is recognised by any sender`(receipt: String, expected: Boolean) {
        assertEquals(expected, isHlSystemTxReceipt(Global.objectMapper.readTree(receipt)))
    }
}
