package app.vox.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simulated phones wired together in memory. */
class MeshRouterTest {
    private class Node(val name: String) {
        val id = ByteArray(8).also { java.util.Random(name.hashCode().toLong()).nextBytes(it) }
        val neighbours = HashMap<String, Node>()
        val received = ArrayList<Packet>()
        lateinit var router: MeshRouter
    }

    private fun makeNode(name: String): Node {
        val n = Node(name)
        n.router = MeshRouter(
            n.id,
            { link, data -> n.neighbours[link]!!.let { other -> other.router.receive(n.name, data) } },
            { n.neighbours.keys },
            { p, _ -> n.received.add(p) },
        )
        return n
    }

    private fun connect(a: Node, b: Node) {
        a.neighbours[b.name] = b
        b.neighbours[a.name] = a
    }

    private fun line(count: Int): List<Node> {
        val nodes = (0 until count).map { makeNode("n$it") }
        for (i in 0 until count - 1) connect(nodes[i], nodes[i + 1])
        return nodes
    }

    private fun packetFrom(n: Node, payload: ByteArray, ttl: Int = Wire.DEFAULT_TTL, recipient: ByteArray? = null) =
        Packet(PacketType.PUBLIC_MSG, ttl, n.router.nextTimestamp(), n.id, recipient, payload)

    @Test
    fun broadcastCrossesTwoHopsAndIsNotEchoedBack() {
        val (a, b, c) = line(3)
        a.router.send(packetFrom(a, "hi".toByteArray()))
        assertEquals(1, b.received.size)
        assertEquals(1, c.received.size)
        assertEquals(0, a.received.size)
    }

    @Test
    fun loopsDoNotDuplicateDelivery() {
        val a = makeNode("a")
        val b = makeNode("b")
        val c = makeNode("c")
        connect(a, b); connect(b, c); connect(c, a)
        a.router.send(packetFrom(a, "x".toByteArray()))
        assertEquals(1, b.received.size)
        assertEquals(1, c.received.size)
    }

    @Test
    fun ttlLimitsReach() {
        val nodes = line(10)
        nodes[0].router.send(packetFrom(nodes[0], "x".toByteArray(), ttl = 3))
        assertEquals(1, nodes[3].received.size) // 3 hops away: reached
        assertEquals(0, nodes[4].received.size) // 4 hops away: not reached
    }

    @Test
    fun addressedPacketIsOnlyDeliveredToRecipient() {
        val (a, b, c) = line(3)
        a.router.send(packetFrom(a, "for c".toByteArray(), recipient = c.id))
        assertEquals(0, b.received.size)
        assertEquals(1, c.received.size)
    }

    @Test
    fun largePacketIsFragmentedAndReassembledAcrossHops() {
        val (a, b, c) = line(3)
        val payload = ByteArray(1500) { (it * 7).toByte() }
        a.router.send(packetFrom(a, payload))
        assertEquals(1, c.received.size)
        assertArrayEquals(payload, c.received[0].payload)
        assertEquals(1, b.received.size)
    }

    @Test
    fun everyLinkWriteFitsInOneBluetoothPacket() {
        val a = makeNode("a")
        val sizes = ArrayList<Int>()
        val router = MeshRouter(a.id, { _, d -> sizes.add(d.size) }, { listOf("x") }, { _, _ -> })
        router.send(Packet(PacketType.PUBLIC_MSG, 7, router.nextTimestamp(), a.id, null, ByteArray(3000)))
        assertTrue(sizes.isNotEmpty())
        assertTrue("largest write was ${sizes.max()}", sizes.all { it <= Wire.MAX_PACKET })
    }

    @Test
    fun timestampsStrictlyIncrease() {
        val a = makeNode("a")
        var last = 0L
        repeat(100) {
            val t = a.router.nextTimestamp()
            assertTrue(t > last)
            last = t
        }
    }
}
