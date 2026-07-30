package com.example.ssbwalkietalkie

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class AudioEngine(private val onStateChange: (Boolean, Boolean) -> Unit, private val onLevel: (Float) -> Unit) {
    companion object {
        const val SAMPLE_RATE = 48000
        const val CHUNK_SIZE = 4096 // 4096 shorts = 8192 bytes
    }

    private val isConnected = AtomicBoolean(false)
    private val isConnecting = AtomicBoolean(false)
    private val isTransmitting = AtomicBoolean(false)

    @Volatile private var socket: Socket? = null
    @Volatile private var inputStream: InputStream? = null
    @Volatile private var outputStream: OutputStream? = null

    @Volatile private var readThread: Thread? = null
    @Volatile private var captureThread: Thread? = null

    @Synchronized
    fun connect(ip: String, port: Int) {
        if (isConnected.get() || isConnecting.get()) return
        isConnecting.set(true)
        Thread {
            try {
                socket = Socket()
                socket?.receiveBufferSize = 16384
                socket?.sendBufferSize = 16384
                socket?.connect(InetSocketAddress(ip, port), 5000)
                socket?.tcpNoDelay = true
                inputStream = socket?.getInputStream()
                outputStream = socket?.getOutputStream()
                isConnected.set(true)
                isConnecting.set(false)
                onStateChange(true, isTransmitting.get())
                startThreads()
            } catch (e: Exception) {
                Log.e("AudioEngine", "Connect failed", e)
                isConnecting.set(false)
                disconnect()
            }
        }.start()
    }

    @Synchronized
    fun disconnect() {
        isConnected.set(false)
        isTransmitting.set(false)
        try { socket?.close() } catch (e: Exception) {}
        socket = null
        inputStream = null
        outputStream = null
        onStateChange(false, false)
        onLevel(0f)
    }

    fun setPtt(active: Boolean) {
        if (!isConnected.get()) return
        isTransmitting.set(active)
        onStateChange(true, active)
        if (!active) {
            onLevel(0f)
        }
    }

    private fun startThreads() {
        readThread = Thread({ rxLoop() }, "rx-thread").apply { start() }
        captureThread = Thread({ txLoop() }, "tx-thread").apply { start() }
    }

    private fun rxLoop() {
        val minBufferSize = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack(
            AudioManager.STREAM_MUSIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBufferSize,
            AudioTrack.MODE_STREAM
        )
        track.play()

        val byteBuffer = ByteArray(CHUNK_SIZE * 2)
        val shortBuffer = ShortArray(CHUNK_SIZE)
        var leftoverByte: Byte? = null
        var lastUiUpdate = 0L

        try {
            while (isConnected.get()) {
                val ins = inputStream ?: break
                
                val offset = if (leftoverByte != null) 1 else 0
                if (leftoverByte != null) byteBuffer[0] = leftoverByte!!
                
                val nBytes = ins.read(byteBuffer, offset, byteBuffer.size - offset)
                if (nBytes > 0) {
                    val totalBytes = offset + nBytes
                    if (totalBytes % 2 != 0) {
                        leftoverByte = byteBuffer[totalBytes - 1]
                    } else {
                        leftoverByte = null
                    }
                    
                    val nShorts = totalBytes / 2
                    if (nShorts > 0) {
                        if (!isTransmitting.get()) {
                            track.write(byteBuffer, 0, nShorts * 2)
                            
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate > 60) {
                                ByteBuffer.wrap(byteBuffer, 0, nShorts * 2)
                                    .order(ByteOrder.LITTLE_ENDIAN)
                                    .asShortBuffer()
                                    .get(shortBuffer, 0, nShorts)
                                
                                var sum = 0.0
                                for (i in 0 until nShorts) {
                                    val v = shortBuffer[i].toDouble()
                                    sum += v * v
                                }
                                val rms = (sqrt(sum / nShorts) / 32768.0).toFloat().coerceIn(0f, 1f)
                                onLevel(rms)
                                lastUiUpdate = now
                            }
                        }
                    }
                } else if (nBytes < 0) {
                    break
                }
            }
        } catch (e: Exception) {
            Log.e("AudioEngine", "RX Loop Error", e)
        } finally {
            track.stop()
            track.release()
            disconnect()
        }
    }

    @SuppressLint("MissingPermission")
    private fun txLoop() {
        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBufferSize * 2
        )
        record.startRecording()

        val byteBuffer = ByteArray(CHUNK_SIZE * 2)
        val shortBuffer = ShortArray(CHUNK_SIZE)
        val zeroBuffer = ByteArray(CHUNK_SIZE * 2)
        var lastUiUpdate = 0L
        var wasTransmitting = false

        try {
            while (isConnected.get()) {
                val nBytes = record.read(byteBuffer, 0, byteBuffer.size)
                if (nBytes < 0) {
                    Log.e("AudioEngine", "AudioRecord read error: $nBytes")
                    Thread.sleep(100)
                    continue
                }
                
                val currentlyTransmitting = isTransmitting.get()
                
                if (currentlyTransmitting && !wasTransmitting) {
                    // Send ~340ms of silence to prime the PC's jitter buffer 
                    // and give the radio's TX relays time to settle (TX Delay)
                    val outs = outputStream
                    if (outs != null) {
                        for (i in 0 until 4) {
                            outs.write(zeroBuffer, 0, zeroBuffer.size)
                        }
                    }
                }
                
                if (currentlyTransmitting) {
                    if (nBytes > 0) {
                        val outs = outputStream
                        outs?.write(byteBuffer, 0, nBytes)
                        
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate > 60) {
                            val nShorts = nBytes / 2
                            ByteBuffer.wrap(byteBuffer, 0, nBytes)
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .asShortBuffer()
                                .get(shortBuffer, 0, nShorts)
                            
                            var sum = 0.0
                            for (i in 0 until nShorts) {
                                val v = shortBuffer[i].toDouble()
                                sum += v * v
                            }
                            val rms = (sqrt(sum / nShorts) / 32768.0).toFloat().coerceIn(0f, 1f)
                            onLevel(rms)
                            lastUiUpdate = now
                        }
                    }
                }
                wasTransmitting = currentlyTransmitting
            }
        } catch (e: Exception) {
            Log.e("AudioEngine", "TX Loop Error", e)
        } finally {
            record.stop()
            record.release()
        }
    }
}
