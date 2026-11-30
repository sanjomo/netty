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

import java.util.List;

/**
 * Consumes a WebTransport stream preface, emits a {@link WebTransportStreamHeader}
 * user event and removes itself, forwarding raw payload bytes. Use only after
 * selecting a WebTransport stream. For an HTTP/3 unknown-unidirectional-stream
 * factory, pass {@code typeAlreadyConsumed = true}; HTTP/3 has consumed 0x54.
 */
public final class WebTransportStreamHeaderDecoder extends ByteToMessageDecoder {
    private final boolean bidirectional;
    private boolean typeRead;
    private boolean complete;
    private boolean failed;

    public WebTransportStreamHeaderDecoder(boolean bidirectional, boolean typeAlreadyConsumed) {
        this.bidirectional = bidirectional;
        typeRead = typeAlreadyConsumed;
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (failed) {
            in.skipBytes(in.readableBytes());
            return;
        }
        if (!typeRead) {
            long type = WebTransportHttp3.readVarInt(in);
            if (type < 0) {
                return;
            }
            if (type != (bidirectional ? WebTransportHttp3.WT_STREAM_TYPE_BIDI :
                    WebTransportHttp3.WT_STREAM_TYPE_UNI)) {
                failed = true;
                in.skipBytes(in.readableBytes());
                throw new CorruptedFrameException("Unexpected WebTransport stream type: " + type);
            }
            typeRead = true;
        }
        long sessionId = WebTransportHttp3.readVarInt(in);
        if (sessionId < 0) {
            return;
        }
        if ((sessionId & 3) != 0) {
            failed = true;
            in.skipBytes(in.readableBytes());
            throw new CorruptedFrameException("Invalid WebTransport session ID: " + sessionId);
        }
        complete = true;
        ctx.fireUserEventTriggered(new WebTransportStreamHeader(sessionId, bidirectional));
        ctx.pipeline().remove(this);
    }

    @Override
    protected void decodeLast(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) throws Exception {
        super.decodeLast(ctx, in, out);
        if (!complete && !failed) {
            throw new CorruptedFrameException("Truncated WebTransport stream header");
        }
    }
}
