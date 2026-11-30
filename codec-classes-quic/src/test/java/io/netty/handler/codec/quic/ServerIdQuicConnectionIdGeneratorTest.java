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

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServerIdQuicConnectionIdGeneratorTest {
    @Test
    void preservesPrefixAndInputAndGeneratesDistinctIds() {
        byte[] prefix = { 1, 2 };
        ServerIdQuicConnectionIdGenerator generator = new ServerIdQuicConnectionIdGenerator(prefix);
        prefix[0] = 99;
        ByteBuffer input = ByteBuffer.wrap(new byte[] { 5, 6 });
        input.position(1);
        Set<ByteBuffer> ids = new HashSet<ByteBuffer>();
        for (int i = 0; i < 100; ++i) {
            ByteBuffer id = generator.newId(input, 20);
            assertThat(id.remaining()).isEqualTo(20);
            assertThat(id.get(0)).isEqualTo((byte) 1);
            assertThat(id.get(1)).isEqualTo((byte) 2);
            assertThat(ids.add(id)).isTrue();
        }
        assertThat(input.position()).isEqualTo(1);
        assertThat(generator.isIdempotent()).isFalse();
        assertThat(generator.maxConnectionIdLength()).isEqualTo(20);
        assertThat(generator.newId(10).remaining()).isEqualTo(10);
    }

    @Test
    void validatesPrefixLengthAndEntropy() {
        assertThatThrownBy(() -> new ServerIdQuicConnectionIdGenerator(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ServerIdQuicConnectionIdGenerator(new byte[9]))
                .isInstanceOf(IllegalArgumentException.class);
        ServerIdQuicConnectionIdGenerator generator = new ServerIdQuicConnectionIdGenerator(new byte[8]);
        for (int length : new int[] { -1, 0, 8, 15, 21, Integer.MAX_VALUE }) {
            assertThatThrownBy(() -> generator.newId(length)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
