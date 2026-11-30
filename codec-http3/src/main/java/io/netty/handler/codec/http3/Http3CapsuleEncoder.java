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
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

/** Encodes RFC 9297 capsules into bytes to be carried in HTTP DATA payloads. */
@ChannelHandler.Sharable
public final class Http3CapsuleEncoder extends MessageToByteEncoder<Http3Capsule> {
    @Override
    protected void encode(ChannelHandlerContext ctx, Http3Capsule capsule, ByteBuf out) {
        Http3CodecUtils.writeVariableLengthInteger(out, capsule.type());
        Http3CodecUtils.writeVariableLengthInteger(out, capsule.content().readableBytes());
        out.writeBytes(capsule.content(), capsule.content().readerIndex(), capsule.content().readableBytes());
    }
}
