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
package io.netty.handler.codec.quic;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacQuicTokenHandlerTest {
    @Test
    void roundTripAndTamperingForIpv4AndIpv6() throws Exception {
        for (String ip : new String[] { "127.0.0.1", "::1" }) {
            InetSocketAddress address = new InetSocketAddress(InetAddress.getByName(ip), 443);
            HmacQuicTokenHandler handler = new HmacQuicTokenHandler();
            ByteBuf dcid = Unpooled.wrappedBuffer(new byte[] { 99, 1, 2, 3 });
            dcid.skipBytes(1);
            ByteBuf token = Unpooled.buffer();
            try {
                token.writeByte(99);
                assertThat(handler.writeToken(token, dcid, address)).isTrue();
                token.skipBytes(1);
                int before = token.readerIndex();
                int offset = handler.validateToken(token, address);
                assertThat(offset).isGreaterThan(before);
                assertThat(token.readerIndex()).isEqualTo(before);
                assertThat(dcid.readerIndex()).isEqualTo(1);
                assertThat(token.slice(offset, 3)).isEqualTo(dcid);
                for (int i = before; i < token.writerIndex(); ++i) {
                    byte original = token.getByte(i);
                    token.setByte(i, original ^ 1);
                    assertThat(handler.validateToken(token, address)).isEqualTo(-1);
                    token.setByte(i, original);
                }
                assertThat(handler.validateToken(token, new InetSocketAddress(address.getAddress(), 444)))
                        .isEqualTo(-1);
                assertThat(handler.validateToken(token, new InetSocketAddress("127.0.0.2", 443))).isEqualTo(-1);
                assertThat(new HmacQuicTokenHandler().validateToken(token, address)).isEqualTo(-1);
                assertThat(token.readableBytes()).isLessThanOrEqualTo(handler.maxTokenLength());
            } finally {
                token.release();
                dcid.release();
            }
        }
    }

    @Test
    void expiryFutureAndKeyRotation() {
        AtomicLong clock = new AtomicLong(10000);
        byte[] oldKey = new byte[32];
        byte[] newKey = new byte[32];
        newKey[0] = 1;
        HmacQuicTokenHandler old = new HmacQuicTokenHandler(1000, clock::get, oldKey);
        HmacQuicTokenHandler rotated = new HmacQuicTokenHandler(1000, clock::get, newKey, oldKey);
        HmacQuicTokenHandler retired = new HmacQuicTokenHandler(1000, clock::get, newKey);
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", 443);
        ByteBuf token = Unpooled.buffer();
        ByteBuf dcid = Unpooled.wrappedBuffer(new byte[] { 1 });
        try {
            old.writeToken(token, dcid, address);
            assertThat(rotated.validateToken(token, address)).isPositive();
            assertThat(retired.validateToken(token, address)).isEqualTo(-1);
            clock.set(9999);
            assertThat(old.validateToken(token, address)).isEqualTo(-1);
            clock.set(11000);
            assertThat(old.validateToken(token, address)).isPositive();
            clock.set(11001);
            assertThat(old.validateToken(token, address)).isEqualTo(-1);
            clock.set(Long.MAX_VALUE);
            assertThat(old.validateToken(token, address)).isEqualTo(-1);
            token.clear();
            rotated.writeToken(token, dcid, address);
            assertThat(retired.validateToken(token, address)).isPositive();
            assertThat(old.validateToken(token, address)).isEqualTo(-1);
        } finally {
            token.release();
            dcid.release();
        }
    }

    @Test
    void rejectsMalformedInputsAndConfiguration() {
        assertThatThrownBy(() -> new HmacQuicTokenHandler(1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HmacQuicTokenHandler(0, new byte[32]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HmacQuicTokenHandler(1, new byte[16]))
                .isInstanceOf(IllegalArgumentException.class);
        HmacQuicTokenHandler handler = new HmacQuicTokenHandler();
        ByteBuf token = Unpooled.buffer();
        ByteBuf oversized = Unpooled.buffer().writeZero(21);
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", 443);
        try {
            assertThat(handler.writeToken(token, oversized, address)).isFalse();
            assertThat(handler.writeToken(token, Unpooled.EMPTY_BUFFER, address)).isFalse();
            assertThat(handler.writeToken(token, oversized, InetSocketAddress.createUnresolved("invalid", 443)))
                    .isFalse();
            for (int length = 0; length <= handler.maxTokenLength() + 1; ++length) {
                token.clear().writeZero(length);
                assertThat(handler.validateToken(token, address)).isEqualTo(-1);
            }
        } finally {
            token.release();
            oversized.release();
        }
    }
}
