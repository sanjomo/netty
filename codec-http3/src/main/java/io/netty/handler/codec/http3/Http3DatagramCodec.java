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
import io.netty.buffer.CompositeByteBuf;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.MessageToMessageCodec;

import java.util.List;

/**
 * Maps complete QUIC DATAGRAM payloads to RFC 9297 HTTP/3 datagrams. Each inbound
 * ByteBuf must contain exactly one datagram. SETTINGS negotiation and dispatch to
 * the associated request stream are the caller's responsibility.
 */
@ChannelHandler.Sharable
public final class Http3DatagramCodec extends MessageToMessageCodec<ByteBuf, Http3DatagramFrame> {
    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        long quarterStreamId = WebTransportHttp3.readVarInt(in);
        if (quarterStreamId < 0 || quarterStreamId > WebTransportHttp3.MAX_VAR_INT >>> 2) {
            throw new CorruptedFrameException("Invalid HTTP/3 datagram quarter stream ID");
        }
        out.add(new Http3DatagramFrame(quarterStreamId << 2, in.readRetainedSlice(in.readableBytes())));
    }

    @Override
    protected void encode(ChannelHandlerContext ctx, Http3DatagramFrame frame, List<Object> out) {
        CompositeByteBuf encoded = ctx.alloc().compositeBuffer(2);
        boolean success = false;
        try {
            ByteBuf header = ctx.alloc().buffer(8);
            try {
                Http3CodecUtils.writeVariableLengthInteger(header, frame.streamId() >>> 2);
            } catch (Throwable cause) {
                header.release();
                throw cause;
            }
            // addComponent takes ownership, including when adding a component fails.
            encoded.addComponent(true, header);
            encoded.addComponent(true, frame.content().retain());
            out.add(encoded);
            success = true;
        } finally {
            if (!success) {
                encoded.release();
            }
        }
    }
}
