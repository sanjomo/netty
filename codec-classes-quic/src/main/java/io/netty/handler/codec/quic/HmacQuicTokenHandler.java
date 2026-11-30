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
import io.netty.util.concurrent.FastThreadLocal;

import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.function.LongSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static io.netty.util.internal.ObjectUtil.checkNotNull;
import static io.netty.util.internal.ObjectUtil.checkPositive;

/**
 * HMAC-SHA256 Retry tokens bound to the sender IP, port, timestamp and original
 * destination connection ID. Instances are thread safe. This handler only issues
 * Retry tokens, not NEW_TOKEN tokens. Tokens may be reused within their lifetime.
 *
 * <p>The first key signs new tokens; all keys validate tokens, allowing overlapping
 * key rotation. Use the same keys on servers sharing Retry traffic. Retire old
 * handlers/keys after the token lifetime; the no-argument constructor uses a fresh,
 * instance-local key. The token format is private to this implementation.
 */
public final class HmacQuicTokenHandler implements QuicTokenHandler {
    private static final int VERSION = 1;
    private static final int SIGNATURE_LENGTH = 32;
    private static final int HEADER_LENGTH = 1 + 8 + SIGNATURE_LENGTH;
    private final SecretKeySpec[] keys;
    private final long lifetimeMillis;
    private final LongSupplier clock;
    private final FastThreadLocal<Mac> mac = new FastThreadLocal<Mac>() {
        @Override
        protected Mac initialValue() throws Exception {
            return Mac.getInstance("HmacSHA256");
        }
    };

    public HmacQuicTokenHandler() {
        this(60000, randomKey());
    }

    public HmacQuicTokenHandler(long lifetimeMillis, byte[]... keys) {
        this(lifetimeMillis, System::currentTimeMillis, keys);
    }

    HmacQuicTokenHandler(long lifetimeMillis, LongSupplier clock, byte[]... keys) {
        this.lifetimeMillis = checkPositive(lifetimeMillis, "lifetimeMillis");
        this.clock = checkNotNull(clock, "clock");
        checkNotNull(keys, "keys");
        if (keys.length == 0) {
            throw new IllegalArgumentException("At least one key is required");
        }
        this.keys = new SecretKeySpec[keys.length];
        for (int i = 0; i < keys.length; ++i) {
            if (checkNotNull(keys[i], "key").length < 32) {
                throw new IllegalArgumentException("HMAC keys must contain at least 32 bytes");
            }
            this.keys[i] = new SecretKeySpec(keys[i], "HmacSHA256");
        }
    }

    private static byte[] randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    @Override
    public boolean writeToken(ByteBuf out, ByteBuf dcid, InetSocketAddress address) {
        if (address.isUnresolved() || dcid.readableBytes() == 0 || dcid.readableBytes() > Quic.MAX_CONN_ID_LEN) {
            return false;
        }
        long timestamp = clock.getAsLong();
        byte[] signature = signature(keys[0], timestamp, address, dcid, dcid.readerIndex(), dcid.readableBytes());
        out.writeByte(VERSION).writeLong(timestamp).writeBytes(signature);
        out.writeBytes(dcid, dcid.readerIndex(), dcid.readableBytes());
        return true;
    }

    @Override
    public int validateToken(ByteBuf token, InetSocketAddress address) {
        int length = token.readableBytes();
        int start = token.readerIndex();
        if (address.isUnresolved() || length <= HEADER_LENGTH || length > maxTokenLength() ||
                token.getUnsignedByte(start) != VERSION) {
            return -1;
        }
        long timestamp = token.getLong(start + 1);
        long now = clock.getAsLong();
        // Reject future timestamps as well as subtraction overflow and expired tokens.
        if (timestamp < 0 || timestamp > now || now - timestamp > lifetimeMillis) {
            return -1;
        }
        byte[] actual = new byte[SIGNATURE_LENGTH];
        token.getBytes(start + 9, actual);
        for (SecretKeySpec key : keys) {
            byte[] expected = signature(key, timestamp, address, token, start + HEADER_LENGTH, length - HEADER_LENGTH);
            if (MessageDigest.isEqual(actual, expected)) {
                return start + HEADER_LENGTH;
            }
        }
        return -1;
    }

    private byte[] signature(SecretKeySpec key, long timestamp, InetSocketAddress address,
                             ByteBuf data, int index, int length) {
        try {
            Mac hmac = mac.get();
            hmac.init(key);
            // Domain separation prevents use as another token type or HMAC protocol.
            hmac.update(new byte[] { 'n', 'e', 't', 't', 'y', '-', 'r', 'e', 't', 'r', 'y', VERSION });
            for (int shift = 56; shift >= 0; shift -= 8) {
                hmac.update((byte) (timestamp >>> shift));
            }
            byte[] ip = address.getAddress().getAddress();
            hmac.update((byte) ip.length);
            hmac.update(ip);
            hmac.update((byte) (address.getPort() >>> 8));
            hmac.update((byte) address.getPort());
            hmac.update((byte) length);
            for (int i = 0; i < length; ++i) {
                hmac.update(data.getByte(index + i));
            }
            return hmac.doFinal();
        } catch (GeneralSecurityException cause) {
            throw new IllegalStateException("Unable to compute Retry token HMAC", cause);
        }
    }

    @Override
    public int maxTokenLength() {
        return HEADER_LENGTH + Quic.MAX_CONN_ID_LEN;
    }
}
