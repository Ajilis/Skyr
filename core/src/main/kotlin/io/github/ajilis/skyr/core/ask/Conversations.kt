package io.github.ajilis.skyr.core.ask

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** a part of a meeting an answer was given, numbered as the answer cites it ([n]) */
@Serializable
data class Source(
    val n: Int,
    val meetingId: String,
    val title: String,
    val startedAt: Long,
    /** where in the meeting, for a piece of transcript; null for its notes */
    val atMs: Long? = null,
    val excerpt: String,
)

@Serializable
data class AskTurn(
    val question: String,
    val answer: String = "",
    /** the parts of meetings the answer cites (across meetings only) */
    val sources: List<Source> = emptyList(),
    /** stopped before the end: the answer may be cut, and isn't carried into the next question */
    val stopped: Boolean = false,
    val askedAt: Long,
    val tookMs: Long? = null,
    val model: String? = null,
)

/** a chat with Ask: about every meeting ([meetingId] null) or about one */
@Serializable
data class Conversation(
    val id: String,
    val title: String = "",
    val meetingId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val turns: List<AskTurn> = emptyList(),
)

/** a conversation is named after its first question, cut at a word */
const val CONVERSATION_TITLE_CHARS = 56

fun titleOf(question: String): String {
    val one = question.replace(Regex("\\s+"), " ").trim()
    return if (one.length <= CONVERSATION_TITLE_CHARS) one else one.take(CONVERSATION_TITLE_CHARS).replace(Regex("\\s+\\S*$"), "") + "…"
}

/** The chats with Ask, a JSON file each: `ask/<id>.json`. */
class Conversations(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val _version = MutableStateFlow(0L)
    /** bumps after every change */
    val version: StateFlow<Long> = _version.asStateFlow()

    init { root.mkdirs() }

    /** newest first */
    @Synchronized
    fun list(): List<Conversation> = (root.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { f -> runCatching { json.decodeFromString(Conversation.serializer(), f.readText()) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    /** the chats across meetings, newest first */
    fun library(): List<Conversation> = list().filter { it.meetingId == null }

    /** the latest chat about this meeting */
    fun forMeeting(meetingId: String): Conversation? = list().firstOrNull { it.meetingId == meetingId }

    @Synchronized
    fun get(id: String): Conversation? = file(id).takeIf { it.exists() }?.let { f ->
        runCatching { json.decodeFromString(Conversation.serializer(), f.readText()) }.getOrNull()
    }

    @Synchronized
    fun create(meetingId: String? = null): Conversation {
        val t = now()
        return Conversation(UUID.randomUUID().toString(), meetingId = meetingId, createdAt = t, updatedAt = t).also(::save)
    }

    @Synchronized
    fun save(c: Conversation) {
        val f = file(c.id)
        val tmp = File(root, ".${f.name}.tmp")
        tmp.writeText(json.encodeToString(Conversation.serializer(), c))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        _version.value++
    }

    @Synchronized
    fun delete(id: String) { file(id).delete(); _version.value++ }

    /** chats were added from outside (a backup restored): screens read them again */
    fun reload() { _version.value++ }

    /** a meeting deleted for good: its chats go too */
    fun deleteForMeeting(meetingId: String) = list().filter { it.meetingId == meetingId }.forEach { delete(it.id) }

    private fun file(id: String): File {
        require(ID.matches(id)) { "not a conversation id: $id" }
        return File(root, "$id.json")
    }

    private companion object {
        val ID = Regex("[0-9a-f-]{36}")
    }
}
