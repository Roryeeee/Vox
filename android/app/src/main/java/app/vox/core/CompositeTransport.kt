package app.vox.core

/** Presents Bluetooth and the internet link to the Messenger as one transport. */
class CompositeTransport(private val ble: LinkTransport, private val net: LinkTransport) : LinkTransport, LinkTransport.Listener {
    override var listener: LinkTransport.Listener? = null

    init {
        ble.listener = this
        net.listener = this
    }

    override fun send(linkId: String, data: ByteArray) {
        if (linkId == NET_LINK) net.send(linkId, data) else ble.send(linkId, data)
    }

    override fun links(): Collection<String> = ble.links() + net.links()

    override fun isCentral(linkId: String): Boolean = linkId != NET_LINK && ble.isCentral(linkId)

    override fun disconnect(linkId: String) {
        if (linkId != NET_LINK) ble.disconnect(linkId)
    }

    override fun onLinkUp(linkId: String) {
        listener?.onLinkUp(linkId)
    }

    override fun onLinkDown(linkId: String) {
        listener?.onLinkDown(linkId)
    }

    override fun onData(linkId: String, data: ByteArray) {
        listener?.onData(linkId, data)
    }
}
