import Foundation

/// Presents Bluetooth and the internet link to the Messenger as one transport.
public final class CompositeTransport: LinkTransport, LinkTransportListener {
    public weak var listener: LinkTransportListener?
    private let ble: LinkTransport
    private let net: LinkTransport

    public init(ble: LinkTransport, net: LinkTransport) {
        self.ble = ble
        self.net = net
        ble.listener = self
        net.listener = self
    }

    public func send(_ linkId: String, _ data: Data) {
        if linkId == netLinkId { net.send(linkId, data) } else { ble.send(linkId, data) }
    }

    public func links() -> [String] { ble.links() + net.links() }

    public func isCentral(_ linkId: String) -> Bool { linkId != netLinkId && ble.isCentral(linkId) }

    public func disconnect(_ linkId: String) {
        if linkId != netLinkId { ble.disconnect(linkId) }
    }

    public func linkUp(_ linkId: String) { listener?.linkUp(linkId) }
    public func linkDown(_ linkId: String) { listener?.linkDown(linkId) }
    public func linkData(_ linkId: String, _ data: Data) { listener?.linkData(linkId, data) }
}
