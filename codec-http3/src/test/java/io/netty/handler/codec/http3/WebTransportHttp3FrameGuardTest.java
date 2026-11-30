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
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WebTransportHttp3FrameGuardTest {
    @Test
    void rejectsFragmentedTypeWithoutWaitingForLength() {
        AtomicInteger error = new AtomicInteger();
        EmbeddedChannel channel = new EmbeddedChannel(WebTransportHttp3FrameGuard.forRequestStream(
                (ctx, code) -> error.set(code)));
        ByteBuf first = Unpooled.wrappedBuffer(new byte[] { 0x40 });
        assertThat(channel.writeInbound(first)).isTrue();
        ByteBuf passed = channel.readInbound();
        assertThat(passed).isSameAs(first);
        passed.release();
        ByteBuf second = Unpooled.wrappedBuffer(new byte[] { 0x41 });
        assertThat(channel.writeInbound(second)).isFalse();
        assertThat(second.refCnt()).isZero();
        assertThat(error.get()).isEqualTo(Http3ErrorCode.H3_FRAME_UNEXPECTED.code());
        ByteBuf subsequent = Unpooled.wrappedBuffer(new byte[] { 0, 0 });
        assertThat(channel.writeInbound(subsequent)).isFalse();
        assertThat(subsequent.refCnt()).isZero();
        assertThat(channel.finishAndReleaseAll()).isFalse();
    }

    @Test
    void skipsPayloadAndRejectsOnlyAtFrameBoundary() {
        AtomicInteger error = new AtomicInteger();
        EmbeddedChannel channel = new EmbeddedChannel(WebTransportHttp3FrameGuard.forRequestStream(
                (ctx, code) -> error.set(code)));
        // A DATA payload containing a WT_STREAM marker is ordinary application data.
        ByteBuf payload = Unpooled.wrappedBuffer(new byte[] { 0, 2, 0x40, 0x41 });
        assertThat(channel.writeInbound(payload)).isTrue();
        ByteBuf passed = channel.readInbound();
        assertThat(passed.readerIndex()).isZero();
        assertThat(passed.readableBytes()).isEqualTo(4);
        passed.release();
        assertThat(error.get()).isZero();
        assertThat(channel.writeInbound(Unpooled.wrappedBuffer(new byte[] { 0x40, 0x41 }))).isFalse();
        assertThat(error.get()).isEqualTo(Http3ErrorCode.H3_FRAME_UNEXPECTED.code());
        assertThat(channel.finishAndReleaseAll()).isFalse();
    }

    @Test
    void handlesControlAndPushPrefacesAndBypassesOtherStreamTypes() {
        for (int type : new int[] { 0, 1, 2, 3, 0x54, 0xff }) {
            AtomicInteger error = new AtomicInteger();
            EmbeddedChannel channel = new EmbeddedChannel(WebTransportHttp3FrameGuard.forUnidirectionalStream(
                    (ctx, code) -> error.set(code)));
            ByteBuf bytes = Unpooled.buffer();
            Http3CodecUtils.writeVariableLengthInteger(bytes, type);
            if (type == 1) {
                Http3CodecUtils.writeVariableLengthInteger(bytes, 64);
            }
            Http3CodecUtils.writeVariableLengthInteger(bytes, WebTransportHttp3.WT_STREAM_TYPE_BIDI);
            boolean isHttp = type == 0 || type == 1;
            assertThat(channel.writeInbound(bytes)).isEqualTo(!isHttp);
            if (isHttp) {
                assertThat(error.get()).isEqualTo(Http3ErrorCode.H3_FRAME_UNEXPECTED.code());
                assertThat(bytes.refCnt()).isZero();
            } else {
                ByteBuf passed = channel.readInbound();
                assertThat(passed).isSameAs(bytes);
                passed.release();
                assertThat(error.get()).isZero();
                assertThat(channel.pipeline().get(WebTransportHttp3FrameGuard.class)).isNull();
            }
            assertThat(channel.finishAndReleaseAll()).isFalse();
        }
    }
}
