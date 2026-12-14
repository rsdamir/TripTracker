package com.peaks.tracker.data.lan

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Half-duplex walkie-talkie over UDP (PCM 16-bit mono 16 kHz).
 *
 * NOT ENCRYPTED: voice is sent as plain PCM on the local network. Anyone on
 * the same Wi-Fi can listen. The 4-digit code only selects a channel; it is
 * sent in clear and provides no confidentiality or authentication. (The old
 * AES-GCM layer derived its key from that same cleartext code, so it gave a
 * false sense of security and was removed in phase 2.)
 *
 * Packet layout: `PEAKS` (5) + 4-digit channel code ASCII (4) + plain PCM.
 */
class WalkieTalkieEngine(
    private val scope: CoroutineScope
) {
    private val sampleRate = 16_000
    private val channelConfigIn = AudioFormat.CHANNEL_IN_MONO
    private val channelConfigOut = AudioFormat.CHANNEL_OUT_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT

    private val _talking = MutableStateFlow(false)
    val talking: StateFlow<Boolean> = _talking.asStateFlow()

    private val _receiving = MutableStateFlow(false)
    val receiving: StateFlow<Boolean> = _receiving.asStateFlow()

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _status = MutableStateFlow("Ready")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _sessionPin = MutableStateFlow(generatePin())
    val sessionPin: StateFlow<String> = _sessionPin.asStateFlow()

    private var targetIp: String? = null
    private var targetPort: Int = LanUtils.WALKIE_PORT

    private var listenJob: Job? = null
    private var talkJob: Job? = null
    private var socket: DatagramSocket? = null
    private val stopTalk = AtomicBoolean(false)
    private val pinRef = AtomicReference(_sessionPin.value)

    fun setSessionPin(pin: String) {
        val cleaned = pin.filter { it.isDigit() }.take(4)
        if (cleaned.length != 4) {
            _status.value = "Channel code must be 4 digits"
            return
        }
        _sessionPin.value = cleaned
        pinRef.set(cleaned)
        _status.value = "Channel code set · $cleaned · unencrypted"
    }

    fun regeneratePin() {
        val p = generatePin()
        _sessionPin.value = p
        pinRef.set(p)
        _status.value = "New channel code · $p · unencrypted"
    }

    fun setTarget(ip: String?, port: Int = LanUtils.WALKIE_PORT) {
        targetIp = ip
        targetPort = port
        _status.value = if (ip != null) "Target: $ip · code ${pinRef.get()} · unencrypted" else "No peer selected"
    }

    fun start() {
        if (_active.value) return
        _active.value = true
        _status.value = "Listening · code ${pinRef.get()} · unencrypted"
        listenJob = scope.launch(Dispatchers.IO) {
            try {
                val s = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(LanUtils.WALKIE_PORT))
                    soTimeout = 500
                }
                socket = s
                val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelConfigOut, encoding)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(encoding)
                            .setChannelMask(channelConfigOut)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf.coerceAtLeast(sampleRate))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.play()

                val buf = ByteArray(4096)
                var lastPacket = 0L
                while (isActive && _active.value) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        s.receive(packet)
                        // Header: PEAKS (5) + PIN (4) = 9
                        if (packet.length < 9) continue
                        val data = packet.data
                        val magicOk = data[0] == 'P'.toByte() &&
                                data[1] == 'E'.toByte() &&
                                data[2] == 'A'.toByte() &&
                                data[3] == 'K'.toByte() &&
                                data[4] == 'S'.toByte()
                        if (!magicOk) continue
                        val pinBytes = data.copyOfRange(5, 9)
                        val pktPin = String(pinBytes, Charset.forName("US-ASCII"))
                        if (pktPin != pinRef.get()) continue
                        if (_talking.value) continue

                        // Plain PCM payload starts at index 9 (unencrypted).
                        val plaintext = data.copyOfRange(9, packet.length)
                        if (plaintext.isEmpty()) continue
                        track.write(plaintext, 0, plaintext.size)
                        lastPacket = System.currentTimeMillis()
                        _receiving.value = true
                    } catch (_: Exception) {
                        if (System.currentTimeMillis() - lastPacket > 400) {
                            _receiving.value = false
                        }
                    }
                }
                try {
                    track.stop()
                    track.release()
                } catch (_: Exception) {
                }
            } catch (e: Exception) {
                Log.e(TAG, "walkie listen failed", e)
                _status.value = "Error: ${e.message}"
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
                socket = null
                _receiving.value = false
            }
        }
    }

    fun stop() {
        _active.value = false
        stopTalking()
        listenJob?.cancel()
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        _status.value = "Stopped"
    }

    fun startTalking() {
        val ip = targetIp
        if (ip.isNullOrBlank()) {
            _status.value = "Select a device first"
            return
        }
        if (!_active.value) start()
        if (_talking.value) return
        stopTalk.set(false)
        _talking.value = true
        _status.value = "Talking…"
        talkJob = scope.launch(Dispatchers.IO) {
            var record: AudioRecord? = null
            var sendSocket: DatagramSocket? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfigIn, encoding)
                val bufSize = minBuf.coerceAtLeast(sampleRate / 5) * 2
                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    channelConfigIn,
                    encoding,
                    bufSize
                )
                if (record?.state != AudioRecord.STATE_INITIALIZED) {
                    _status.value = "Microphone not ready"
                    _talking.value = false
                    return@launch
                }
                record?.startRecording()
                val pcm = ShortArray(bufSize / 2)
                sendSocket = DatagramSocket()
                val addr = InetAddress.getByName(ip!!)
                val pin = pinRef.get()
                while (isActive && !stopTalk.get() && _talking.value) {
                    val n = record.read(pcm, 0, pcm.size)
                    if (n > 0) {
                        val plain = ByteArray(n * 2)
                        var idx = 0
                        for (i in 0 until n) {
                            val v = pcm[i].toInt()
                            plain[idx++] = (v and 0xFF).toByte()
                            plain[idx++] = ((v shr 8) and 0xFF).toByte()
                        }
                        // Build packet: header + plain PCM (unencrypted).
                        val packet = ByteArrayOutputStream()
                        val dout = DataOutputStream(packet)
                        dout.writeBytes("PEAKS")
                        dout.write(pin.toByteArray(Charset.forName("US-ASCII")))
                        dout.write(plain)
                        dout.flush()
                        val toSend = packet.toByteArray()
                        sendSocket.send(DatagramPacket(toSend, toSend.size, addr, targetPort))
                    }
                }
                sendSocket?.close()
            } catch (e: Exception) {
                Log.e(TAG, "talk failed", e)
                _status.value = "Send error: ${e.message}"
            } finally {
                try {
                    record?.stop()
                    record?.release()
                } catch (_: Exception) {
                }
                _talking.value = false
                if (_active.value) _status.value = "Listening · code ${pinRef.get()} · unencrypted"
            }
        }
    }

    fun stopTalking() {
        stopTalk.set(true)
        _talking.value = false
        talkJob?.cancel()
        talkJob = null
    }

    companion object {
        private const val TAG = "WalkieTalkie"
        private val secureRandom = SecureRandom()

        fun generatePin(): String {
            val n = secureRandom.nextInt(10_000)
            return String.format(Locale.US, "%04d", n)
        }
    }
}