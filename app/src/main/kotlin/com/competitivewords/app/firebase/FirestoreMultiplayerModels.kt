package com.competitivewords.app.firebase

import androidx.annotation.Keep
import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.protocol.PeerMessage
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import org.json.JSONArray
import org.json.JSONObject

object RoomStatus {
    const val WAITING = "WAITING"
    const val IN_PROGRESS = "IN_PROGRESS"
    const val FINISHED = "FINISHED"
}

object RoomMessageType {
    const val REACTION = "reaction"
}

enum class QuickReactionId {
    NICE_PLAY,
    GOOD_GAME,
    THINKING,
    WHOA,
    WELL_PLAYED;

    companion object {
        fun fromWire(raw: String?): QuickReactionId? =
            entries.firstOrNull { it.name == raw }
    }
}

data class RoomReactionEvent(
    val id: String,
    val roomId: String,
    val senderUid: String,
    val senderName: String,
    val reactionId: QuickReactionId,
    val createdEpochMs: Long
)

@Keep
@IgnoreExtraProperties
data class UserProfileDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val displayName: String = "",
    val peerId: String = "",
    val avatarColorHex: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserCloudBackupDoc(
    @DocumentId val id: String = "",
    val uid: String = "",
    val schemaVersion: Int = 1,
    val payloadJson: String = "",
    val summaryLabel: String = "",
    val matchesPlayed: Int = 0,
    val wins: Int = 0,
    val customRulesetCount: Int = 0,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomMemberEntry(
    val uid: String = "",
    val peerId: String = "",
    val displayName: String = "",
    val ready: Boolean = true
) {
    fun toMap(): Map<String, Any> = mapOf(
        "uid" to uid,
        "peerId" to peerId,
        "displayName" to displayName,
        "ready" to ready
    )

    companion object {
        fun fromMap(map: Map<*, *>): RoomMemberEntry = RoomMemberEntry(
            uid = (map["uid"] as? String).orEmpty(),
            peerId = (map["peerId"] as? String).orEmpty(),
            displayName = (map["displayName"] as? String).orEmpty(),
            ready = (map["ready"] as? Boolean) ?: true
        )
    }
}

@Keep
@IgnoreExtraProperties
data class MultiplayerRoomDoc(
    @DocumentId val id: String = "",
    val roomCode: String = "",
    val hostUid: String = "",
    val hostName: String = "",
    val status: String = RoomStatus.WAITING,
    val maxPlayers: Int = 4,
    val rulesetName: String = "",
    val boardWidth: Int = 15,
    val boardHeight: Int = 15,
    val languageCode: String = "en",
    val matchId: String = "",
    val memberUids: List<String> = emptyList(),
    val members: List<RoomMemberEntry> = emptyList(),
    val activeTurnUid: String = "",
    val activeTurnName: String = "",
    val turnNumber: Int = 0,
    val scoresSummary: String = "",
    val rematchCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomMatchSnapshotDoc(
    @DocumentId val id: String = "",
    val matchId: String = "",
    val turnNumber: Int = 0,
    val activeTurnUid: String = "",
    val activeTurnName: String = "",
    val status: String = "IN_PROGRESS",
    val scoresSummary: String = "",
    val snapshotJson: String = "",
    val memberUids: List<String> = emptyList(),
    val updatedByUid: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomMessageDoc(
    @DocumentId val id: String = "",
    val senderUid: String = "",
    val senderPeerId: String = "",
    val targetPeerId: String = "",
    val messageType: String = "",
    val clientSeq: Long = 0L,
    val memberUids: List<String> = emptyList(),
    val payload: Map<String, Any?> = emptyMap(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

/**
 * Converts PeerMessage envelopes directly to/from native Firestore Maps and Lists
 * while reusing WireCodec's full protocol coverage.
 */
object FirestoreWirePayloadCodec {

    fun encodeToPayload(msg: PeerMessage): Pair<String, Map<String, Any>> {
        val json = JSONObject(WireCodec.encode(msg).toString(Charsets.UTF_8))
        val messageType = json.getString("t")
        val nativeMap = jsonObjectToMap(json)
        return messageType to nativeMap
    }

    private const val MAX_DEPTH = 16
    private const val MAX_NODES = 4096

    fun decodeFromPayload(payload: Map<String, Any?>): PeerMessage {
        val nodeCounter = IntArray(1)
        val json = mapToJsonObject(payload, depth = 0, nodeCounter = nodeCounter)
        return WireCodec.decode(json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            if (value == null || value === JSONObject.NULL) continue
            out[key] = convertJsonValue(value)
        }
        return out
    }

    private fun convertJsonValue(value: Any): Any = when (value) {
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> buildList(value.length()) {
            for (i in 0 until value.length()) {
                val elem = value.opt(i)
                if (elem != null && elem !== JSONObject.NULL) {
                    add(convertJsonValue(elem))
                }
            }
        }
        is Int -> value.toLong()
        is Long -> value
        is Double -> value
        is Float -> value.toDouble()
        is Boolean -> value
        else -> value.toString()
    }

    private fun mapToJsonObject(map: Map<*, *>, depth: Int, nodeCounter: IntArray): JSONObject {
        require(depth <= MAX_DEPTH) { "Firestore payload exceeds maximum nesting depth" }
        val obj = JSONObject()
        for ((k, v) in map) {
            if (k !is String || v == null) continue
            nodeCounter[0]++
            require(nodeCounter[0] <= MAX_NODES) { "Firestore payload exceeds maximum element count" }
            obj.put(k, convertNativeValue(v, depth + 1, nodeCounter))
        }
        return obj
    }

    private fun convertNativeValue(value: Any, depth: Int, nodeCounter: IntArray): Any {
        require(depth <= MAX_DEPTH) { "Firestore payload exceeds maximum nesting depth" }
        return when (value) {
            is Map<*, *> -> mapToJsonObject(value, depth, nodeCounter)
            is List<*> -> JSONArray().apply {
                for (item in value) {
                    if (item != null) {
                        nodeCounter[0]++
                        require(nodeCounter[0] <= MAX_NODES) { "Firestore payload exceeds maximum element count" }
                        put(convertNativeValue(item, depth + 1, nodeCounter))
                    }
                }
            }
            is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else value
            is Number -> value
            is Boolean -> value
            else -> value.toString()
        }
    }
}

object FirestorePayloadBuilders {

    const val MAX_BACKUP_JSON_CHARS = 340_000
    const val MAX_SNAPSHOT_JSON_CHARS = 290_000
    /** Upper bound for room and snapshot `turnNumber`, which stores mode-specific sync revisions (see firestore.rules). */
    const val MAX_TURN_REVISION = 100_000_000

    fun buildUserCreateMap(
        uid: String,
        displayName: String,
        peerId: String,
        avatarColorHex: Long
    ): Map<String, Any> = mapOf<String, Any?>(
        "uid" to uid,
        "displayName" to displayName.trim().take(40).ifBlank { "Player" },
        "peerId" to peerId.take(128),
        "avatarColorHex" to avatarColorHex,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun buildUserUpdateMap(
        displayName: String,
        peerId: String,
        avatarColorHex: Long
    ): Map<String, Any> = mapOf<String, Any?>(
        "displayName" to displayName.trim().take(40).ifBlank { "Player" },
        "peerId" to peerId.take(128),
        "avatarColorHex" to avatarColorHex,
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun buildUserBackupMap(
        uid: String,
        payloadJson: String,
        summaryLabel: String,
        matchesPlayed: Int,
        wins: Int,
        customRulesetCount: Int
    ): Map<String, Any> = mapOf<String, Any?>(
        "uid" to uid,
        "schemaVersion" to 1,
        "payloadJson" to payloadJson.take(MAX_BACKUP_JSON_CHARS),
        "summaryLabel" to summaryLabel.trim().take(160),
        "matchesPlayed" to matchesPlayed.coerceIn(0, 1_000_000),
        "wins" to wins.coerceIn(0, 1_000_000),
        "customRulesetCount" to customRulesetCount.coerceIn(0, 500),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun buildTurnAlertDeviceMap(): Map<String, Any> = mapOf(
        "platform" to "android",
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun buildRoomCreateMap(
        roomCode: String,
        hostUid: String,
        hostName: String,
        hostPeerId: String,
        maxPlayers: Int,
        rulesetName: String,
        boardWidth: Int,
        boardHeight: Int,
        languageCode: String
    ): Map<String, Any> {
        val cleanHostName = hostName.trim().take(40).ifBlank { "Host" }
        val hostMember = RoomMemberEntry(
            uid = hostUid,
            peerId = hostPeerId.take(128),
            displayName = cleanHostName,
            ready = true
        )
        return mapOf<String, Any?>(
            "roomCode" to roomCode.uppercase(),
            "hostUid" to hostUid,
            "hostName" to cleanHostName,
            "status" to RoomStatus.WAITING,
            "maxPlayers" to maxPlayers.coerceIn(2, 4),
            "rulesetName" to rulesetName.trim().take(80).ifBlank { "Standard" },
            "boardWidth" to boardWidth.coerceIn(4, 100),
            "boardHeight" to boardHeight.coerceIn(4, 100),
            "languageCode" to languageCode.trim().take(20).ifBlank { "en" },
            "matchId" to "",
            "memberUids" to listOf(hostUid),
            "members" to listOf(hostMember.toMap()),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }.mapValues { it.value!! }
    }

    fun buildRoomSnapshotMap(
        matchId: String,
        turnNumber: Int,
        activeTurnUid: String,
        activeTurnName: String,
        status: String,
        scoresSummary: String,
        snapshotJson: String,
        memberUids: List<String>,
        updatedByUid: String
    ): Map<String, Any> {
        val safeStatus = when (status) {
            "IN_PROGRESS", "PAUSED_DISCONNECTED", "FINISHED" -> status
            else -> "IN_PROGRESS"
        }
        return mapOf<String, Any?>(
            "matchId" to matchId.take(80),
            "turnNumber" to turnNumber.coerceIn(0, FirestorePayloadBuilders.MAX_TURN_REVISION),
            "activeTurnUid" to activeTurnUid.take(128),
            "activeTurnName" to activeTurnName.trim().take(40),
            "status" to safeStatus,
            "scoresSummary" to scoresSummary.trim().take(200),
            "snapshotJson" to snapshotJson.take(MAX_SNAPSHOT_JSON_CHARS),
            "memberUids" to memberUids.distinct().take(4),
            "updatedByUid" to updatedByUid.take(128),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }.mapValues { it.value!! }
    }

    fun buildRoomMessageCreateMap(
        senderUid: String,
        senderPeerId: String,
        targetPeerId: String,
        messageType: String,
        clientSeq: Long,
        memberUids: List<String>,
        payload: Map<String, Any>
    ): Map<String, Any> = mapOf<String, Any?>(
        "senderUid" to senderUid,
        "senderPeerId" to senderPeerId.take(128),
        "targetPeerId" to targetPeerId.take(128),
        "messageType" to messageType,
        "clientSeq" to clientSeq.coerceAtLeast(1L),
        "memberUids" to memberUids.distinct().take(4),
        "payload" to payload,
        "createdAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }
}
