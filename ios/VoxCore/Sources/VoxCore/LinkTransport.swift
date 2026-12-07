import Foundation

/// Link id of the internet link (Bluetooth links are "c:..." and "p:...").
public let netLinkId = "net"

public protocol LinkTransportListener: AnyObject {
    func linkUp(_ linkId: String)
    func linkDown(_ linkId: String)
    func linkData(_ linkId: String, _ data: Data)
}

/// A set of live point-to-point links to neighbouring phones (Bluetooth today).
/// Methods may be called from any thread.
public protocol LinkTransport: AnyObject {
    var listener: LinkTransportListener? { get set }
    func send(_ linkId: String, _ data: Data)
    func links() -> [String]
    /// True if this phone is the Bluetooth *central* on that link.
    func isCentral(_ linkId: String) -> Bool
    /// Close a link (only possible on the central side).
    func disconnect(_ linkId: String)
}
