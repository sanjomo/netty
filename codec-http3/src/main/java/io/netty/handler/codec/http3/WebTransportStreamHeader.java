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

/** Event emitted before the first payload byte of a WebTransport stream. */
public final class WebTransportStreamHeader {
    private final long sessionId;
    private final boolean bidirectional;

    public WebTransportStreamHeader(long sessionId, boolean bidirectional) {
        this.sessionId = WebTransportHttp3.checkSessionId(sessionId);
        this.bidirectional = bidirectional;
    }

    public long sessionId() {
        return sessionId;
    }

    public boolean isBidirectional() {
        return bidirectional;
    }
}
