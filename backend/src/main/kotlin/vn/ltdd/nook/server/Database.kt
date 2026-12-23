package vn.ltdd.nook.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/** Exposed table definitions. The schema itself is owned by the Flyway migrations in `db/migration`. */
object Users : Table("users") {
    val id = javaUUID("id")
    val name = varchar("name", 80)
    val phone = varchar("phone", 16)
    val username = varchar("username", 20)
    val passwordHash = varchar("password_hash", 100)
    val bio = varchar("bio", 160)
    val avatarUrl = text("avatar_url").nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

/** Friends. A friendship has one row in each direction, so each side keeps its own [knowsPhone]. */
object Contacts : Table("contacts") {
    val ownerId = javaUUID("owner_id")
    val contactId = javaUUID("contact_id")
    val knowsPhone = bool("knows_phone")
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(ownerId, contactId)
}

object FriendRequests : Table("friend_requests") {
    val fromId = javaUUID("from_id")
    val toId = javaUUID("to_id")
    val knowsPhone = bool("knows_phone")
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(fromId, toId)
}

object Conversations : Table("conversations") {
    val id = javaUUID("id")
    val isGroup = bool("is_group")
    val title = varchar("title", 48)
    val directKey = varchar("direct_key", 80).nullable()
    val createdBy = javaUUID("created_by")
    val ownerId = javaUUID("owner_id").nullable()
    val avatarUrl = text("avatar_url").nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object ConversationMembers : Table("conversation_members") {
    val conversationId = javaUUID("conversation_id")
    val userId = javaUUID("user_id")
    val pinned = bool("pinned")
    val joinedAt = long("joined_at")
    override val primaryKey = PrimaryKey(conversationId, userId)
}

object Messages : Table("messages") {
    val id = long("id").autoIncrement()
    val clientId = varchar("client_id", 64)
    val conversationId = javaUUID("conversation_id")
    val senderId = javaUUID("sender_id")
    val sentAt = long("sent_at")
    val type = varchar("type", 8)
    val text = text("text").nullable()
    val attachmentUrl = text("attachment_url").nullable()
    val fileName = varchar("file_name", 255).nullable()
    val sizeBytes = long("size_bytes").nullable()
    val width = integer("width").nullable()
    val height = integer("height").nullable()
    val seconds = integer("seconds").nullable()
    val editedAt = long("edited_at").nullable()
    val recalledAt = long("recalled_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

/** Messages a user deleted for themselves only. */
object HiddenMessages : Table("hidden_messages") {
    val userId = javaUUID("user_id")
    val messageId = long("message_id")
    override val primaryKey = PrimaryKey(userId, messageId)
}

object MessageReads : Table("message_reads") {
    val conversationId = javaUUID("conversation_id")
    val userId = javaUUID("user_id")
    val upToMessageId = long("up_to_message_id")
    val readAt = long("read_at")
    override val primaryKey = PrimaryKey(conversationId, userId)
}

object CallLogs : Table("call_logs") {
    val id = varchar("id", 64)
    val conversationId = javaUUID("conversation_id")
    val callerId = javaUUID("caller_id")
    val video = bool("video")
    val startedAt = long("started_at")
    val answeredAt = long("answered_at").nullable()
    val endedAt = long("ended_at").nullable()
    val endReason = varchar("end_reason", 16).nullable()
    override val primaryKey = PrimaryKey(id)
}

/** Members who joined or declined a group call. One-to-one calls have no rows. */
object CallParticipants : Table("call_participants") {
    val callId = varchar("call_id", 64)
    val userId = javaUUID("user_id")
    val declined = bool("declined")
    val joinedAt = long("joined_at").nullable()
    val leftAt = long("left_at").nullable()
    override val primaryKey = PrimaryKey(callId, userId)
}

/** Owns the connection pool. Every query runs through [query] on the IO dispatcher. */
class Db(config: DatabaseConfig) : AutoCloseable {
    private val dataSource = HikariDataSource(
        HikariConfig().apply {
            jdbcUrl = config.jdbcUrl
            username = config.user
            password = config.password
            maximumPoolSize = 8
        },
    )

    private val database: Database

    init {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
        database = Database.connect(dataSource)
    }

    suspend fun <T> query(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) {
        transaction(database) { block() }
    }

    override fun close() = dataSource.close()
}
