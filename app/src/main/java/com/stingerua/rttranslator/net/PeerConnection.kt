package com.stingerua.rttranslator.net

import java.io.IOException
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** TCP-соединение со вторым телефоном: JSON-строки, пинг и обнаружение обрыва. */
class PeerConnection(
    private val socket: Socket,
    private val myCode: String,
    /** true — соединились мы, false — подключились к нам. */
    val outgoing: Boolean,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        /** Собеседник представился; вернуть false, чтобы отказаться от соединения. */
        fun onHello(connection: PeerConnection, peerCode: String): Boolean
        fun onMessage(connection: PeerConnection, message: Message)
        fun onClosed(connection: PeerConnection)
    }

    val remoteAddress: String = socket.inetAddress?.hostAddress?.substringBefore('%').orEmpty()
    val createdAt: Long = System.nanoTime()

    private val outbox = LinkedBlockingQueue<Message>()
    private val closed = AtomicBoolean(false)

    fun start() {
        thread(name = "peer-read", isDaemon = true) { guarded(::readLoop) }
        thread(name = "peer-write", isDaemon = true) { guarded(::writeLoop) }
    }

    fun send(message: Message) {
        if (!closed.get()) outbox += message
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        outbox += PING // будит пишущий поток
        callbacks.onClosed(this)
    }

    private fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            // Обрыв связи — обычное дело, переподключением занимается PeerLink.
        } finally {
            close()
        }
    }

    private fun readLoop() {
        socket.tcpNoDelay = true
        socket.soTimeout = SILENCE_LIMIT_MS
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        val hello = reader.readLine()?.let(Message::decode) ?: return
        if (hello.type != Message.Type.HELLO || !callbacks.onHello(this, hello.text)) return
        while (!closed.get()) {
            val line = reader.readLine() ?: return
            val message = Message.decode(line) ?: continue
            if (message.type == Message.Type.PARTIAL || message.type == Message.Type.CHUNK) {
                callbacks.onMessage(this, message)
            }
        }
    }

    private fun writeLoop() {
        val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
        var next = Message(Message.Type.HELLO, text = myCode)
        while (!closed.get()) {
            writer.write(next.encode())
            writer.write("\n")
            writer.flush()
            next = outbox.poll(PING_PERIOD_MS, TimeUnit.MILLISECONDS) ?: PING
        }
    }

    private companion object {
        const val PING_PERIOD_MS = 2000L
        const val SILENCE_LIMIT_MS = 7000
        val PING = Message(Message.Type.PING)
    }
}
