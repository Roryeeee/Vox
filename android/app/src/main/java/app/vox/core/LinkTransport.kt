package app.vox.core

const val NET_LINK = "net"

/** A set of live point-to-point links to neighbouring phones (Bluetooth today). */
interface LinkTransport {
    interface Listener {
        fun onLinkUp(linkId: String)
        fun onLinkDown(linkId: String)
        fun onData(linkId: String, data: ByteArray)
    }

    var listener: Listener?
    fun send(linkId: String, data: ByteArray)
    fun links(): Collection<String>

    /** True if this phone is the Bluetooth *central* on that link. */
    fun isCentral(linkId: String): Boolean

    /** Close a link (only meaningful on the central side). */
    fun disconnect(linkId: String)
}
