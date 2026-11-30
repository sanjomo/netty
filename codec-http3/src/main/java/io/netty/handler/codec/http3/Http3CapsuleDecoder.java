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
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.TooLongFrameException;

import java.util.List;

import static io.netty.util.internal.ObjectUtil.checkPositiveOrZero;

/**
 * Decodes RFC 9297 capsules from a CONNECT stream's concatenated DATA payload bytes.
 * Install after HTTP DATA unwrapping, not directly on HTTP/3 frame bytes. On malformed
 * input the caller must terminate the stream with the appropriate HTTP error.
 */
public final class Http3CapsuleDecoder extends ByteToMessageDecoder {
    public static final int DEFAULT_MAX_CAPSULE_LENGTH = 65536;
    private final int maxCapsuleLength;
    private boolean failed;

    public Http3CapsuleDecoder() {
        this(DEFAULT_MAX_CAPSULE_LENGTH);
    }

    public Http3CapsuleDecoder(int maxCapsuleLength) {
        this.maxCapsuleLength = checkPositiveOrZero(maxCapsuleLength, "maxCapsuleLength");
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (failed) {
            in.skipBytes(in.readableBytes());
            return;
        }
        int start = in.readerIndex();
        long type = WebTransportHttp3.readVarInt(in);
        if (type < 0) {
            return;
        }
        long length = WebTransportHttp3.readVarInt(in);
        if (length < 0) {
            in.readerIndex(start);
            return;
        }
        if (length > maxCapsuleLength) {
            failed = true;
            in.skipBytes(in.readableBytes());
            throw new TooLongFrameException("Capsule length " + length + " exceeds " + maxCapsuleLength);
        }
        if (in.readableBytes() < length) {
            in.readerIndex(start);
            return;
        }
        out.add(new Http3Capsule(type, in.readRetainedSlice((int) length)));
    }

    @Override
    protected void decodeLast(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) throws Exception {
        super.decodeLast(ctx, in, out);
        if (!failed && in.isReadable()) {
            throw new CorruptedFrameException("Truncated capsule");
        }
    }
}
