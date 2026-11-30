# WebTransport4J low-level extraction

Adapted from `webtransport4j/webtransport4j` at
`cacc97edbca59606155c4809573291633f34d128`, onto Netty 4.2 at
`928c30080d0f3a38bbd475889ccef67ef5f6e949`.
Source copyright: 2026 Santhosh Mohan and the WebTransport4J Project,
Apache License 2.0. The adapted files retain attribution and identify modifications.

This change provides reusable transport primitives. It does **not** turn
`Http3ServerConnectionHandler` into a complete WebTransport server. No existing
HTTP/3 or QUIC pipeline changes behavior unless the new handlers are installed.
The new public APIs are additive and target Java 8.

## Extraction boundary

| WebTransport4J source | Netty destination or existing facility |
| --- | --- |
| `WebTransportCapsule`, `WebTransportCapsuleDecoder`, capsule writers | `Http3Capsule`, `Http3CapsuleDecoder`, `Http3CapsuleEncoder`: generic RFC 9297 framing without session registry, logging, or configuration dependencies |
| `WebTransportDatagramFrame`, `WebTransportDatagramDecoder`, datagram writers | `Http3DatagramFrame`, `Http3DatagramCodec`: RFC 9297 quarter-stream-ID framing, usable by other HTTP datagram extensions too |
| `WebTransportProtocolSpec`, pure methods in `WebTransportUtils` | `WebTransportHttp3`: draft-17 codepoints, application error mapping, stream preface writing, reliable reset offset calculation |
| `WebTransportUniStreamHeaderDecoder`, header portion of `WebTransportDetectorHandler` | `WebTransportStreamHeaderDecoder` and `WebTransportStreamHeader` event; accepts either a complete preface or an already consumed stream type |
| `Http3WtStreamFrameGuard` | `WebTransportHttp3FrameGuard`: optional boundary scanner rejecting misplaced WT_STREAM without waiting for a length field |
| `HmacQuicTokenHandler`, static/overlapping validation secrets | `codec-classes-quic` `HmacQuicTokenHandler`: independent Retry token authentication with ordered signing/validation keys |
| `ServerIdConnectionIdGenerator` | `codec-classes-quic` `ServerIdQuicConnectionIdGenerator`: cleartext routing prefix plus random suffix |
| QUIC varint routines | Reuse existing `Http3CodecUtils`; incremental decoding stays package-private |
| ByteBuf adapters and holders, stream data wrappers | Existing `ByteBuf`, `ByteBufHolder`, QUIC stream channels and raw payload buffers; do not add a second buffer/stream abstraction |
| Binary sources, chunked input/output, chunked write handler | Existing `ChunkedInput`, `ChunkedWriteHandler`, `ChunkedNioFile`, `ChunkedStream`; application source abstractions stay in WebTransport4J |
| IP filters, prefix trie, Bloom filter, per-IP rate limiting | Existing `handler.ipfilter` and traffic shaping APIs cover the transport filtering role. WebTransport4J's rule selection, probabilistic blocklist, counters, limits and backends remain application policy; they are not silently substituted for Netty's existing rule semantics |
| Raw handlers, stream/session factories, session manager, admission and flow-control policies | Remain in WebTransport4J: authorization, lifecycle, resource accounting and session routing are above these codecs |
| Token secret distribution/rotation scheduling, clustering, certificate watching, UDP tuning/polling, sniffer, MDC/tracing/metrics, circuit breaking, health, Spring/Quarkus/Reactor adapters, samples and benchmarks | Remain in WebTransport4J: deployment, observability, framework or application behavior rather than portable transport primitives |
| Native RESET_STREAM_AT and TLS exporter operations | Remain provided by the existing QUIC interfaces; the extraction only supplies pure wire-offset arithmetic, not a new native capability |

## Pipeline contracts

### Capsules

After a successful CONNECT and capsule negotiation, unwrap HTTP DATA payloads and
feed their concatenated bytes to `Http3CapsuleDecoder`. It emits reference-counted
`Http3Capsule` objects. Pass outbound capsules through `Http3CapsuleEncoder`, then
wrap the resulting bytes in HTTP DATA frames. HTTP DATA frame boundaries need not
align with capsule boundaries.

The decoder defaults to 65,536 payload bytes per capsule. A zero limit permits
empty capsules only. Oversized lengths fail before buffering the payload; a
partial capsule at EOF raises `CorruptedFrameException`. Applications must map
these failures to the protocol-appropriate stream termination. Unknown capsule
types are delivered; consumers must ignore unsupported types as required by
RFC 9297. Capsule payload semantics and session flow-control validation belong
to the extension using the capsule protocol.

### Datagrams

Install `Http3DatagramCodec` on the QUIC connection's datagram path. Each inbound
`ByteBuf` is exactly one complete QUIC DATAGRAM payload. The codec emits a
reference-counted `Http3DatagramFrame` with the full request stream ID. It checks
the quarter-stream-ID range before multiplication, avoiding overflow. Outbound
frames produce one buffer, with a retained payload component.

The caller negotiates `SETTINGS_H3_DATAGRAM`, checks the peer's datagram size
limit and request/session existence, and dispatches datagrams. No Context ID is
inserted: this is generic RFC 9297 HTTP/3 datagram framing. Malformed datagrams
raise `CorruptedFrameException`; the caller decides how to handle the error.

### Streams

Use `WebTransportHttp3.writeStreamHeader` only on locally initiated WebTransport
streams. It writes 0x41 for bidirectional streams or 0x54 for unidirectional
streams followed by the CONNECT stream ID. Responders on peer-initiated
bidirectional streams do not send another preface.

After selecting a WebTransport stream, install
`new WebTransportStreamHeaderDecoder(bidirectional, typeAlreadyConsumed)`.
For the existing HTTP/3 unknown-unidirectional-stream factory, select type 0x54
and use `(false, true)`. The decoder emits a `WebTransportStreamHeader` user event
before payload delivery and removes itself even when no payload has arrived.
Raw retained payload buffers then continue downstream. Session admission,
buffering streams arriving before CONNECT, and rejected-stream resets remain
the caller's responsibility. Bidirectional selection must happen before the
ordinary HTTP/3 request frame codec; this change does not install that selector.

For connections opting into WebTransport, place
`WebTransportHttp3FrameGuard.forRequestStream()` **before** the HTTP/3 frame
decoder on HTTP request/CONNECT streams, after selecting them as HTTP streams.
Do not put it on bidirectional WebTransport payload streams. Place
`UNIDIRECTIONAL_INSTALLER` before `Http3ConnectionHandler` on the parent QUIC
pipeline to guard control/push streams. QPACK and extension unidirectional
streams bypass the guard. A misplaced 0x41 closes the QUIC connection with
`H3_FRAME_UNEXPECTED`. Custom error callbacks support embedding/testing.

### QUIC Retry tokens and routing IDs

`HmacQuicTokenHandler(lifetimeMillis, activeKey, previousKey, ...)` signs with
the first key and accepts all supplied keys. Keys must contain at least 32
bytes. Construct replacement handlers to rotate keys and retain retired keys
for the outstanding token lifetime. Secret storage/distribution is external.
The no-argument constructor creates a private random key and a 60-second
lifetime. Tokens authenticate timestamp, source IP **and port**, and original
destination connection ID; future/expired tokens and invalid lengths fail.
Validation preserves buffer indices and uses constant-time MAC comparison.
The private versioned format differs from WebTransport4J's format. It is for
Retry only; it does not issue NEW_TOKEN tokens or prevent reuse within the
configured lifetime. It does not replace the existing token handler by default.

`ServerIdQuicConnectionIdGenerator` accepts a defensively copied 1–8 byte routing
prefix. Requested IDs must include at least eight random bytes and fit QUIC's
20-byte maximum. Prefix-only IDs accepted by the source implementation are
rejected. This cleartext deployment-specific format is **not** encrypted
QUIC-LB. Configure a compatible load balancer explicitly.

## References

- [HTTP Datagrams and Capsules, RFC 9297](https://www.rfc-editor.org/rfc/rfc9297.html)
- [QUIC, RFC 9000](https://www.rfc-editor.org/rfc/rfc9000.html)
- [WebTransport over HTTP/3, draft-17](https://www.ietf.org/archive/id/draft-ietf-webtrans-http3-17.html)

Draft-specific codepoints are deliberately identified as draft-17; they are
not a claim of conformance to a future final RFC. Full browser/session interop
requires the higher-level WebTransport4J implementation.

## Validation

Built with JDK 25 using the modules' Java 8 release target, including the local
macOS ARM64 native QUIC build. Both affected modules are verified with:

```sh
./mvnw -pl codec-http3,codec-classes-quic verify -Pleak -Dio.netty.allocator.type=pooled
.github/scripts/check_leak.sh <build-log>
```

The suites report 897 tests, 29 existing skips, and zero failures/errors. The
16 added tests cover fragmented/coalesced/empty/oversized/truncated capsules,
datagram range and reference ownership, stream event ordering, misplaced frame
markers, application error boundaries, reset offset overflow, token tampering,
IPv4/IPv6 address binding, expiration/future timestamps, overlapping keys, and
connection ID entropy bounds. Checkstyle and Revapi compatibility checks pass.
No full browser WebTransport interop was run; h3spec is skipped by the existing
platform configuration.
