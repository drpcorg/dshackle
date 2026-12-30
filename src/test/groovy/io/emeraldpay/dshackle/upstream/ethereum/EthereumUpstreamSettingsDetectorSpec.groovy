package io.emeraldpay.dshackle.upstream.ethereum

import io.emeraldpay.dshackle.Chain
import io.emeraldpay.dshackle.reader.Reader
import io.emeraldpay.dshackle.test.ApiReaderMock
import io.emeraldpay.dshackle.test.TestingCommons
import io.emeraldpay.dshackle.upstream.ChainRequest
import io.emeraldpay.dshackle.upstream.ChainResponse
import io.emeraldpay.dshackle.upstream.DefaultUpstream
import io.emeraldpay.dshackle.upstream.rpcclient.ListParams
import kotlin.Pair
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import spock.lang.Specification

import java.time.Duration

class EthereumUpstreamSettingsDetectorSpec extends Specification {

    def "Detect labels"() {
        setup:
        def up = TestingCommons.upstream(
                new ApiReaderMock().tap {
                    answer("web3_clientVersion", [], response)
                    answer("eth_blockNumber", [], "0x10df3e5")
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x10dccd5"], "")
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x2710"], "")
                    answer("eth_call", [[
                            "to": "0x53Daa71B04d589429f6d3DF52db123913B818F22",
                            "data": "0x51be4eaa",
                    ],
                            "latest",
                            [
                                    "0x53Daa71B04d589429f6d3DF52db123913B818F22": [
                                            "code": "0x6080604052348015600f57600080fd5b506004361060285760003560e01c806351be4eaa14602d575b600080fd5b60336047565b604051603e91906066565b60405180910390f35b60005a905090565b6000819050919050565b606081604f565b82525050565b6000602082019050607960008301846059565b9291505056fea26469706673582212201c0202887c1afe66974b06ee355dee07542bbc424cf4d1659c91f56c08c3dcc064736f6c63430008130033",
                                    ],
                            ]], gas)
                    answer("eth_getBlockByNumber", ["pending", false], null)
                }
        )
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)

        when:
        def act = detector.internalDetectLabels()
        then:
        def result = StepVerifier.create(act)
            .expectNext(
                    new Pair<String, String>("client_type", clientType),
                    new Pair<String, String>("client_version", version),
                    new Pair<String, String>("archive", "true"),
                    new Pair<String, String>("gas-limit", gasv),
            )
        if (extragas != null) {
            result.expectNext(new Pair<String, String>("extra_gas_limit", extragas))
        }
        result.expectNext(new Pair<String, String>("flashblocks", "false"))
        result.expectComplete().verify(Duration.ofSeconds(1))
        where:
        response                                              | gas         | gasv        | extragas    | clientType      |  version
        "Nethermind/v1.19.3+e8ac1da4/linux-x64/dotnet7.0.8"   | "0x2fa9dc2" | "50000000"  | "50000000"  | "nethermind"    |  "v1.19.3+e8ac1da4"
        "Geth/v1.12.0-stable-e501b3b0/linux-amd64/go1.20.3"   | "0x2fa9dc2" | "50000000"  | "50000000"  | "geth"          |  "v1.12.0-stable-e501b3b0"
        "Erigon/v1.12.0-stable-e501b3b0/linux-amd64/go1.20.3" | "0x2fa9dc2" | "50000000"  | "50000000"  | "erigon"        |  "v1.12.0-stable-e501b3b0"
        "Bor/v0.4.0/linux-amd64/go1.19.10"                    | "0x23c2f342"| "600000000" | "600000000" | "bor"           |  "v0.4.0"
    }

    def "Detect unknown client version formats"() {
        setup:
        def up = TestingCommons.upstream(
                new ApiReaderMock().tap {
                    answer("web3_clientVersion", [], response)
                    // Mock other calls to avoid complexity - only test client version parsing
                    answer("eth_blockNumber", [], "0x10df3e5")
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x10dccd5"], null)
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x2710"], null)
                    answer("eth_call", [[
                            "to": "0x53Daa71B04d589429f6d3DF52db123913B818F22",
                            "data": "0x51be4eaa",
                    ],
                            "latest",
                            [
                                    "0x53Daa71B04d589429f6d3DF52db123913B818F22": [
                                            "code": "0x6080604052348015600f57600080fd5b506004361060285760003560e01c806351be4eaa14602d575b600080fd5b60336047565b604051603e91906066565b60405180910390f35b60005a905090565b6000819050919050565b606081604f565b82525050565b6000602082019050607960008301846059565b9291505056fea26469706673582212201c0202887c1afe66974b06ee355dee07542bbc424cf4d1659c91f56c08c3dcc064736f6c63430008130033",
                                    ],
                            ]], null)
                    answer("eth_getBlockByNumber", ["pending", false], null)
                }
        )
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)

        when:
        def act = detector.internalDetectLabels()
        then:
        def result = StepVerifier.create(act)
        result.expectNext(new Pair<String, String>("client_type", clientType))
        result.expectNext(new Pair<String, String>("client_version", clientVersion))
        // Skip other labels - focus only on client type/version
        result.expectNext(new Pair<String, String>("archive", "false"))
        result.expectNext(new Pair<String, String>("flashblocks", "false"))
        result.expectComplete().verify(Duration.ofSeconds(1))
        
        where:
        response                           | clientType              | clientVersion
        // Type/Version formats
        "Monad/e1e25be"                   | "monad"                 | "e1e25be"
        "Monad/v0.9.3"                    | "monad"                 | "v0.9.3"
        "Monad/f9c50c1"                   | "monad"                 | "f9c50c1"
        "thirdweb/1.0"                    | "thirdweb"              | "1.0"
        "envio.dev/hyperrpc"              | "envio.dev"             | "hyperrpc"
        // Semver formats (should use "default client")
        "3.0.0-rc0"                       | "default client"        | "3.0.0-rc0"
        "0.17.0"                          | "default client"        | "0.17.0"
        "0.16.5"                          | "default client"        | "0.16.5"
        "0.14.4-rc1"                      | "default client"        | "0.14.4-rc1"
        "v1.29.0"                         | "default client"        | "v1.29.0"
        // Single words (no slashes or dots)
        "blockpi"                         | "blockpi"               | "unknown"
        "tomo-fullnode-testnet-03"        | "tomo-fullnode-testnet-03" | "unknown"
        "drpc-br-viction-testnet-02"      | "drpc-br-viction-testnet-02" | "unknown"
        "drpc-sgp-viction-mainnet-01"     | "drpc-sgp-viction-mainnet-01" | "unknown"
        "bh-rocks-rpc"                    | "bh-rocks-rpc"          | "unknown"
        "coin98-full-03"                  | "coin98-full-03"        | "unknown"
        "my-full-node"                    | "my-full-node"          | "unknown"
        "Amenemhat-viction"               | "amenemhat-viction"     | "unknown"
        "Thoth-Viction"                   | "thoth-viction"         | "unknown"
        "unnamed_GlTVHn"                  | "unnamed_gltvhn"        | "unknown"
        // Edge cases
        ""                                | "default client"        | "unknown"
        "/"                               | "default client"        | "unknown"
        "client/"                         | "client"                | "unknown"
        // Non-semver with dots (should fallback to default client)
        "1.0"                             | "default client"        | "1.0"
    }

    def "Not archival node if null response"() {
        setup:
        def up = TestingCommons.upstream(
                new ApiReaderMock().tap {
                    answer("web3_clientVersion", [], "Bor/v0.4.0/linux-amd64/go1.19.10")
                    answer("eth_blockNumber", [], "0x10df3e5")
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x10dccd5"], "")
                    answer("eth_getBalance", ["0x0000000000000000000000000000000000000000", "0x2710"], null)
                    answer("eth_getBlockByNumber", ["pending", false], null)
                }
        )
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)

        when:
        def act = detector.internalDetectLabels()
        then:
        StepVerifier.create(act)
                .expectNext(
                        new Pair<String, String>("client_type", "bor"),
                        new Pair<String, String>("client_version", "v0.4.0"),
                        new Pair<String, String>("archive", "false")
                )
                .expectNext(new Pair<String, String>("flashblocks", "false"))
                .expectComplete()
                .verify(Duration.ofSeconds(1))
    }

    def "No archive label if it is set manually"() {
        setup:
        def up = TestingCommons.upstream(
                new ApiReaderMock().tap {
                    answer("web3_clientVersion", [], "Bor/v0.4.0/linux-amd64/go1.19.10")
                    answer("eth_blockNumber", [], "0x10df3e5")
                },
                Map.of("archive", "false")
        )
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)

        when:
        def act = detector.internalDetectLabels()
        then:
        StepVerifier.create(act)
                .expectNext(
                        new Pair<String, String>("client_type", "bor"),
                        new Pair<String, String>("client_version", "v0.4.0"),
                )
                .expectComplete()
                .verify(Duration.ofSeconds(1))
    }

    def "Only default label"() {
        setup:
        def up = Mock(DefaultUpstream) {
            6 * getIngressReader() >> Mock(Reader) {
                1 * read(new ChainRequest("web3_clientVersion", new ListParams())) >>
                        Mono.just(new ChainResponse('no/v1.19.3+e8ac1da4/linux-x64/dotnet7.0.8'.getBytes(), null))
                1 * read(new ChainRequest("eth_blockNumber", new ListParams())) >>
                        Mono.just(new ChainResponse("\"0x10df3e5\"".getBytes(), null))
                1 * read(new ChainRequest("eth_getBalance", new ListParams(["0x0000000000000000000000000000000000000000", "0x10dccd5"]))) >>
                        Mono.error(new RuntimeException())
                1 * read(new ChainRequest("eth_getBalance", new ListParams(["0x0000000000000000000000000000000000000000", "0x2710"]))) >>
                        Mono.just(new ChainResponse("".getBytes(), null))
                1 * read(new ChainRequest("eth_call", new ListParams([
                                "to": "0x53Daa71B04d589429f6d3DF52db123913B818F22",
                                "data": "0x51be4eaa",
                        ],
                        "latest",
                        [
                                "0x53Daa71B04d589429f6d3DF52db123913B818F22": [
                                        "code": "0x6080604052348015600f57600080fd5b506004361060285760003560e01c806351be4eaa14602d575b600080fd5b60336047565b604051603e91906066565b60405180910390f35b60005a905090565b6000819050919050565b606081604f565b82525050565b6000602082019050607960008301846059565b9291505056fea26469706673582212201c0202887c1afe66974b06ee355dee07542bbc424cf4d1659c91f56c08c3dcc064736f6c63430008130033",
                                ],
                        ],
                ))) >>
                        Mono.just(new ChainResponse("".getBytes(), null))
                1 * read(new ChainRequest("eth_getBlockByNumber", new ListParams(["pending", false]))) >>
                        Mono.just(new ChainResponse("{}".getBytes(), null))
            }
            getLabels() >> []
        }
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)
        when:
        def act = detector.internalDetectLabels()
        then:
        StepVerifier.create(act)
            .expectNext(new Pair<String, String>("archive", "false"))
            .expectNext(new Pair<String, String>("flashblocks", "false"))
            .expectComplete()
            .verify(Duration.ofSeconds(1))
    }

    def "Detect client version"() {
        setup:
        def up = Mock(DefaultUpstream) {
            2 * getIngressReader() >> Mock(Reader) {
                1 * read(new ChainRequest("web3_clientVersion", new ListParams())) >>
                        Mono.just(new ChainResponse('"Erigon/v1.12.0-stable-e501b3b0/linux-amd64/go1.20.3"'.getBytes(), null))
            }
            1 * getLabels() >> List.of()
        }
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)
        when:
        def act = detector.detectClientVersion()
        then:
        StepVerifier.create(act)
            .expectNext("Erigon/v1.12.0-stable-e501b3b0/linux-amd64/go1.20.3")
            .expectComplete()
            .verify(Duration.ofSeconds(1))
    }

    // Regression: Moca Tendermint EVM returns a JSON string with raw, unescaped LFs:
    //   "Version dev ()\nCompiled at  using Go go1.23.11 (amd64)"
    // Jackson's default parser rejects this with "Illegal unquoted character (code 10)",
    // which previously caused EthereumUpstreamSettingsDetector to fail node type detection.
    def "Detect node type when client version contains unescaped control chars (Moca Tendermint)"() {
        setup:
        def rawVersion = "Version dev ()\nCompiled at  using Go go1.23.11 (amd64)"
        def jsonResultBytes = ('"' + rawVersion + '"').getBytes("UTF-8")
        def up = Mock(DefaultUpstream) {
            getId() >> "tiernet-us-east-bcn-05-moca-mainnet"
            6 * getIngressReader() >> Mock(Reader) {
                1 * read(new ChainRequest("web3_clientVersion", new ListParams())) >>
                        Mono.just(new ChainResponse(jsonResultBytes, null))
                1 * read(new ChainRequest("eth_blockNumber", new ListParams())) >>
                        Mono.just(new ChainResponse("\"0x10df3e5\"".getBytes(), null))
                1 * read(new ChainRequest("eth_getBalance", new ListParams(["0x0000000000000000000000000000000000000000", "0x10dccd5"]))) >>
                        Mono.error(new RuntimeException())
                1 * read(new ChainRequest("eth_getBalance", new ListParams(["0x0000000000000000000000000000000000000000", "0x2710"]))) >>
                        Mono.just(new ChainResponse("".getBytes(), null))
                1 * read(new ChainRequest("eth_call", new ListParams([
                                "to": "0x53Daa71B04d589429f6d3DF52db123913B818F22",
                                "data": "0x51be4eaa",
                        ],
                        "latest",
                        [
                                "0x53Daa71B04d589429f6d3DF52db123913B818F22": [
                                        "code": "0x6080604052348015600f57600080fd5b506004361060285760003560e01c806351be4eaa14602d575b600080fd5b60336047565b604051603e91906066565b60405180910390f35b60005a905090565b6000819050919050565b606081604f565b82525050565b6000602082019050607960008301846059565b9291505056fea26469706673582212201c0202887c1afe66974b06ee355dee07542bbc424cf4d1659c91f56c08c3dcc064736f6c63430008130033",
                                ],
                        ],
                ))) >>
                        Mono.just(new ChainResponse("".getBytes(), null))
                1 * read(new ChainRequest("eth_getBlockByNumber", new ListParams(["pending", false]))) >>
                        Mono.just(new ChainResponse("{}".getBytes(), null))
            }
            getLabels() >> []
        }
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)
        when:
        def act = detector.internalDetectLabels()
        then:
        // The detector must not crash on the unescaped LF. With ALLOW_UNQUOTED_CONTROL_CHARS
        // the JSON parses, and the resulting string runs through the existing
        // slash/semver/dot logic: no slash, not semver-like, contains a dot ->
        // client_type falls back to "default client" and client_version is the raw
        // version string (preserved as-is, including the embedded LF).
        StepVerifier.create(act)
            .expectNext(new Pair<String, String>("client_type", "default client"))
            .expectNext(new Pair<String, String>("client_version", rawVersion))
            .expectNext(new Pair<String, String>("archive", "false"))
            .expectNext(new Pair<String, String>("flashblocks", "false"))
            .expectComplete()
            .verify(Duration.ofSeconds(1))
    }

    def "detectClientVersion handles unescaped control chars in version string"() {
        setup:
        def rawVersion = "Version dev ()\nCompiled at  using Go go1.23.11 (amd64)"
        def jsonResultBytes = ('"' + rawVersion + '"').getBytes("UTF-8")
        def up = Mock(DefaultUpstream) {
            2 * getIngressReader() >> Mock(Reader) {
                1 * read(new ChainRequest("web3_clientVersion", new ListParams())) >>
                        Mono.just(new ChainResponse(jsonResultBytes, null))
            }
            1 * getLabels() >> List.of()
        }
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.ETHEREUM__MAINNET)
        when:
        def act = detector.detectClientVersion()
        then:
        // parseClientVersion only strips the outer JSON quotes; the embedded LF is
        // passed through unchanged. The important behavior is that it does not throw.
        StepVerifier.create(act)
            .expectNext(rawVersion)
            .expectComplete()
            .verify(Duration.ofSeconds(1))
    }

    def "Hyperliquid testnet archive detection needs state at genesis and near the head"() {
        given:
        def zero = "0x0000000000000000000000000000000000000000"
        def up = TestingCommons.upstream(
                new ApiReaderMock().tap {
                    answer("web3_clientVersion", [], "client/1.0")
                    answer("eth_blockNumber", [], "0x4000000")
                    answer("eth_getBalance", [zero, "0x208848d"], earliest)
                    answer("eth_getBalance", [zero, "0x3ffd8f0"], recent)
                    answer("eth_getBlockByNumber", ["pending", false], null)
                }
        )
        def detector = new EthereumUpstreamSettingsDetector(up, Chain.HYPERLIQUID__TESTNET)

        expect:
        StepVerifier.create(detector.internalDetectLabels().filter { it.first == "archive" })
                .expectNext(new Pair<String, String>("archive", expected))
                .expectComplete()
                .verify(Duration.ofSeconds(1))

        where:
        earliest | recent | expected
        "0x0"    | "0x0"  | "true"
        null     | "0x0"  | "false"
        "0x0"    | null   | "false"
    }

    def "Hyperliquid mainnet still probes the default archive height"() {
        expect:
        def reader = new EthereumArchiveBlockNumberReader(new ApiReaderMock())
        StepVerifier.create(reader.readEarliestBlock(Chain.HYPERLIQUID__MAINNET))
                .expectNext("0x2710")
                .verifyComplete()
    }
}
