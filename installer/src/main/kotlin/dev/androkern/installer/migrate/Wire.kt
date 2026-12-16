package dev.androkern.installer.migrate

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class WireException(message: String) : IOException(message)

enum class RejectCode { WRONG_CODE, EXPIRED, LOCKED, USED, INCOMPATIBLE, UNKNOWN_SESSION, PLAN_CHANGED, BAD_PROOF }
enum class RefuseCode { NO_SPACE, DECLINED, INCOMPATIBLE }

/** Pairing authentication mode: the receiver scanned the QR code (secret is the nonce, certificate pinned) or typed the 6-digit code. */
enum class AuthMode { QR, CODE }

/** All messages. One frame is one message: `type u8` then the fields below. Frames are small except [Chunk]. */
sealed class Msg {
    class Challenge(val proto: Int, val nonce: ByteArray) : Msg()
    class Auth(val proto: Int, val mode: AuthMode, val nonce: ByteArray, val proof: ByteArray, val info: DeviceInfo) : Msg()
    class Resume(val sessionId: ByteArray, val nonce: ByteArray, val proof: ByteArray, val haveOffset: Long, val planDigest: String) : Msg()
    class AuthOk(val proof: ByteArray, val info: DeviceInfo, val resumeFrom: Long) : Msg()
    class Reject(val code: RejectCode, val detail: String, val remaining: Int = 0) : Msg()
    data object Confirmed : Msg()
    class PlanMsg(val summary: PlanSummary, val chunkSize: Int) : Msg()
    class Accept(val resumeFrom: Long) : Msg()
    class Refuse(val code: RefuseCode, val needed: Long, val free: Long, val detail: String) : Msg()
    class Chunk(val offset: Long, val data: ByteArray, val tag: ByteArray) : Msg()
    class Ack(val offset: Long) : Msg()
    class End(val total: Long, val sha256: ByteArray, val tag: ByteArray) : Msg()
    data object Done : Msg()
    class Failed(val detail: String) : Msg()
    class Abort(val reason: String) : Msg()
    class Pause(val paused: Boolean) : Msg()
}

object Wire {
    const val MAX_FRAME = 8 * 1024 * 1024
    private fun DataOutputStream.bytes(b: ByteArray) { writeInt(b.size); write(b) }
    private fun DataOutputStream.str(s: String) = bytes(s.toByteArray())
    private fun DataInputStream.bytes(max: Int = MAX_FRAME): ByteArray { val n = readInt(); if (n < 0 || n > max) throw WireException("bad length"); return ByteArray(n).also { readFully(it) } }
    private fun DataInputStream.str(): String = String(bytes(8192), Charsets.UTF_8)
    private fun DataOutputStream.info(i: DeviceInfo) { str(i.name); str(i.appVersion); writeInt(i.schema); str(i.arch); str(i.debian) }
    private fun DataInputStream.info(): DeviceInfo = try { DeviceInfo(str(), str(), readInt(), str(), str()) } catch (e: IllegalArgumentException) { throw WireException("bad device info") }

    fun encode(m: Msg): ByteArray {
        val bo = ByteArrayOutputStream(); val o = DataOutputStream(bo)
        when (m) {
            is Msg.Challenge -> { o.writeByte(1); o.writeInt(m.proto); o.bytes(m.nonce) }
            is Msg.Auth -> { o.writeByte(2); o.writeInt(m.proto); o.writeByte(m.mode.ordinal); o.bytes(m.nonce); o.bytes(m.proof); o.info(m.info) }
            is Msg.Resume -> { o.writeByte(3); o.bytes(m.sessionId); o.bytes(m.nonce); o.bytes(m.proof); o.writeLong(m.haveOffset); o.str(m.planDigest) }
            is Msg.AuthOk -> { o.writeByte(4); o.bytes(m.proof); o.info(m.info); o.writeLong(m.resumeFrom) }
            is Msg.Reject -> { o.writeByte(5); o.writeByte(m.code.ordinal); o.str(m.detail); o.writeInt(m.remaining) }
            Msg.Confirmed -> o.writeByte(6)
            is Msg.PlanMsg -> { o.writeByte(7); val s = m.summary; o.writeLong(s.totalBytes); o.writeLong(s.payloadBytes); o.writeInt(s.fileCount); o.str(s.digest); o.str(s.selection); o.str(s.roots); o.writeInt(m.chunkSize) }
            is Msg.Accept -> { o.writeByte(8); o.writeLong(m.resumeFrom) }
            is Msg.Refuse -> { o.writeByte(9); o.writeByte(m.code.ordinal); o.writeLong(m.needed); o.writeLong(m.free); o.str(m.detail) }
            is Msg.Chunk -> { o.writeByte(10); o.writeLong(m.offset); o.bytes(m.data); o.bytes(m.tag) }
            is Msg.Ack -> { o.writeByte(11); o.writeLong(m.offset) }
            is Msg.End -> { o.writeByte(12); o.writeLong(m.total); o.bytes(m.sha256); o.bytes(m.tag) }
            Msg.Done -> o.writeByte(13)
            is Msg.Failed -> { o.writeByte(14); o.str(m.detail) }
            is Msg.Abort -> { o.writeByte(15); o.str(m.reason) }
            is Msg.Pause -> { o.writeByte(16); o.writeBoolean(m.paused) }
        }
        o.flush(); return bo.toByteArray()
    }

    fun decode(frame: ByteArray): Msg {
        if (frame.isEmpty() || frame.size > MAX_FRAME) throw WireException("bad frame")
        val i = DataInputStream(ByteArrayInputStream(frame))
        try {
            val m = when (val t = i.readUnsignedByte()) {
                1 -> Msg.Challenge(i.readInt(), i.bytes(64))
                2 -> Msg.Auth(i.readInt(), AuthMode.entries.getOrNull(i.readUnsignedByte()) ?: throw WireException("bad mode"), i.bytes(64), i.bytes(64), i.info())
                3 -> Msg.Resume(i.bytes(64), i.bytes(64), i.bytes(64), i.readLong(), i.str())
                4 -> Msg.AuthOk(i.bytes(64), i.info(), i.readLong())
                5 -> Msg.Reject(RejectCode.entries.getOrNull(i.readUnsignedByte()) ?: throw WireException("bad code"), i.str(), i.readInt())
                6 -> Msg.Confirmed
                7 -> Msg.PlanMsg(PlanSummary(i.readLong(), i.readLong(), i.readInt(), i.str(), i.str(), i.str()), i.readInt())
                8 -> Msg.Accept(i.readLong())
                9 -> Msg.Refuse(RefuseCode.entries.getOrNull(i.readUnsignedByte()) ?: throw WireException("bad code"), i.readLong(), i.readLong(), i.str())
                10 -> Msg.Chunk(i.readLong(), i.bytes(), i.bytes(64))
                11 -> Msg.Ack(i.readLong())
                12 -> Msg.End(i.readLong(), i.bytes(64), i.bytes(64))
                13 -> Msg.Done
                14 -> Msg.Failed(i.str())
                15 -> Msg.Abort(i.str())
                16 -> Msg.Pause(i.readBoolean())
                else -> throw WireException("unknown message $t")
            }
            return m
        } catch (e: java.io.EOFException) { throw WireException("truncated message") }
    }
}
