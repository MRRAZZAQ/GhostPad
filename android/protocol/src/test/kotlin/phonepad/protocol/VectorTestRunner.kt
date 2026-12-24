package phonepad.protocol

import java.io.File
import kotlin.system.exitProcess

/**
 * JVM conformance runner: loads the same shared/protocol/vectors.json as the C#
 * suite, decodes each vector, re-encodes it and requires byte-identical output.
 * Negative vectors must raise the declared ProtocolException error code.
 */
private fun fail(message: String): Nothing = throw AssertionError(message)
private fun check(condition: Boolean, message: String) {
    if (!condition) fail(message)
}

/** Minimal parser for the flat string-valued JSON produced by VectorGenerator. */
private fun parseVectors(text: String): List<Map<String, String>> {
    val results = mutableListOf<Map<String, String>>()
    val objectRegex = Regex("\\{([^{}]*)\\}")
    val pairRegex = Regex("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    for (objectMatch in objectRegex.findAll(text)) {
        val map = mutableMapOf<String, String>()
        for (pair in pairRegex.findAll(objectMatch.groupValues[1])) {
            val value = pair.groupValues[2]
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
            map[pair.groupValues[1]] = value
        }
        if (map.containsKey("operation")) results.add(map)
    }
    return results
}

private fun findVectorPath(): String {
    var dir = File(".").absoluteFile
    while (true) {
        val candidate = File(dir, "shared/protocol/vectors.json")
        if (candidate.exists()) return candidate.path
        val parent = dir.parentFile ?: break
        dir = parent
    }
    error("Cannot find shared/protocol/vectors.json")
}

private fun deriveNonce(c: Map<String, String>, header: Header): ByteArray {
    val key = ByteUtil.unhex(c["key"] ?: "")
    val direction = (c["direction"] ?: "0").toInt().toByte()
    return when (c["type"]) {
        "PAIR_REQUEST", "PAIR_RESPONSE" ->
            KeyDerivation.pairingNonce(key, ByteUtil.unhex(c["server_nonce"] ?: ""), direction)
        else -> KeyDerivation.sessionNonce(key, header.sessionId, header.sequence, direction)
    }
}

private fun assertProtectedFields(c: Map<String, String>, packet: ByteArray) {
    val aad = c["aad"] ?: ""
    if (aad.isEmpty()) return
    check(c["header"] == aad, "AAD must equal the 16-byte header")
    val header = Header.parse(packet)
    val resealed = PacketCodec.seal(
        header,
        ByteUtil.unhex(c["plaintext"] ?: ""),
        ByteUtil.unhex(c["key"] ?: ""),
        ByteUtil.unhex(c["nonce"] ?: "")
    )
    check(
        c["ciphertext"] == ByteUtil.hex(resealed.copyOfRange(16, resealed.size - 16)),
        "ciphertext mismatch"
    )
    check(
        c["tag"] == ByteUtil.hex(resealed.copyOfRange(resealed.size - 16, resealed.size)),
        "tag mismatch"
    )
    check(c["nonce"] == ByteUtil.hex(deriveNonce(c, header)), "derived nonce mismatch")
}

private fun assertReencode(c: Map<String, String>, actual: ByteArray) {
    check(c["packet"] == ByteUtil.hex(actual), "re-encoded bytes differ from vector packet")
}

private fun runCase(c: Map<String, String>) {
    val packet = ByteUtil.unhex(c["packet"] ?: "")
    val operation = c["operation"]

    if (operation in setOf("pair_request", "pair_response", "input", "rumble", "ping", "status") &&
        (c["expected_error"] ?: "").isEmpty()
    ) {
        assertProtectedFields(c, packet)
    }

    when (operation) {
        "discover" -> {
            val r = PacketCodec.decodeDiscover(packet)
            check(r.phoneName == c["d_name"], "phone name mismatch")
            check(r.highestVersion == (c["d_version"] ?: "").toInt(), "version mismatch")
            assertReencode(c, PacketCodec.encodeDiscover(r.phoneName, r.highestVersion))
        }

        "offer" -> {
            val r = PacketCodec.decodeOffer(packet)
            check(r.pcName == c["d_name"], "pc name mismatch")
            check(r.version == (c["d_version"] ?: "").toInt(), "version mismatch")
            check(r.port == (c["d_port"] ?: "").toInt(), "port mismatch")
            check(ByteUtil.hex(r.serverNonce) == c["d_server_nonce"], "serverNonce mismatch")
            check(ByteUtil.hex(r.installId) == c["d_install_id"], "installId mismatch")
            assertReencode(c, PacketCodec.encodeOffer(r))
        }

        "pair_request" -> {
            val serverNonce = ByteUtil.unhex(c["server_nonce"] ?: "")
            val key = ByteUtil.unhex(c["key"] ?: "")
            val r = PacketCodec.decodePairRequest(packet, serverNonce, key)
            check(r.pin == c["d_pin"], "PIN mismatch")
            check(ByteUtil.hex(r.phoneNonce) == c["d_phone_nonce"], "phoneNonce mismatch")
            assertReencode(c, PacketCodec.encodePairRequest(serverNonce, key, r.phoneNonce, r.pin))
        }

        "pair_response" -> {
            val serverNonce = ByteUtil.unhex(c["server_nonce"] ?: "")
            val key = ByteUtil.unhex(c["key"] ?: "")
            val r = PacketCodec.decodePairResponse(packet, serverNonce, key)
            check(r.status == (c["d_status"] ?: "").toInt(), "status mismatch")
            check(
                ByteUtil.hex(ByteUtil.u32le(r.sessionId)) == c["d_session_id"],
                "sessionId mismatch"
            )
            assertReencode(c, PacketCodec.encodePairResponse(serverNonce, key, r.status, r.sessionId))
        }

        "input" -> {
            val key = ByteUtil.unhex(c["key"] ?: "")
            val r = PacketCodec.decodeInput(packet, key)
            check(r.buttons == (c["d_buttons"] ?: "").toInt(), "buttons mismatch")
            check(r.dpad == (c["d_dpad"] ?: "").toInt(), "dpad mismatch")
            check(r.leftX == (c["d_lx"] ?: "").toInt(), "leftX mismatch")
            check(r.leftY == (c["d_ly"] ?: "").toInt(), "leftY mismatch")
            check(r.rightX == (c["d_rx"] ?: "").toInt(), "rightX mismatch")
            check(r.rightY == (c["d_ry"] ?: "").toInt(), "rightY mismatch")
            check(r.leftTrigger == (c["d_lt"] ?: "").toInt(), "leftTrigger mismatch")
            check(r.rightTrigger == (c["d_rt"] ?: "").toInt(), "rightTrigger mismatch")
            check(r.timestampMs == (c["d_timestamp"] ?: "").toLong(), "timestamp mismatch")
            val sessionId = ByteUtil.readU32le(ByteUtil.unhex(c["session_id"] ?: ""), 0)
            assertReencode(
                c,
                PacketCodec.encodeInput(key, sessionId, (c["sequence"] ?: "").toLong(), r)
            )
        }

        "rumble" -> {
            val key = ByteUtil.unhex(c["key"] ?: "")
            val r = PacketCodec.decodeRumble(packet, key)
            check(r.left == (c["d_left"] ?: "").toInt(), "left motor mismatch")
            check(r.right == (c["d_right"] ?: "").toInt(), "right motor mismatch")
            check(r.durationMs == (c["d_duration"] ?: "").toInt(), "duration mismatch")
            check(r.mode == (c["d_mode"] ?: "").toInt(), "mode mismatch")
            val sessionId = ByteUtil.readU32le(ByteUtil.unhex(c["session_id"] ?: ""), 0)
            assertReencode(
                c,
                PacketCodec.encodeRumble(key, sessionId, (c["sequence"] ?: "").toLong(), r)
            )
        }

        "status" -> {
            val key = ByteUtil.unhex(c["key"] ?: "")
            val r = PacketCodec.decodeStatus(packet, key)
            check(r.packetsReceived == (c["d_received"] ?: "").toLong(), "received mismatch")
            check(r.packetsDropped == (c["d_dropped"] ?: "").toLong(), "dropped mismatch")
            check(r.rttMs == (c["d_rtt"] ?: "").toInt(), "rtt mismatch")
            check(r.flags == (c["d_flags"] ?: "").toInt(), "flags mismatch")
            val sessionId = ByteUtil.readU32le(ByteUtil.unhex(c["session_id"] ?: ""), 0)
            assertReencode(
                c,
                PacketCodec.encodeStatus(key, sessionId, (c["sequence"] ?: "").toLong(), r)
            )
        }

        "ping" -> {
            val key = ByteUtil.unhex(c["key"] ?: "")
            val direction = (c["direction"] ?: "0").toInt().toByte()
            PacketCodec.decodeHeartbeat(packet, key, MessageType.PING, direction)
            val sessionId = ByteUtil.readU32le(ByteUtil.unhex(c["session_id"] ?: ""), 0)
            assertReencode(
                c,
                PacketCodec.encodeHeartbeat(key, sessionId, (c["sequence"] ?: "").toLong(), MessageType.PING, direction)
            )
        }

        "error" -> {
            val r = PacketCodec.decodeError(packet)
            check(r.code == (c["d_code"] ?: "").toInt(), "error code mismatch")
            check(r.message == c["d_message"], "error message mismatch")
            assertReencode(
                c,
                PacketCodec.encodeError(ErrorCode.entries.first { it.value == r.code }, r.message)
            )
        }

        "replay_window" -> {
            val window = ReplayWindow()
            check(window.accept((c["prior_sequence"] ?: "").toLong()), "prior sequence should be accepted")
            val accepted = window.accept((c["sequence"] ?: "").toLong())
            if ((c["expected_error"] ?: "").isEmpty()) {
                check(accepted, "forward sequence should be accepted")
            } else {
                throw ProtocolException(ErrorCode.REPLAY_VIOLATION, "replay window rejected sequence")
            }
        }

        "kdf_provisioning" -> check(
            c["expected"] == ByteUtil.hex(
                KeyDerivation.provisioningKey(
                    ByteUtil.unhex(c["server_nonce"] ?: ""),
                    KeyDerivation.pinAscii(c["pin"] ?: "")
                )
            ),
            "provisioning key mismatch"
        )

        "kdf_session" -> check(
            c["expected"] == ByteUtil.hex(
                KeyDerivation.sessionKey(
                    ByteUtil.unhex(c["server_nonce"] ?: ""),
                    ByteUtil.unhex(c["phone_nonce"] ?: ""),
                    ByteUtil.unhex(c["provisioning_key"] ?: "")
                )
            ),
            "session key mismatch"
        )

        "kdf_nonce_prefix" -> check(
            c["expected"] == ByteUtil.hex(KeyDerivation.noncePrefix(ByteUtil.unhex(c["key"] ?: ""))),
            "nonce prefix mismatch"
        )

        "nonce_pairing" -> check(
            c["expected"] == ByteUtil.hex(
                KeyDerivation.pairingNonce(
                    ByteUtil.unhex(c["key"] ?: ""),
                    ByteUtil.unhex(c["server_nonce"] ?: ""),
                    (c["direction"] ?: "0").toInt().toByte()
                )
            ),
            "pairing nonce mismatch"
        )

        "nonce_session" -> check(
            c["expected"] == ByteUtil.hex(
                KeyDerivation.sessionNonce(
                    ByteUtil.unhex(c["key"] ?: ""),
                    ByteUtil.readU32le(ByteUtil.unhex(c["session_id"] ?: ""), 0),
                    (c["sequence"] ?: "").toLong(),
                    (c["direction"] ?: "0").toInt().toByte()
                )
            ),
            "session nonce mismatch"
        )

        "next_sequence" -> check(
            c["expected"] == ReplayWindow.next((c["sequence"] ?: "").toLong()).toString(),
            "next sequence mismatch"
        )

        else -> fail("Unknown vector operation '$operation'")
    }
}

fun main(args: Array<String>) {
    val path = args.firstOrNull() ?: findVectorPath()
    val cases = parseVectors(File(path).readText())
    check(cases.isNotEmpty(), "No vectors were loaded from $path")

    var passed = 0
    val failures = mutableListOf<String>()
    for (c in cases) {
        val name = c["name"] ?: "unnamed"
        val expected = c["expected_error"] ?: ""
        try {
            runCase(c)
            if (expected.isNotEmpty()) fail("expected $expected but the operation succeeded")
            passed++
            println("PASS  $name")
        } catch (ex: ProtocolException) {
            if (expected.isEmpty()) {
                val message = "unexpected ${ex.code}: ${ex.message}"
                failures.add("$name -> $message")
                println("FAIL  $name -> $message")
            } else if (ex.code.value.toString() != expected) {
                val message = "expected code $expected but got ${ex.code.value} (${ex.code.name})"
                failures.add("$name -> $message")
                println("FAIL  $name -> $message")
            } else {
                passed++
                println("PASS  $name (expected ${ex.code})")
            }
        } catch (ex: Throwable) {
            val message = "${ex.javaClass.simpleName}: ${ex.message}"
            failures.add("$name -> $message")
            println("FAIL  $name -> $message")
        }
    }

    println("Kotlin vectors: $passed passed, ${failures.size} failed, ${cases.size} total")
    if (failures.isNotEmpty()) {
        failures.forEach { println("  - $it") }
        exitProcess(1)
    }
}
