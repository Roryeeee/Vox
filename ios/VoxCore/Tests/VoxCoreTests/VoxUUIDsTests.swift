import XCTest
@testable import VoxCore

final class VoxUUIDsTests: XCTestCase {
    func testUUIDsMatchSpec() throws {
        XCTAssertEqual(VoxUUIDs.service.lowercased(), "72f7ffbb-278a-4bba-b0f1-66d9528c3583")
        XCTAssertEqual(VoxUUIDs.characteristic.lowercased(), "a2e356d5-51a1-438b-bbfb-0187f102f388")
    }
}
