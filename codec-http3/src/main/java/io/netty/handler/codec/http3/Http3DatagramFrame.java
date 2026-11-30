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
import io.netty.buffer.DefaultByteBufHolder;

/**
 * An RFC 9297 HTTP/3 datagram associated with a client-initiated bidirectional request stream.
 * This is a QUIC DATAGRAM payload, not an HTTP/3 stream frame.
 */
public final class Http3DatagramFrame extends DefaultByteBufHolder {
    private final long streamId;

    public Http3DatagramFrame(long streamId, ByteBuf content) {
        super(content);
        this.streamId = WebTransportHttp3.checkSessionId(streamId);
    }

    public long streamId() {
        return streamId;
    }

    @Override
    public Http3DatagramFrame replace(ByteBuf content) {
        return new Http3DatagramFrame(streamId, content);
    }

    @Override
    public Http3DatagramFrame copy() {
        return replace(content().copy());
    }

    @Override
    public Http3DatagramFrame duplicate() {
        return replace(content().duplicate());
    }

    @Override
    public Http3DatagramFrame retainedDuplicate() {
        return replace(content().retainedDuplicate());
    }

    @Override
    public Http3DatagramFrame retain() {
        super.retain();
        return this;
    }

    @Override
    public Http3DatagramFrame retain(int increment) {
        super.retain(increment);
        return this;
    }

    @Override
    public Http3DatagramFrame touch() {
        super.touch();
        return this;
    }

    @Override
    public Http3DatagramFrame touch(Object hint) {
        super.touch(hint);
        return this;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Http3DatagramFrame &&
                streamId == ((Http3DatagramFrame) other).streamId && super.equals(other);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + Long.hashCode(streamId);
    }

    @Override
    public String toString() {
        return "Http3DatagramFrame(streamId=" + streamId + ", content=" + content() + ')';
    }
}
