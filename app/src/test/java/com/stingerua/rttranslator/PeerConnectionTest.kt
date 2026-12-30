package com.stingerua.rttranslator

import com.stingerua.rttranslator.net.Message
import com.stingerua.rttranslator.net.PeerConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PeerConnectionTest {
    private class Recorder(val accept: Boolean = true) : PeerConnection.Callbacks {
        val hello = LinkedBlockingQueue<String>()
        val messages = LinkedBlockingQueue<Message>()
        val closed = CountDownLatch(1)
        override fun onHello(connection: PeerConnection, peerCode: String): Boolean {
            hello += peerCode
            return accept
        }
        override fun onMessage(connection: PeerConnection, message: Message) { messages += message }
        override fun onClosed(connection: PeerConnection) = closed.countDown()
    }

    private fun pair(a: Recorder, b: Recorder): Pair<PeerConnection, PeerConnection> =
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val client = Socket(server.inetAddress, server.localPort)
            val ru = PeerConnection(client, "ru", true, a)
            val tr = PeerConnection(server.accept(), "tr", false, b)
            ru.start()
            tr.start()
            ru to tr
        }

    @Test fun messagesArriveInOrderBothWays() {
        val a = Recorder()
        val b = Recorder()
        val (ru, tr) = pair(a, b)
        assertEquals("tr", a.hello.poll(3, TimeUnit.SECONDS))
        assertEquals("ru", b.hello.poll(3, TimeUnit.SECONDS))
        val sent = listOf(
            Message(Message.Type.PARTIAL, "Yarın", "Завтра"),
            Message(Message.Type.CHUNK, "Yarın \"sekizde\"\ngel, ığüşöç", "Завтра приходи"),
        )
        sent.forEach(ru::send)
        assertEquals(sent, List(2) { b.messages.poll(3, TimeUnit.SECONDS) })
        val reply = Message(Message.Type.CHUNK, "Хорошо", "Tamam")
        tr.send(reply)
        assertEquals(reply, a.messages.poll(3, TimeUnit.SECONDS))
        ru.close()
        assertTrue(b.closed.await(3, TimeUnit.SECONDS))
    }

    /** Дольше предела тишины: соединение должны удержать пинги. */
    @Test fun idleConnectionStaysOpen() {
        val a = Recorder()
        val b = Recorder()
        val (ru, _) = pair(a, b)
        assertTrue(!b.closed.await(8, TimeUnit.SECONDS))
        ru.close()
    }

    @Test fun rejectedPeerIsDisconnected() {
        val a = Recorder()
        val b = Recorder(accept = false)
        pair(a, b)
        assertTrue(a.closed.await(3, TimeUnit.SECONDS))
        assertTrue(b.closed.await(3, TimeUnit.SECONDS))
    }

    @Test fun garbageIsIgnored() {
        assertNull(Message.decode("not json"))
        assertNull(Message.decode("{\"type\":\"OTHER\"}"))
    }
}
