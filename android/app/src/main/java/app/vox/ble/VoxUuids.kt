package app.vox.ble

import java.util.UUID

/** Frozen identifiers. Changing these makes new builds invisible to old ones. See protocol/SPEC.md. */
object VoxUuids {
    val SERVICE: UUID = UUID.fromString("72f7ffbb-278a-4bba-b0f1-66d9528c3583")
    val CHARACTERISTIC: UUID = UUID.fromString("a2e356d5-51a1-438b-bbfb-0187f102f388")

    /** Standard Client Characteristic Configuration descriptor (enables notifications). */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}
