package com.starlinkaim

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Talks to the Starlink dish on the local network, the same way the official
 * Starlink app and the dish's built-in status page do (gRPC-web on port 9201).
 *
 * It sends Request{ get_status } and reads, from the reply,
 * Response.dish_get_status (2004) -> DishGetStatusResponse.alignment_stats (1027):
 *   1 has_actuators, 2 actuator_state, 3 tilt_angle_deg,
 *   4 boresight_azimuth_deg, 5 boresight_elevation_deg,
 *   6 attitude_estimation_state, 7 attitude_uncertainty_deg,
 *   8 desired_boresight_azimuth_deg, 9 desired_boresight_elevation_deg
 * Field numbers come from SpaceX's published device protobufs.
 */
object DishClient {
    private const val URL_STR = "http://192.168.100.1:9201/SpaceX.API.Device.Device/Handle"

    // gRPC-web frame: flag 0, length 3, then field 1004 (get_status) with an empty message.
    private val GET_STATUS = byteArrayOf(0, 0, 0, 0, 3, 0xE2.toByte(), 0x3E, 0)

    fun alignment(): JSONObject {
        val c = URL(URL_STR).openConnection() as HttpURLConnection
        c.connectTimeout = 2500
        c.readTimeout = 4000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/grpc-web+proto")
        c.setRequestProperty("X-Grpc-Web", "1")
        c.setRequestProperty("Accept", "application/grpc-web+proto")
        try {
            try {
                c.outputStream.use { it.write(GET_STATUS) }
                if (c.responseCode != 200) throw RuntimeException("dish replied ${c.responseCode}")
            } catch (e: SocketTimeoutException) {
                throw RuntimeException("dish not found: connect the phone to your Starlink Wi-Fi")
            } catch (e: java.net.ConnectException) {
                throw RuntimeException("dish not found: connect the phone to your Starlink Wi-Fi")
            }
            val body = c.inputStream.use { it.readBytes() }
            val msg = firstDataFrame(body) ?: throw RuntimeException(
                c.getHeaderField("grpc-message") ?: "empty reply from dish"
            )
            val status = Proto(msg).find(2004) ?: throw RuntimeException("this device isn't a Starlink dish")
            val align = Proto(status).find(1027) ?: throw RuntimeException("dish didn't report its alignment")
            val out = JSONObject()
            Proto(align).forEach { field, wire, value ->
                when {
                    wire == 5 -> {
                        val f = java.lang.Float.intBitsToFloat(value.toInt())
                        when (field) {
                            3 -> out.put("tilt", f.toDouble())
                            4 -> out.put("az", f.toDouble())
                            5 -> out.put("el", f.toDouble())
                            7 -> out.put("uncertainty", f.toDouble())
                            8 -> out.put("wantAz", f.toDouble())
                            9 -> out.put("wantEl", f.toDouble())
                        }
                    }
                    wire == 0 && field == 1 -> out.put("hasActuators", value)
                    wire == 0 && field == 2 -> out.put("actuatorState", value)
                    wire == 0 && field == 6 -> out.put("attitudeState", value)
                }
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    private fun firstDataFrame(b: ByteArray): ByteArray? {
        var i = 0
        while (i + 5 <= b.size) {
            val flag = b[i].toInt() and 0xFF
            val len = ((b[i + 1].toInt() and 0xFF) shl 24) or ((b[i + 2].toInt() and 0xFF) shl 16) or
                ((b[i + 3].toInt() and 0xFF) shl 8) or (b[i + 4].toInt() and 0xFF)
            val start = i + 5
            if (start + len > b.size) return null
            if (flag and 0x80 == 0) return b.copyOfRange(start, start + len)
            i = start + len
        }
        return null
    }

    /** Minimal protobuf reader: enough to walk fields and pull out sub-messages and floats. */
    private class Proto(private val b: ByteArray) {
        private fun varint(pos: IntArray): Long {
            var result = 0L
            var shift = 0
            while (pos[0] < b.size) {
                val x = b[pos[0]++].toInt() and 0xFF
                result = result or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return result
                shift += 7
            }
            throw RuntimeException("bad reply from dish")
        }

        /** Calls f(field, wireType, value) for scalars; value is the raw bits. */
        fun forEach(sub: ((Int, ByteArray) -> Unit)? = null, f: (Int, Int, Long) -> Unit) {
            val pos = intArrayOf(0)
            while (pos[0] < b.size) {
                val key = varint(pos)
                val field = (key ushr 3).toInt()
                when (val wire = (key and 7).toInt()) {
                    0 -> f(field, wire, varint(pos))
                    1 -> { pos[0] += 8 }
                    2 -> {
                        val len = varint(pos).toInt()
                        sub?.invoke(field, b.copyOfRange(pos[0], pos[0] + len))
                        pos[0] += len
                    }
                    5 -> {
                        val p = pos[0]
                        val v = (b[p].toLong() and 0xFF) or ((b[p + 1].toLong() and 0xFF) shl 8) or
                            ((b[p + 2].toLong() and 0xFF) shl 16) or ((b[p + 3].toLong() and 0xFF) shl 24)
                        pos[0] += 4
                        f(field, wire, v)
                    }
                    else -> throw RuntimeException("bad reply from dish")
                }
            }
        }


        fun find(field: Int): ByteArray? {
            var found: ByteArray? = null
            forEach(sub = { n, bytes -> if (n == field && found == null) found = bytes }) { _, _, _ -> }
            return found
        }
    }
}
