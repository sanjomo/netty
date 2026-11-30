/*
 * Copyright 2026 The Netty Project
 * Copyright 2026 Santhosh Mohan and the WebTransport4J Project
 *
 * Adapted from WebTransport4J; modified for Netty APIs and validation.
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package io.netty.handler.codec.http3;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.quic.QuicChannel;
import io.netty.handler.codec.quic.QuicStreamChannel;
import io.netty.handler.codec.quic.QuicStreamType;
import io.netty.util.ReferenceCountUtil;

import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Optional HTTP/3 frame boundary guard for WebTransport Draft-17 Section 4.3.
 * Install before the HTTP/3 frame decoder, after selecting HTTP streams. Do not
 * place on a bidirectional WebTransport data stream.
 *
 * <p>Per {@code draft-ietf-webtrans-http3-17} Section 4.3, endpoints MUST NOT send {@code
 * WT_STREAM} ({@code 0x41}) as a frame type on HTTP/3 streams other than as the very first bytes
 * sent by the initiator of a bidirectional stream. Receiving {@code 0x41} in any other circumstance
 * (such as on an HTTP/3 control stream, push stream, after initial {@code HEADERS} on a request or
 * {@code CONNECT} stream, or from the responder of a request stream) MUST be treated as a
 * connection error of type {@code H3_FRAME_UNEXPECTED} ({@code 0x0105}).
 *
 * <p>Because {@code WT_STREAM} has no HTTP/3 {@code Length} field, inspecting raw frame-type
 * boundaries ahead of Netty's {@code Http3FrameCodec} guarantees immediate {@code 0x0105}
 * termination without stalling on missing length bytes or misreporting {@code H3_FRAME_ERROR}
 * ({@code 0x0106}) at stream EOF.
 */
public final class WebTransportHttp3FrameGuard extends ChannelInboundHandlerAdapter {

    /** Handler name used when attaching to stream pipelines. */
    public static final String HANDLER_NAME = "http3WtStreamFrameGuard";

    /** Shared connection-level installer for inbound unidirectional streams. */
    public static final UnidirectionalStreamInstaller UNIDIRECTIONAL_INSTALLER =
            new UnidirectionalStreamInstaller();

    private static final byte STATE_UNI_STREAM_TYPE = 0;
    private static final byte STATE_PUSH_ID = 1;
    private static final byte STATE_FRAME_TYPE = 2;
    private static final byte STATE_FRAME_LENGTH = 3;
    private static final byte STATE_FRAME_PAYLOAD = 4;
    private static final byte STATE_BYPASS = 5;
    private static final byte STATE_REJECTED = 6;

    private static final BiConsumer<ChannelHandlerContext, Integer> DEFAULT_CONNECTION_CLOSER =
            (ctx, errorCode) -> Http3CodecUtils.connectionError(ctx, Http3ErrorCode.H3_FRAME_UNEXPECTED,
                    "Unexpected WT_STREAM on HTTP/3 stream", false);

    private final BiConsumer<ChannelHandlerContext, Integer> connectionErrorCloser;
    private byte state;
    private int varIntExpectedBytes;
    private int varIntReadBytes;
    private long varIntAccumulator;
    private long remainingPayloadBytes;

    private WebTransportHttp3FrameGuard(
            byte initialState,
            BiConsumer<ChannelHandlerContext, Integer> connectionErrorCloser) {
        this.state = initialState;
        this.connectionErrorCloser =
                Objects.requireNonNull(connectionErrorCloser, "connectionErrorCloser must not be null");
    }

    /**
     * Creates a guard positioned at the start of HTTP/3 frames on a bidirectional request stream.
     *
     * @return frame guard starting at HTTP/3 frame-type boundary
     */
    public static WebTransportHttp3FrameGuard forRequestStream() {
        return new WebTransportHttp3FrameGuard(STATE_FRAME_TYPE, DEFAULT_CONNECTION_CLOSER);
    }

    /**
     * Creates a guard for a bidirectional request stream with a custom connection-error callback.
     *
     * @param connectionErrorCloser callback invoked with {@code H3_FRAME_UNEXPECTED} ({@code 0x0105})
     * @return frame guard starting at HTTP/3 frame-type boundary
     */
    public static WebTransportHttp3FrameGuard forRequestStream(
            BiConsumer<ChannelHandlerContext, Integer> connectionErrorCloser) {
        return new WebTransportHttp3FrameGuard(STATE_FRAME_TYPE, connectionErrorCloser);
    }

    /**
     * Creates a guard positioned at the initial stream-type varint of an inbound unidirectional
     * stream.
     *
     * <p>Monitors HTTP/3 control ({@code 0x00}) and push ({@code 0x01}) streams and removes itself
     * on QPACK ({@code 0x02}/{@code 0x03}) or WebTransport unidirectional
     * ({@code 0x54}) streams.
     *
     * @return frame guard starting at unidirectional stream-type header
     */
    public static WebTransportHttp3FrameGuard forUnidirectionalStream() {
        return new WebTransportHttp3FrameGuard(STATE_UNI_STREAM_TYPE, DEFAULT_CONNECTION_CLOSER);
    }

    /**
     * Creates a guard for an inbound unidirectional stream with a custom connection-error callback.
     *
     * @param connectionErrorCloser callback invoked with {@code H3_FRAME_UNEXPECTED} ({@code 0x0105})
     * @return frame guard starting at unidirectional stream-type header
     */
    public static WebTransportHttp3FrameGuard forUnidirectionalStream(
            BiConsumer<ChannelHandlerContext, Integer> connectionErrorCloser) {
        return new WebTransportHttp3FrameGuard(STATE_UNI_STREAM_TYPE, connectionErrorCloser);
    }

    /**
     * Closes the parent QUIC connection (or channel context) with {@code H3_FRAME_UNEXPECTED} ({@code
     * 0x0105}).
     *
     * @param ctx channel handler context where unexpected {@code WT_STREAM} was observed
     */
    public static void closeWithFrameUnexpected(ChannelHandlerContext ctx) {
        DEFAULT_CONNECTION_CLOSER.accept(ctx, Http3ErrorCode.H3_FRAME_UNEXPECTED.code());
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (msg instanceof Http3UnknownFrame) {
            Http3UnknownFrame unknown = (Http3UnknownFrame) msg;
            if (unknown.type() == WebTransportHttp3.WT_STREAM_TYPE_BIDI) {
                ReferenceCountUtil.release(unknown);
                rejectUnexpectedWtStream(ctx);
                return;
            }
            ctx.fireChannelRead(msg);
            return;
        }

        if (!(msg instanceof ByteBuf)) {
            ctx.fireChannelRead(msg);
            return;
        }

        ByteBuf buf = (ByteBuf) msg;
        if (state == STATE_REJECTED) {
            buf.release();
            return;
        }
        if (state == STATE_BYPASS) {
            ctx.fireChannelRead(buf);
            return;
        }

        if (scanFrames(ctx, buf)) {
            ctx.fireChannelRead(buf);
        }
    }

    private boolean scanFrames(ChannelHandlerContext ctx, ByteBuf buf) {
        int cursor = buf.readerIndex();
        final int limit = buf.writerIndex();

        while (cursor < limit) {
            if (state == STATE_FRAME_PAYLOAD) {
                cursor = consumePayload(cursor, limit);
                if (cursor == limit) {
                    break;
                }
                continue;
            }

            cursor = readVarInt(buf, cursor, limit);
            if (varIntReadBytes < varIntExpectedBytes) {
                break;
            }

            long decoded = completeVarInt();
            if (!processDecodedVarInt(ctx, buf, decoded)) {
                return false;
            }
        }
        return true;
    }

    private int consumePayload(int cursor, int limit) {
        long available = limit - cursor;
        if (available <= remainingPayloadBytes) {
            remainingPayloadBytes -= available;
            if (remainingPayloadBytes == 0L) {
                state = STATE_FRAME_TYPE;
            }
            return limit;
        }
        int newCursor = cursor + (int) remainingPayloadBytes;
        remainingPayloadBytes = 0L;
        state = STATE_FRAME_TYPE;
        return newCursor;
    }

    private int readVarInt(ByteBuf buf, int cursor, int limit) {
        int cur = cursor;
        if (varIntExpectedBytes == 0) {
            int first = buf.getUnsignedByte(cur++);
            varIntExpectedBytes = 1 << (first >>> 6);
            varIntAccumulator = first & 0x3FL;
            varIntReadBytes = 1;
        }
        while (varIntReadBytes < varIntExpectedBytes && cur < limit) {
            varIntAccumulator = (varIntAccumulator << 8) | buf.getUnsignedByte(cur++);
            varIntReadBytes++;
        }
        return cur;
    }

    private long completeVarInt() {
        final long decoded = varIntAccumulator;
        varIntExpectedBytes = 0;
        varIntReadBytes = 0;
        varIntAccumulator = 0L;
        return decoded;
    }

    private boolean processDecodedVarInt(
            ChannelHandlerContext ctx, ByteBuf buf, long decoded) {
        switch (state) {
            case STATE_UNI_STREAM_TYPE:
                return handleUniStreamType(ctx, buf, decoded);
            case STATE_PUSH_ID:
                state = STATE_FRAME_TYPE;
                return true;
            case STATE_FRAME_TYPE:
                return handleFrameType(ctx, buf, decoded);
            case STATE_FRAME_LENGTH:
                handleFrameLength(decoded);
                return true;
            default:
                return true;
        }
    }

    private boolean handleUniStreamType(
            ChannelHandlerContext ctx, ByteBuf buf, long streamType) {
        if (streamType == Http3CodecUtils.HTTP3_CONTROL_STREAM_TYPE) {
            state = STATE_FRAME_TYPE;
            return true;
        }
        if (streamType == Http3CodecUtils.HTTP3_PUSH_STREAM_TYPE) {
            state = STATE_PUSH_ID;
            return true;
        }
        state = STATE_BYPASS;
        if (ctx.pipeline().context(this) != null) {
            ctx.pipeline().remove(this);
        }
        ctx.fireChannelRead(buf);
        return false;
    }

    private boolean handleFrameType(
            ChannelHandlerContext ctx, ByteBuf buf, long frameType) {
        if (frameType == WebTransportHttp3.WT_STREAM_TYPE_BIDI) {
            buf.release();
            rejectUnexpectedWtStream(ctx);
            return false;
        }
        state = STATE_FRAME_LENGTH;
        return true;
    }

    private void handleFrameLength(long length) {
        if (length == 0L) {
            state = STATE_FRAME_TYPE;
        } else {
            remainingPayloadBytes = length;
            state = STATE_FRAME_PAYLOAD;
        }
    }

    private void rejectUnexpectedWtStream(ChannelHandlerContext ctx) {
        state = STATE_REJECTED;
        connectionErrorCloser.accept(ctx, Http3ErrorCode.H3_FRAME_UNEXPECTED.code());
    }

    /**
     * Sharable {@link QuicChannel} handler that prepends {@link
     * WebTransportHttp3FrameGuard#forUnidirectionalStream()} onto newly accepted peer unidirectional
     * streams before {@code Http3ConnectionHandler} attaches its codec.
     */
    @Sharable
    public static final class UnidirectionalStreamInstaller extends ChannelInboundHandlerAdapter {

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            if (msg instanceof QuicStreamChannel) {
                QuicStreamChannel stream = (QuicStreamChannel) msg;
                if (stream.type() == QuicStreamType.UNIDIRECTIONAL
                        && stream.pipeline().get(WebTransportHttp3FrameGuard.class) == null) {
                    stream.pipeline().addFirst(HANDLER_NAME, forUnidirectionalStream());
                }
            }
            ctx.fireChannelRead(msg);
        }
    }
}
