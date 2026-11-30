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
 * An RFC 9297 capsule. The owning CONNECT stream supplies the session context.
 * Unknown types are preserved so extensions can interpret them or discard them.
 */
public final class Http3Capsule extends DefaultByteBufHolder {
    private final long type;

    public Http3Capsule(long type, ByteBuf content) {
        super(content);
        this.type = WebTransportHttp3.checkVarInt(type, "type");
    }

    public long type() {
        return type;
    }

    @Override
    public Http3Capsule replace(ByteBuf content) {
        return new Http3Capsule(type, content);
    }

    @Override
    public Http3Capsule copy() {
        return replace(content().copy());
    }

    @Override
    public Http3Capsule duplicate() {
        return replace(content().duplicate());
    }

    @Override
    public Http3Capsule retainedDuplicate() {
        return replace(content().retainedDuplicate());
    }

    @Override
    public Http3Capsule retain() {
        super.retain();
        return this;
    }

    @Override
    public Http3Capsule retain(int increment) {
        super.retain(increment);
        return this;
    }

    @Override
    public Http3Capsule touch() {
        super.touch();
        return this;
    }

    @Override
    public Http3Capsule touch(Object hint) {
        super.touch(hint);
        return this;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Http3Capsule && type == ((Http3Capsule) other).type && super.equals(other);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + Long.hashCode(type);
    }

    @Override
    public String toString() {
        return "Http3Capsule(type=" + type + ", content=" + content() + ')';
    }
}
