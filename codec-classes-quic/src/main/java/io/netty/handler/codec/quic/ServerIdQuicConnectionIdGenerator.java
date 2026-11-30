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

import java.nio.ByteBuffer;
import java.security.SecureRandom;

import static io.netty.util.internal.ObjectUtil.checkNotNull;

/**
 * Generates random connection IDs with a cleartext server routing prefix. The format
 * is deployment-specific and is not the encrypted QUIC-LB format. At least eight
 * random bytes are required; the prefix must not contain sensitive information.
 */
public final class ServerIdQuicConnectionIdGenerator implements QuicConnectionIdGenerator {
    private static final int MIN_RANDOM_BYTES = 8;
    private final byte[] serverId;
    private final SecureRandom random = new SecureRandom();

    public ServerIdQuicConnectionIdGenerator(byte[] serverId) {
        checkNotNull(serverId, "serverId");
        if (serverId.length == 0 || serverId.length > 8) {
            throw new IllegalArgumentException("serverId must contain between 1 and 8 bytes");
        }
        this.serverId = serverId.clone();
    }

    @Override
    public ByteBuffer newId(int length) {
        if (length < serverId.length + MIN_RANDOM_BYTES || length > maxConnectionIdLength()) {
            throw new IllegalArgumentException("Connection ID must contain the prefix and at least eight random bytes" +
                    " and be at most " + maxConnectionIdLength() + " bytes");
        }
        byte[] id = new byte[length];
        random.nextBytes(id);
        System.arraycopy(serverId, 0, id, 0, serverId.length);
        return ByteBuffer.wrap(id);
    }

    @Override
    public ByteBuffer newId(ByteBuffer input, int length) {
        return newId(length);
    }

    @Override
    public int maxConnectionIdLength() {
        return Quic.MAX_CONN_ID_LEN;
    }

    @Override
    public boolean isIdempotent() {
        return false;
    }
}
