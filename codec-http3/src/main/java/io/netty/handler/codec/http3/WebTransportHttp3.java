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

/**
 * Low-level wire helpers for draft-ietf-webtrans-http3-17. These helpers do not
 * negotiate SETTINGS, authorize sessions, or enforce session flow control.
 */
public final class WebTransportHttp3 {
    public static final long MAX_VAR_INT = 0x3fffffffffffffffL;
    public static final long SETTING_ENABLE_CONNECT_PROTOCOL = 0x08L;
    public static final long SETTING_H3_DATAGRAM = 0x33L;
    public static final long SETTING_WT_INITIAL_MAX_DATA = 0x2b61L;
    public static final long SETTING_WT_INITIAL_MAX_STREAMS_UNI = 0x2b64L;
    public static final long SETTING_WT_INITIAL_MAX_STREAMS_BIDI = 0x2b65L;
    public static final long SETTING_WT_ENABLED = 0x20b8933bL;
    public static final long WT_STREAM_TYPE_BIDI = 0x41L;
    public static final long WT_STREAM_TYPE_UNI = 0x54L;
    public static final long CAPSULE_CLOSE_WEBTRANSPORT_SESSION = 0x2843L;
    public static final long CAPSULE_DRAIN_WEBTRANSPORT_SESSION = 0x78aeL;
    public static final long CAPSULE_WT_MAX_DATA = 0x190b4d3dL;
    public static final long CAPSULE_WT_MAX_STREAM_DATA = 0x190b4d3eL;
    public static final long CAPSULE_WT_MAX_STREAMS_BIDI = 0x190b4d3fL;
    public static final long CAPSULE_WT_MAX_STREAMS_UNI = 0x190b4d40L;
    public static final long CAPSULE_WT_DATA_BLOCKED = 0x190b4d41L;
    public static final long CAPSULE_WT_STREAM_DATA_BLOCKED = 0x190b4d42L;
    public static final long CAPSULE_WT_STREAMS_BLOCKED_BIDI = 0x190b4d43L;
    public static final long CAPSULE_WT_STREAMS_BLOCKED_UNI = 0x190b4d44L;
    public static final int WT_BUFFERED_STREAM_REJECTED = 0x3994bd84;
    public static final int WT_SESSION_GONE = 0x170d7b68;
    public static final int WT_FLOW_CONTROL_ERROR = 0x045d4487;
    public static final int WT_ALPN_ERROR = 0x0817b3dd;
    public static final int WT_REQUIREMENTS_NOT_MET = 0x212c0d48;
    public static final long WT_APPLICATION_ERROR_FIRST = 0x52e4a40fa8dbL;
    public static final long WT_APPLICATION_ERROR_LAST = 0x52e5ac983162L;
    public static final long WT_APPLICATION_ERROR_GREASE_REMAINDER = 0x21L;
    public static final long WT_APPLICATION_ERROR_GREASE_MODULO = 31L;

    private WebTransportHttp3() { }

    static long checkVarInt(long value, String name) {
        if (value < 0 || value > MAX_VAR_INT) {
            throw new IllegalArgumentException(name + " must be an unsigned 62-bit integer: " + value);
        }
        return value;
    }

    static long checkSessionId(long sessionId) {
        checkVarInt(sessionId, "sessionId");
        if ((sessionId & 3) != 0) {
            throw new IllegalArgumentException("sessionId must identify a client-initiated bidirectional stream");
        }
        return sessionId;
    }

    // Returns -1 without consuming any bytes if the integer is incomplete.
    static long readVarInt(ByteBuf in) {
        if (!in.isReadable()) {
            return -1;
        }
        int length = Http3CodecUtils.numBytesForVariableLengthInteger(in.getByte(in.readerIndex()));
        return in.readableBytes() < length ? -1 : Http3CodecUtils.readVariableLengthInteger(in, length);
    }

    /** Writes the stream type and CONNECT stream ID for a locally initiated stream. */
    public static void writeStreamHeader(ByteBuf out, boolean bidirectional, long sessionId) {
        checkSessionId(sessionId);
        Http3CodecUtils.writeVariableLengthInteger(out, bidirectional ? WT_STREAM_TYPE_BIDI : WT_STREAM_TYPE_UNI);
        Http3CodecUtils.writeVariableLengthInteger(out, sessionId);
    }

    /** Maps an unsigned 32-bit application error to the HTTP/3 error space. */
    public static long toHttp3ErrorCode(long applicationErrorCode) {
        if (applicationErrorCode < 0 || applicationErrorCode > 0xffffffffL) {
            throw new IllegalArgumentException("applicationErrorCode must be an unsigned 32-bit integer");
        }
        return WT_APPLICATION_ERROR_FIRST + applicationErrorCode + applicationErrorCode / 30;
    }

    /** Maps an HTTP/3 application error, rejecting out-of-range and reserved codes. */
    public static long toApplicationErrorCode(long http3ErrorCode) {
        if (!isApplicationErrorCode(http3ErrorCode)) {
            throw new IllegalArgumentException("Invalid WebTransport application error: " + http3ErrorCode);
        }
        long shifted = http3ErrorCode - WT_APPLICATION_ERROR_FIRST;
        return shifted - shifted / 31;
    }

    public static boolean isApplicationErrorCode(long code) {
        return code >= WT_APPLICATION_ERROR_FIRST && code <= WT_APPLICATION_ERROR_LAST && (code - 0x21) % 31 != 0;
    }

    /** Computes RESET_STREAM_AT's wire offset, including the local stream preface. */
    public static long resetReliableSize(boolean localInitiated, boolean bidirectional,
                                         long sessionId, long applicationOffset) {
        checkSessionId(sessionId);
        checkVarInt(applicationOffset, "applicationOffset");
        int headerLength = localInitiated ? Http3CodecUtils.numBytesForVariableLengthInteger(
                bidirectional ? WT_STREAM_TYPE_BIDI : WT_STREAM_TYPE_UNI) +
                Http3CodecUtils.numBytesForVariableLengthInteger(sessionId) : 0;
        if (applicationOffset > MAX_VAR_INT - headerLength) {
            throw new IllegalArgumentException("Reliable size exceeds the QUIC integer range");
        }
        return applicationOffset + headerLength;
    }
}
