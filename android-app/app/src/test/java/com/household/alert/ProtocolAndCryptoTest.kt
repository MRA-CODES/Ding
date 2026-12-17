package com.household.alert

import com.household.alert.crypto.PinCrypto
import com.household.alert.messaging.PeerClient
import com.household.alert.protocol.AppConfig
import com.household.alert.protocol.AudioFormat
import com.household.alert.protocol.DiscoveryMessage
import com.household.alert.protocol.HandshakeRequest
import com.household.alert.protocol.HouseConfig
import com.household.alert.protocol.HouseRole
import com.household.alert.protocol.PeerConfig
import com.household.alert.protocol.PeerType
import com.household.alert.protocol.ProtocolConstants
import com.household.alert.protocol.UserSettings
import com.household.alert.protocol.WsMessage
import com.household.alert.storage.JsonDataStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException

class ProtocolAndCryptoTest {
    private val json = ProtocolConstants.json

    @Test
    fun pinCryptoMatchesExpectedHmacAndPbkdf2() {
        val houseId = "550e8400-e29b-41d4-a716-446655440000"
        val salt = PinCrypto.uuidToBytes(houseId)
        assertEquals(16, salt.size)

        val hash1 = PinCrypto.hashPin("1234", houseId, salt)
        val hash2 = PinCrypto.hashPin("1234", houseId, salt)
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertTrue(PinCrypto.verifyPin("1234", houseId, salt, hash1))

        val key = PinCrypto.derivePinKey("1234", houseId, salt)
        val msg = "hello-ding".toByteArray()
        val sig = PinCrypto.signMessage(msg, key)
        assertTrue(PinCrypto.verifySignature(msg, key, sig))
    }

    @Test
    fun unsignedByteArraySerializesAsU8ForRustCompatibility() {
        val raw = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
        val alert = WsMessage.Alert(
            alertId = "a1",
            alertName = "Ding",
            audioData = raw,
            format = AudioFormat.WAV,
            senderId = "peer-1",
            senderName = "Phone",
            houseId = "550e8400-e29b-41d4-a716-446655440000",
            timestamp = "2026-12-14T21:00:00Z",
            nonce = "n1"
        )
        val encoded = json.encodeToString(WsMessage.serializer(), alert)
        assertTrue(encoded.contains("\"type\":\"alert\""))
        assertTrue(encoded.contains("\"house_id\":\"550e8400-e29b-41d4-a716-446655440000\""))
        assertTrue(encoded.contains("[0,127,128,255]"))

        val decoded = json.decodeFromString(WsMessage.serializer(), encoded) as WsMessage.Alert
        assertArrayEquals(raw, decoded.audioData)
        assertEquals("550e8400-e29b-41d4-a716-446655440000", decoded.houseId)
    }

    @Test
    fun discoveryAndHandshakeWireFormatMatchesWindowsProtocol() {
        val announce = DiscoveryMessage.Announce(
            houseId = "550e8400-e29b-41d4-a716-446655440000",
            houseName = "Smith Family",
            peerId = "11111111-1111-4111-8111-111111111111",
            peerName = "Pixel",
            peerType = PeerType.ANDROID,
            apiPort = 8080,
            wsPort = 8081,
            memberCount = 2,
            timestamp = "2026-12-14T21:00:00Z"
        )
        val rawJson = json.encodeToString(DiscoveryMessage.serializer(), announce)
        assertTrue(rawJson.contains("\"type\":\"ANNOUNCE\""))
        assertTrue(rawJson.contains("\"peer_type\":\"android\""))
        assertTrue(rawJson.contains("\"house_id\":\"550e8400-e29b-41d4-a716-446655440000\""))

        val parsed = json.decodeFromString(DiscoveryMessage.serializer(), rawJson)
        assertEquals(announce, parsed)

        val hs = HandshakeRequest(
            houseId = announce.houseId,
            peerId = announce.peerId,
            peerName = announce.peerName,
            peerType = PeerType.ANDROID,
            pinHash = "abcd",
            timestamp = "2026-12-14T21:00:00Z",
            nonce = "nonce-1"
        )
        val hsJson = json.encodeToString(HandshakeRequest.serializer(), hs)
        assertTrue(hsJson.contains("\"pin_hash\":\"abcd\""))
    }

    @Test
    fun ownerAndAdminRolesEnforcedCorrectly() {
        val house = HouseConfig(
            houseId = "550e8400-e29b-41d4-a716-446655440000",
            houseName = "Home",
            pinHash = "hash",
            pinSalt = ByteArray(16),
            ownerPeerId = "owner-1",
            adminPeerIds = listOf("owner-1", "admin-2")
        )
        assertEquals(HouseRole.OWNER, house.roleFor("owner-1"))
        assertEquals(HouseRole.ADMIN, house.roleFor("admin-2"))
        assertEquals(HouseRole.MEMBER, house.roleFor("member-3"))
        assertTrue(house.canEditHouse("owner-1"))
        assertTrue(house.canEditHouse("admin-2"))
        assertFalse(house.canEditHouse("member-3"))
    }

    @Test
    fun quickTargetRespectsExplicitPinAndMostDingedFallback() {
        val self = PeerConfig(peerId = "self", peerName = "Me")
        val counts = mapOf("p1" to 2, "p2" to 9)
        val candidates = listOf("self", "p1", "p2")

        // When never set (null), uses most-dinged person ("p2")
        val autoCfg = AppConfig(
            selfPeer = self,
            settings = UserSettings(pinnedQuickPeerId = null),
            peerDingCounts = counts
        )
        assertEquals("p2", JsonDataStore.resolveQuickTargetPeerId(autoCfg, candidates))

        // When explicitly pinned ("p1"), honors "p1" even though "p2" was dinged more
        val pinnedCfg = autoCfg.copy(settings = UserSettings(pinnedQuickPeerId = "p1"))
        assertEquals("p1", JsonDataStore.resolveQuickTargetPeerId(pinnedCfg, candidates))
    }

    @Test
    fun friendlyOfflineErrorMasksRawIpAndPorts() {
        val raw = ConnectException("failed to connect to /192.168.1.105 (port 8080) from /192.168.1.2")
        val friendly = PeerClient.friendlyError(raw, "Bedroom Phone")
        assertEquals("Bedroom Phone is offline", friendly)
        assertFalse(friendly.contains("192.168"))
    }
}
