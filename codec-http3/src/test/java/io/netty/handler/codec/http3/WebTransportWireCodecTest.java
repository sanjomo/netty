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
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.TooLongFrameException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebTransportWireCodecTest {
    @Test
    void capsulesRoundTripAtEverySplit() {
        EmbeddedChannel encoder = new EmbeddedChannel(new Http3CapsuleEncoder());
        long[] types = { 0, 63, 64, 16383, 16384, 1073741823, 1073741824, WebTransportHttp3.MAX_VAR_INT };
        for (long type : types) {
            Http3Capsule original = new Http3Capsule(type, Unpooled.wrappedBuffer(new byte[] { 1, 2, 3 }));
            assertThat(encoder.writeOutbound(original)).isTrue();
            assertThat(original.refCnt()).isZero();
            ByteBuf wire = encoder.readOutbound();
            try {
                for (int split = 1; split < wire.readableBytes(); ++split) {
                    EmbeddedChannel decoder = new EmbeddedChannel(new Http3CapsuleDecoder());
                    try {
                        assertThat(decoder.writeInbound(wire.retainedSlice(0, split))).isFalse();
                        assertThat(decoder.writeInbound(wire.retainedSlice(split, wire.readableBytes() - split)))
                                .isTrue();
                        Http3Capsule decoded = decoder.readInbound();
                        try {
                            assertThat(decoded.type()).isEqualTo(type);
                            assertThat(decoded.content().readableBytes()).isEqualTo(3);
                            assertThat(decoded.content().readUnsignedByte()).isEqualTo((short) 1);
                        } finally {
                            decoded.release();
                        }
                        assertThat(decoder.finishAndReleaseAll()).isFalse();
                    } finally {
                        decoder.finishAndReleaseAll();
                    }
                }
            } finally {
                wire.release();
            }
        }
        assertThat(encoder.finishAndReleaseAll()).isFalse();
    }

    @Test
    void capsulesCoalescedAndEmpty() {
        EmbeddedChannel channel = new EmbeddedChannel(new Http3CapsuleDecoder(0));
        assertThat(channel.writeInbound(Unpooled.wrappedBuffer(new byte[] { 1, 0, 2, 0 }))).isTrue();
        for (int i = 1; i <= 2; ++i) {
            Http3Capsule capsule = channel.readInbound();
            assertThat(capsule.type()).isEqualTo(i);
            assertThat(capsule.content().isReadable()).isFalse();
            capsule.release();
        }
        assertThat(channel.finishAndReleaseAll()).isFalse();
    }

    @Test
    void rejectsOversizeBeforePayloadAndTruncatedCapsuleAtEof() {
        EmbeddedChannel oversized = new EmbeddedChannel(new Http3CapsuleDecoder(8));
        ByteBuf header = Unpooled.buffer();
        Http3CodecUtils.writeVariableLengthInteger(header, 0);
        Http3CodecUtils.writeVariableLengthInteger(header, WebTransportHttp3.MAX_VAR_INT);
        assertThatThrownBy(() -> oversized.writeInbound(header)).isInstanceOf(TooLongFrameException.class);
        assertThat(oversized.writeInbound(Unpooled.wrappedBuffer(new byte[] { 1, 0 }))).isFalse();
        assertThat(oversized.finishAndReleaseAll()).isFalse();
        for (byte[] data : new byte[][] { { 0x40 }, { 0 }, { 0, 2, 1 } }) {
            EmbeddedChannel truncated = new EmbeddedChannel(new Http3CapsuleDecoder());
            assertThat(truncated.writeInbound(Unpooled.wrappedBuffer(data))).isFalse();
            assertThatThrownBy(truncated::finishAndReleaseAll).isInstanceOf(CorruptedFrameException.class);
        }
    }

    @Test
    void datagramsRoundTripIncludingMaximumStreamId() {
        for (long streamId : new long[] { 0, 4, 252, 256, WebTransportHttp3.MAX_VAR_INT & ~3L }) {
            EmbeddedChannel channel = new EmbeddedChannel(new Http3DatagramCodec());
            Http3DatagramFrame frame = new Http3DatagramFrame(streamId,
                    Unpooled.wrappedBuffer(new byte[] { 0x41, 0x54 }));
            assertThat(channel.writeOutbound(frame)).isTrue();
            ByteBuf wire = channel.readOutbound();
            assertThat(channel.writeInbound(wire)).isTrue();
            Http3DatagramFrame decoded = channel.readInbound();
            assertThat(decoded.streamId()).isEqualTo(streamId);
            assertThat(decoded.content().readUnsignedShort()).isEqualTo(0x4154);
            decoded.release();
            assertThat(frame.refCnt()).isZero();
            assertThat(channel.finishAndReleaseAll()).isFalse();
        }
    }

    @Test
    void malformedDatagramsReleaseInput() {
        for (byte[] bytes : new byte[][] { {}, { 0x40 }, { (byte) 0xff, (byte) 0xff, (byte) 0xff,
                (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff } }) {
            EmbeddedChannel channel = new EmbeddedChannel(new Http3DatagramCodec());
            ByteBuf data = Unpooled.wrappedBuffer(bytes);
            assertThatThrownBy(() -> channel.writeInbound(data)).isInstanceOf(CorruptedFrameException.class);
            if (bytes.length != 0) {
                assertThat(data.refCnt()).isZero();
            }
            assertThat(channel.finishAndReleaseAll()).isFalse();
        }
        assertThatThrownBy(() -> new Http3DatagramFrame(1, Unpooled.EMPTY_BUFFER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Http3Capsule(-1, Unpooled.EMPTY_BUFFER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamHeadersFragmentedAndEventPrecedesPayload() {
        for (boolean bidi : new boolean[] { true, false }) {
            for (boolean consumed : new boolean[] { true, false }) {
                ByteBuf wire = Unpooled.buffer();
                if (consumed) {
                    Http3CodecUtils.writeVariableLengthInteger(wire, 16384);
                } else {
                    WebTransportHttp3.writeStreamHeader(wire, bidi, 16384);
                }
                wire.writeByte(42);
                for (int split = 1; split < wire.readableBytes(); ++split) {
                    List<Object> events = new ArrayList<Object>();
                    EmbeddedChannel channel = new EmbeddedChannel(
                            new WebTransportStreamHeaderDecoder(bidi, consumed),
                            new ChannelInboundHandlerAdapter() {
                                @Override
                                public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
                                    events.add(evt);
                                }

                                @Override
                                public void channelRead(ChannelHandlerContext ctx, Object msg) {
                                    events.add("payload");
                                    ctx.fireChannelRead(msg);
                                }
                            });
                    channel.writeInbound(wire.retainedSlice(0, split));
                    channel.writeInbound(wire.retainedSlice(split, wire.readableBytes() - split));
                    assertThat(events).hasSize(2);
                    WebTransportStreamHeader header = (WebTransportStreamHeader) events.get(0);
                    assertThat(header.sessionId()).isEqualTo(16384);
                    assertThat(header.isBidirectional()).isEqualTo(bidi);
                    ByteBuf payload = channel.readInbound();
                    assertThat(payload.readUnsignedByte()).isEqualTo((short) 42);
                    payload.release();
                    assertThat(channel.pipeline().get(WebTransportStreamHeaderDecoder.class)).isNull();
                    assertThat(channel.finishAndReleaseAll()).isFalse();
                }
                wire.release();
            }
        }
    }

    @Test
    void streamHeaderEofAndInvalidSession() {
        EmbeddedChannel truncated = new EmbeddedChannel(new WebTransportStreamHeaderDecoder(true, false));
        truncated.writeInbound(Unpooled.wrappedBuffer(new byte[] { 0x40, 0x41 }));
        assertThatThrownBy(truncated::finishAndReleaseAll).isInstanceOf(CorruptedFrameException.class);
        EmbeddedChannel invalid = new EmbeddedChannel(new WebTransportStreamHeaderDecoder(false, true));
        assertThatThrownBy(() -> invalid.writeInbound(Unpooled.wrappedBuffer(new byte[] { 1 })))
                .isInstanceOf(CorruptedFrameException.class);
        // Discard the invalid stream; no further decoding is permitted.
        invalid.pipeline().remove(WebTransportStreamHeaderDecoder.class);
        invalid.finishAndReleaseAll();
    }

    @Test
    void applicationErrorMappingAndReliableSizeBounds() {
        for (long code : new long[] { 0, 1, 29, 30, 31, 255, 65535, 0xffffffffL }) {
            assertThat(WebTransportHttp3.toApplicationErrorCode(WebTransportHttp3.toHttp3ErrorCode(code)))
                    .isEqualTo(code);
        }
        long reserved = WebTransportHttp3.toHttp3ErrorCode(30) - 1;
        assertThat(WebTransportHttp3.isApplicationErrorCode(reserved)).isFalse();
        for (long code : new long[] { reserved, -1, WebTransportHttp3.WT_APPLICATION_ERROR_LAST + 1 }) {
            assertThatThrownBy(() -> WebTransportHttp3.toApplicationErrorCode(code))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> WebTransportHttp3.toHttp3ErrorCode(0x100000000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(WebTransportHttp3.resetReliableSize(true, true, 0, 10)).isEqualTo(13);
        assertThat(WebTransportHttp3.resetReliableSize(false, true, 0, 10)).isEqualTo(10);
        assertThatThrownBy(() -> WebTransportHttp3.resetReliableSize(true, false, 0,
                WebTransportHttp3.MAX_VAR_INT)).isInstanceOf(IllegalArgumentException.class);
    }
}
