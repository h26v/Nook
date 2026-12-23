package vn.ltdd.nook.server

import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.LikePattern
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

/**
 * All database work for users, friends, conversations, messages and calls.
 * Routes and the WebSocket hub call this; it never touches HTTP types.
 *
 * @param isOnline presence lookup supplied by the WebSocket hub.
 */
class ChatService(
    private val db: Db,
    private val isOnline: (UUID) -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
) {

    // ---------------------------------------------------------------- users and auth

    /** @param username chosen by the user; blank or null (older apps) means one is made from the name. */
    suspend fun signUp(name: String, phone: String, password: String, username: String? = null): UserDto {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: throw ApiException(400, "invalid_phone")
        val cleanName = name.trim()
        if (cleanName.isEmpty() || cleanName.length > 80) throw ApiException(400, "invalid_name")
        if (password.length < 6) throw ApiException(400, "weak_password")
        val chosen = username?.takeIf(String::isNotBlank)?.let { Usernames.normalize(it) ?: throw ApiException(400, "invalid_username") }
        val hash = Passwords.hash(password)
        return uniqueUser {
            if (Users.selectAll().where { Users.phone eq e164 }.any()) throw ApiException(409, "phone_taken")
            val id = UUID.randomUUID()
            Users.insert {
                it[Users.id] = id
                it[Users.name] = cleanName
                it[Users.phone] = e164
                it[Users.username] = if (chosen == null) freeUsername(cleanName) else requireFree(chosen, id)
                it[Users.passwordHash] = hash
                it[Users.bio] = ""
                it[Users.createdAt] = now()
            }
            userById(id)!!
        }
    }

    suspend fun signIn(phone: String, password: String): UserDto {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: throw ApiException(400, "invalid_phone")
        val row = db.query { Users.selectAll().where { Users.phone eq e164 }.singleOrNull() }
        if (row == null || !Passwords.verify(password, row[Users.passwordHash])) throw ApiException(401, "wrong_credentials")
        return row.toUser()
    }

    suspend fun user(id: UUID): UserDto = db.query { userById(id) } ?: throw ApiException(404, "not_found")

    suspend fun updateProfile(id: UUID, name: String?, bio: String?, username: String? = null): UserDto = uniqueUser {
        val cleanName = name?.trim()
        if (cleanName != null && (cleanName.isEmpty() || cleanName.length > 80)) throw ApiException(400, "invalid_name")
        val cleanBio = bio?.trim()?.take(160)
        val cleanUsername = username?.let { requireFree(Usernames.normalize(it) ?: throw ApiException(400, "invalid_username"), id) }
        Users.update({ Users.id eq id }) { row ->
            cleanName?.let { row[Users.name] = it }
            cleanBio?.let { row[Users.bio] = it }
            cleanUsername?.let { row[Users.username] = it }
        }
        userById(id) ?: throw ApiException(404, "not_found")
    }

    /**
     * Replaces the password after checking the current one. The wrong current password is a 400, not a 401,
     * so the app does not mistake it for an expired session and sign the user out.
     */
    suspend fun changePassword(id: UUID, current: String, new: String) {
        if (new.length < 6) throw ApiException(400, "weak_password")
        val hash = db.query { Users.select(Users.passwordHash).where { Users.id eq id }.singleOrNull()?.get(Users.passwordHash) }
            ?: throw ApiException(404, "not_found")
        if (!Passwords.verify(current, hash)) throw ApiException(400, "wrong_password")
        val newHash = Passwords.hash(new)
        db.query { Users.update({ Users.id eq id }) { it[passwordHash] = newHash } }
    }

    suspend fun lookup(phone: String): UserDto {
        val e164 = PhoneNumbers.normalizeVn(phone) ?: throw ApiException(400, "invalid_phone")
        return db.query { Users.selectAll().where { Users.phone eq e164 }.singleOrNull()?.toUser() } ?: throw ApiException(404, "not_found")
    }

    /** Does not reveal the phone number, unless [asker] already knows it. */
    suspend fun lookupUsername(username: String, asker: UUID): UserDto {
        val clean = Usernames.normalize(username) ?: throw ApiException(400, "invalid_username")
        return db.query { Users.selectAll().where { Users.username eq clean }.singleOrNull()?.toUser(knownPhones(asker)) } ?: throw ApiException(404, "not_found")
    }

    /**
     * Suggestions while [asker] types: usernames that contain [query], the ones that start with it first.
     * Like [lookupUsername] it does not reveal phone numbers. Too little to go on finds nobody.
     */
    suspend fun searchUsernames(query: String, asker: UUID): List<UserDto> {
        val term = Usernames.searchTerm(query) ?: return emptyList()
        return db.query {
            // "_" is allowed in usernames but means "any character" in LIKE.
            val literal = LikePattern.ofLiteral(term)
            val any = LikePattern("%", literal.escapeChar)
            Users.selectAll().where { (Users.username like any + literal + any) and (Users.id neq asker) }
                .orderBy((Users.username like literal + any) to SortOrder.DESC, Users.username to SortOrder.ASC)
                .limit(MAX_SUGGESTIONS)
                .map { it.toUser(knownPhones(asker)) }
        }
    }

    suspend fun contacts(owner: UUID): List<UserDto> = db.query {
        val ids = Contacts.select(Contacts.contactId).where { Contacts.ownerId eq owner }.map { it[Contacts.contactId] }
        if (ids.isEmpty()) emptyList() else Users.selectAll().where { Users.id inList ids }.orderBy(Users.name).map { it.toUser(knownPhones(owner)) }
    }

    /** Requests waiting for an answer, sent by [me] or to them, newest first. */
    suspend fun friendRequests(me: UUID): List<FriendDto> = db.query {
        FriendRequests.selectAll().where { (FriendRequests.fromId eq me) or (FriendRequests.toId eq me) }
            .orderBy(FriendRequests.createdAt, SortOrder.DESC)
            .map { if (it[FriendRequests.fromId] == me) it[FriendRequests.toId] else it[FriendRequests.fromId] }
            .map { friendInternal(me, it) }
    }

    /** What [other] is to [me] right now. */
    suspend fun friend(me: UUID, other: UUID): FriendDto = db.query { friendInternal(me, other) }

    /**
     * Asks [other] to be friends. When they had already asked [me], this is a yes. Asking again changes nothing.
     * @param phone the number [me] found this person by, if any; it stays visible to them.
     */
    suspend fun requestFriend(me: UUID, other: UUID, phone: String? = null): FriendDto = db.query {
        if (me == other) throw ApiException(400, "cannot_add_self")
        val person = userById(other) ?: throw ApiException(404, "not_found")
        lockPair(me, other)
        val knowsPhone = phone != null && phone == person.phone
        when {
            areFriends(me, other) -> if (knowsPhone) rememberPhone(me, other)
            requestExists(other, me) -> {
                befriend(me, other)
                if (knowsPhone) rememberPhone(me, other)
            }
            else -> {
                FriendRequests.insertIgnore {
                    it[fromId] = me
                    it[toId] = other
                    it[FriendRequests.knowsPhone] = knowsPhone
                    it[createdAt] = now()
                }
                if (knowsPhone) FriendRequests.update({ (FriendRequests.fromId eq me) and (FriendRequests.toId eq other) }) { it[FriendRequests.knowsPhone] = true }
            }
        }
        friendInternal(me, other)
    }

    /** Says yes to the request [other] sent. Fails when they took it back, so nobody is asked by accident. */
    suspend fun acceptFriend(me: UUID, other: UUID): FriendDto = db.query {
        lockPair(me, other)
        if (!areFriends(me, other)) {
            if (!requestExists(other, me)) throw ApiException(404, "request_not_found")
            befriend(me, other)
        }
        friendInternal(me, other)
    }

    /** Declines the request [other] sent, or takes back the one [me] sent. @return false when there was none. */
    suspend fun removeFriendRequest(me: UUID, other: UUID): Boolean = db.query { deleteRequests(me, other) > 0 }

    /** Ends a friendship for both. Their chat stays. @return false when they were not friends. */
    suspend fun removeFriend(me: UUID, other: UUID): Boolean = db.query {
        Contacts.deleteWhere {
            ((Contacts.ownerId eq me) and (Contacts.contactId eq other)) or ((Contacts.ownerId eq other) and (Contacts.contactId eq me))
        } > 0
    }

    /** Users that [userId] shares or shared a conversation with, so the app can show names and avatars of group members. */
    suspend fun knownUsers(userId: UUID): List<UserDto> = db.query {
        val convIds = memberConversationIds(userId)
        val memberIds = if (convIds.isEmpty()) emptyList() else
            ConversationMembers.select(ConversationMembers.userId).where { ConversationMembers.conversationId inList convIds }.map { it[ConversationMembers.userId] }
        // People who left a group still have messages in it.
        val senderIds = if (convIds.isEmpty()) emptyList() else
            Messages.select(Messages.senderId).withDistinct().where { Messages.conversationId inList convIds }.map { it[Messages.senderId] }
        val contactIds = Contacts.select(Contacts.contactId).where { Contacts.ownerId eq userId }.map { it[Contacts.contactId] }
        val all = (memberIds + senderIds + contactIds + userId).distinct()
        Users.selectAll().where { Users.id inList all }.map { it.toUser(knownPhones(userId)) }
    }

    // ---------------------------------------------------------------- conversations

    suspend fun conversations(userId: UUID): List<ConversationDto> = db.query {
        memberConversationIds(userId).map { conversationFor(it, userId) }
            .sortedByDescending { it.lastMessage?.sentAt ?: it.createdAt }
    }

    suspend fun conversation(id: UUID, userId: UUID): ConversationDto = db.query {
        requireMember(id, userId)
        conversationFor(id, userId)
    }

    /** Idempotent: returns the existing direct chat between the two users, or creates it. Only friends can start one. */
    suspend fun openDirect(me: UUID, other: UUID, phone: String? = null): ConversationDto = db.query {
        if (me == other) throw ApiException(400, "cannot_chat_with_self")
        val person = userById(other) ?: throw ApiException(404, "not_found")
        val key = listOf(me.toString(), other.toString()).sorted().joinToString(":")
        val existing = Conversations.select(Conversations.id).where { Conversations.directKey eq key }.singleOrNull()?.get(Conversations.id)
        if (existing == null) requireFriends(me, listOf(other))
        val id = existing ?: UUID.randomUUID().also { id ->
            Conversations.insert {
                it[Conversations.id] = id
                it[isGroup] = false
                it[title] = ""
                it[directKey] = key
                it[createdBy] = me
                it[createdAt] = now()
            }
            addMembers(id, listOf(me, other))
        }
        if (phone != null && phone == person.phone) rememberPhone(me, other)
        conversationFor(id, me)
    }

    suspend fun createGroup(me: UUID, title: String, memberIds: List<UUID>): ConversationDto = db.query {
        val cleanTitle = validTitle(title)
        val others = memberIds.distinct().filter { it != me }
        if (others.size < 2) throw ApiException(400, "too_few_members")
        val found = Users.select(Users.id).where { Users.id inList others }.count()
        if (found != others.size.toLong()) throw ApiException(404, "member_not_found")
        requireFriends(me, others)
        val id = UUID.randomUUID()
        Conversations.insert {
            it[Conversations.id] = id
            it[isGroup] = true
            it[Conversations.title] = cleanTitle
            it[directKey] = null
            it[createdBy] = me
            it[ownerId] = me
            it[createdAt] = now()
        }
        addMembers(id, listOf(me) + others)
        conversationFor(id, me)
    }

    /**
     * Any member may add their own friends. They see the whole history, but only messages from now on count as unread.
     * @return whether anyone new was added; people who are already in the group are skipped.
     */
    suspend fun addMembers(conversationId: UUID, me: UUID, memberIds: List<UUID>): Boolean = db.query {
        requireGroupMember(conversationId, me)
        val added = memberIds.distinct() - membersOf(conversationId).toSet()
        if (added.isEmpty()) return@query false
        val found = Users.select(Users.id).where { Users.id inList added }.count()
        if (found != added.size.toLong()) throw ApiException(404, "member_not_found")
        requireFriends(me, added)
        addMembers(conversationId, added)
        true
    }

    /** Any member may rename a group or change its photo. Null leaves a field alone, an empty [avatarUrl] removes the photo. */
    suspend fun updateGroup(conversationId: UUID, me: UUID, title: String?, avatarUrl: String?): ConversationDto = db.query {
        requireGroupMember(conversationId, me)
        val cleanTitle = title?.let(::validTitle)
        if (avatarUrl != null && avatarUrl.length > 2048) throw ApiException(400, "invalid_photo")
        if (cleanTitle != null || avatarUrl != null) {
            Conversations.update({ Conversations.id eq conversationId }) {
                if (cleanTitle != null) it[Conversations.title] = cleanTitle
                if (avatarUrl != null) it[Conversations.avatarUrl] = avatarUrl.ifBlank { null }
            }
        }
        conversationFor(conversationId, me)
    }

    /**
     * Someone leaves a group ([member] == [me]) or its owner removes them. When the owner leaves, the member who
     * has been there longest takes over.
     * @return false when [member] was not in the group (any more).
     */
    suspend fun removeMember(conversationId: UUID, me: UUID, member: UUID): Boolean = db.query {
        // One change at a time, so two people leaving together cannot hand the group to someone who is gone.
        val group = Conversations.selectAll().where { Conversations.id eq conversationId }.forUpdate().singleOrNull()
        requireGroupMember(conversationId, me)
        val owner = group?.get(Conversations.ownerId)
        if (member != me && owner != me) throw ApiException(403, "not_owner")
        val removed = ConversationMembers.deleteWhere {
            (ConversationMembers.conversationId eq conversationId) and (ConversationMembers.userId eq member)
        }
        if (removed == 0) return@query false
        if (member == owner) {
            Conversations.update({ Conversations.id eq conversationId }) { it[ownerId] = membersOf(conversationId).firstOrNull() }
        }
        true
    }

    suspend fun isGroup(conversationId: UUID): Boolean = db.query { isGroupInternal(conversationId) }

    suspend fun setPinned(conversationId: UUID, userId: UUID, pinned: Boolean) = db.query {
        requireMember(conversationId, userId)
        ConversationMembers.update({ (ConversationMembers.conversationId eq conversationId) and (ConversationMembers.userId eq userId) }) {
            it[ConversationMembers.pinned] = pinned
        }
    }

    suspend fun memberIds(conversationId: UUID): List<UUID> = db.query { membersOf(conversationId) }

    // ---------------------------------------------------------------- messages

    /** Paged history, newest last. [before] is an exclusive upper bound on `sentAt`. */
    suspend fun messages(conversationId: UUID, userId: UUID, before: Long?, limit: Int): List<MessageDto> = db.query {
        requireMember(conversationId, userId)
        val reads = readPointers(conversationId)
        Messages.selectAll()
            .where { visibleIn(conversationId, userId).let { if (before != null) it and (Messages.sentAt less before) else it } }
            .orderBy(Messages.id, SortOrder.DESC)
            .limit(limit.coerceIn(1, 200))
            .map { it.toMessage(reads) }
            .reversed()
    }

    /**
     * Stores a message. Sending the same [clientId] twice (a retry after a timeout) returns the first copy.
     * @return the message and whether it was newly created (only new messages are pushed to members).
     */
    suspend fun send(conversationId: UUID, senderId: UUID, clientId: String, body: MessageBodyDto): Pair<MessageDto, Boolean> = db.query {
        requireMember(conversationId, senderId)
        if (clientId.isBlank() || clientId.length > 64) throw ApiException(400, "invalid_client_id")
        validate(body)
        val reads = readPointers(conversationId)
        Messages.selectAll().where { (Messages.senderId eq senderId) and (Messages.clientId eq clientId) }.singleOrNull()?.let {
            return@query it.toMessage(reads) to false
        }
        val id = Messages.insert { row ->
            row[Messages.clientId] = clientId
            row[Messages.conversationId] = conversationId
            row[Messages.senderId] = senderId
            row[sentAt] = now()
            when (body) {
                is MessageBodyDto.Text -> {
                    row[type] = "text"
                    row[text] = body.text
                }
                is MessageBodyDto.Photo -> {
                    row[type] = "photo"
                    row[attachmentUrl] = body.url
                    row[width] = body.width
                    row[height] = body.height
                    row[text] = body.caption
                }
                is MessageBodyDto.File -> {
                    row[type] = "file"
                    row[attachmentUrl] = body.url
                    row[fileName] = body.fileName
                    row[sizeBytes] = body.sizeBytes
                }
                is MessageBodyDto.Voice -> {
                    row[type] = "voice"
                    row[attachmentUrl] = body.url
                    row[seconds] = body.seconds
                }
            }
        }[Messages.id]
        // The sender has obviously read their own message.
        markReadInternal(conversationId, senderId, id)
        Messages.selectAll().where { Messages.id eq id }.single().toMessage(readPointers(conversationId)) to true
    }

    /**
     * Moves the reader's pointer forward (never backward).
     * @return messages from other senders that just became "seen", so their senders can be told.
     */
    suspend fun markRead(conversationId: UUID, userId: UUID, upToMessageId: Long): List<MessageDto> = db.query {
        requireMember(conversationId, userId)
        val previous = MessageReads.select(MessageReads.upToMessageId)
            .where { (MessageReads.conversationId eq conversationId) and (MessageReads.userId eq userId) }
            .singleOrNull()?.get(MessageReads.upToMessageId) ?: 0L
        val latest = Messages.select(Messages.id).where { Messages.conversationId eq conversationId }
            .orderBy(Messages.id, SortOrder.DESC).limit(1).singleOrNull()?.get(Messages.id) ?: 0L
        val target = minOf(upToMessageId, latest)
        if (target <= previous) return@query emptyList()
        markReadInternal(conversationId, userId, target)
        val reads = readPointers(conversationId)
        Messages.selectAll()
            .where { (Messages.conversationId eq conversationId) and (Messages.id greater previous) and (Messages.id lessEq target) and (Messages.senderId neq userId) }
            .map { it.toMessage(reads) }
    }

    /** Only the sender can edit, and only text. */
    suspend fun editMessage(conversationId: UUID, me: UUID, messageId: Long, text: String): MessageDto = db.query {
        val message = ownMessage(conversationId, me, messageId)
        if (message[Messages.type] != "text") throw ApiException(400, "not_editable")
        val body = MessageBodyDto.Text(text.trim())
        validate(body)
        Messages.update({ (Messages.id eq messageId) and Messages.recalledAt.isNull() }) {
            it[Messages.text] = body.text
            it[editedAt] = now()
        }
        messageById(messageId)
    }

    /**
     * Takes a message back for everyone. The content is erased, not just marked.
     * @return the message as it looks now, and the URL of its attachment, which nothing refers to any more.
     */
    suspend fun recallMessage(conversationId: UUID, me: UUID, messageId: Long): Pair<MessageDto, String?> = db.query {
        val attachment = ownMessage(conversationId, me, messageId)[Messages.attachmentUrl]
        Messages.update({ Messages.id eq messageId }) {
            it[recalledAt] = now()
            it[editedAt] = null
            it[type] = "text"
            it[text] = null
            it[attachmentUrl] = null
            it[fileName] = null
            it[sizeBytes] = null
            it[width] = null
            it[height] = null
            it[seconds] = null
        }
        messageById(messageId) to attachment
    }

    /** Deletes a message for [me] only; everyone else still sees it. */
    suspend fun hideMessage(conversationId: UUID, me: UUID, messageId: Long) = db.query {
        requireMember(conversationId, me)
        messageIn(conversationId, messageId)
        HiddenMessages.insertIgnore {
            it[userId] = me
            it[HiddenMessages.messageId] = messageId
        }
    }

    private fun JdbcTransaction.messageIn(conversationId: UUID, messageId: Long): ResultRow =
        Messages.selectAll().where { (Messages.id eq messageId) and (Messages.conversationId eq conversationId) }.singleOrNull()
            ?: throw ApiException(404, "not_found")

    private fun JdbcTransaction.ownMessage(conversationId: UUID, me: UUID, messageId: Long): ResultRow {
        requireMember(conversationId, me)
        val message = messageIn(conversationId, messageId)
        if (message[Messages.senderId] != me) throw ApiException(403, "not_sender")
        if (message[Messages.recalledAt] != null) throw ApiException(409, "message_recalled")
        return message
    }

    private fun JdbcTransaction.messageById(id: Long): MessageDto {
        val row = Messages.selectAll().where { Messages.id eq id }.single()
        return row.toMessage(readPointers(row[Messages.conversationId]))
    }

    /** Messages of a conversation without the ones [userId] deleted for themselves. */
    private fun visibleIn(conversationId: UUID, userId: UUID): Op<Boolean> =
        (Messages.conversationId eq conversationId) and
            (Messages.id notInSubQuery HiddenMessages.select(HiddenMessages.messageId).where { HiddenMessages.userId eq userId })

    private fun validTitle(title: String): String =
        title.trim().also { if (it.isEmpty() || it.length > 48) throw ApiException(400, "invalid_title") }

    private fun validate(body: MessageBodyDto) {
        when (body) {
            is MessageBodyDto.Text -> if (body.text.isBlank() || body.text.length > 4000) throw ApiException(400, "invalid_text")
            is MessageBodyDto.Photo -> if (body.url.isBlank() || body.width <= 0 || body.height <= 0) throw ApiException(400, "invalid_photo")
            is MessageBodyDto.File -> if (body.url.isBlank() || body.fileName.isBlank() || body.sizeBytes < 0) throw ApiException(400, "invalid_file")
            is MessageBodyDto.Voice -> if (body.url.isBlank() || body.seconds < 0) throw ApiException(400, "invalid_voice")
        }
    }

    // ---------------------------------------------------------------- calls

    /** Records a call when the caller sends `call.offer`. */
    suspend fun startCall(callId: String, conversationId: UUID, callerId: UUID, video: Boolean) = db.query {
        requireMember(conversationId, callerId)
        CallLogs.insertIgnore {
            it[id] = callId
            it[CallLogs.conversationId] = conversationId
            it[CallLogs.callerId] = callerId
            it[CallLogs.video] = video
            it[startedAt] = now()
        }
    }

    suspend fun answerCall(callId: String) = db.query {
        CallLogs.update({ (CallLogs.id eq callId) and CallLogs.answeredAt.isNull() }) { it[answeredAt] = now() }
    }

    /** Only the first end counts; [reason] is what the app sent (hangup, declined, busy, ...). */
    suspend fun endCall(callId: String, reason: String? = null) = db.query {
        CallLogs.update({ (CallLogs.id eq callId) and CallLogs.endedAt.isNull() }) {
            it[endedAt] = now()
            it[endReason] = reason?.take(16)
        }
    }

    /**
     * Records a new group call.
     * @return false if [callId] cannot be used: it belongs to another conversation or that call is already over.
     */
    suspend fun startGroupCall(callId: String, conversationId: UUID, callerId: UUID, video: Boolean): Boolean {
        if (callId.isBlank() || callId.length > 64) return false
        startCall(callId, conversationId, callerId, video)
        return db.query {
            CallLogs.selectAll().where { CallLogs.id eq callId }.single().let { it[CallLogs.conversationId] == conversationId && it[CallLogs.endedAt] == null }
        }
    }

    suspend fun joinGroupCall(callId: String, userId: UUID) = db.query {
        val updated = CallParticipants.update({ participant(callId, userId) }) {
            it[declined] = false
            it[leftAt] = null
        }
        if (updated == 0) {
            CallParticipants.insertIgnore {
                it[CallParticipants.callId] = callId
                it[CallParticipants.userId] = userId
                it[declined] = false
            }
        }
        // Coming back after a dropped connection keeps the first join time.
        CallParticipants.update({ participant(callId, userId) and CallParticipants.joinedAt.isNull() }) { it[joinedAt] = now() }
    }

    suspend fun leaveGroupCall(callId: String, userId: UUID) = db.query {
        CallParticipants.update({ participant(callId, userId) }) { it[leftAt] = now() }
    }

    suspend fun declineGroupCall(callId: String, userId: UUID) = db.query {
        CallParticipants.insertIgnore {
            it[CallParticipants.callId] = callId
            it[CallParticipants.userId] = userId
            it[declined] = true
        }
    }

    private fun participant(callId: String, userId: UUID) = (CallParticipants.callId eq callId) and (CallParticipants.userId eq userId)

    /** Conversation and participants of a call, used to relay signaling to the right people. */
    suspend fun callConversation(callId: String): UUID? = db.query {
        CallLogs.select(CallLogs.conversationId).where { CallLogs.id eq callId }.singleOrNull()?.get(CallLogs.conversationId)
    }

    /** Call history as [userId] sees it. Calls from before they joined the conversation are left out. */
    suspend fun callLogs(userId: UUID): List<CallLogDto> = db.query {
        val rows = CallLogs.join(ConversationMembers, JoinType.INNER, CallLogs.conversationId, ConversationMembers.conversationId).selectAll()
            .where { (ConversationMembers.userId eq userId) and (CallLogs.startedAt greaterEq ConversationMembers.joinedAt) }
            .orderBy(CallLogs.startedAt, SortOrder.DESC)
            .limit(100)
            .toList()
        val participants = CallParticipants.selectAll().where { CallParticipants.callId inList rows.map { it[CallLogs.id] } }
            .groupBy { it[CallParticipants.callId] }
        rows.map { row ->
            val group = participants[row[CallLogs.id]]
            val mine = group?.firstOrNull { it[CallParticipants.userId] == userId }
            val answered = row[CallLogs.answeredAt]
            val direction = when {
                row[CallLogs.callerId] == userId -> "outgoing"
                group != null -> when {
                    mine?.get(CallParticipants.joinedAt) != null -> "incoming"
                    mine?.get(CallParticipants.declined) == true -> "declined"
                    else -> "missed"
                }
                answered != null -> "incoming"
                // The callee turned it down on purpose: not a missed call.
                row[CallLogs.endReason] == "declined" || row[CallLogs.endReason] == "busy" -> "declined"
                else -> "missed"
            }
            // In a group everyone has their own duration: from when they were no longer alone until they left.
            val from = if (group == null) answered else mine?.get(CallParticipants.joinedAt)?.let { j -> answered?.let { maxOf(it, j) } }
            val to = if (group == null) row[CallLogs.endedAt] else mine?.get(CallParticipants.leftAt)
            val duration = if (from != null && to != null) ((to - from) / 1000).toInt().coerceAtLeast(0) else 0
            CallLogDto(row[CallLogs.id], row[CallLogs.conversationId].toString(), direction, row[CallLogs.video], row[CallLogs.startedAt], duration, answered != null)
        }
    }

    // ---------------------------------------------------------------- helpers (inside a transaction)

    private fun JdbcTransaction.userById(id: UUID): UserDto? = Users.selectAll().where { Users.id eq id }.singleOrNull()?.toUser()

    /** @param phonesFor whose numbers may be included; null means the caller is allowed to see this one. */
    private fun ResultRow.toUser(phonesFor: Set<UUID>? = null) = UserDto(
        id = this[Users.id].toString(),
        name = this[Users.name],
        phone = if (phonesFor == null || this[Users.id] in phonesFor) this[Users.phone] else "",
        bio = this[Users.bio],
        avatarUrl = this[Users.avatarUrl],
        online = isOnline(this[Users.id]),
        username = this[Users.username],
    )

    /** Runs a write on `users`. The unique constraints settle two people claiming the same value at once. */
    private suspend fun uniqueUser(block: JdbcTransaction.() -> UserDto): UserDto = try {
        db.query(block)
    } catch (e: ExposedSQLException) {
        if (e.sqlState != UNIQUE_VIOLATION) throw e
        throw ApiException(409, if (e.message.orEmpty().contains("users_username_key")) "username_taken" else "phone_taken")
    }

    private fun JdbcTransaction.requireFree(username: String, owner: UUID): String {
        if (Users.selectAll().where { (Users.username eq username) and (Users.id neq owner) }.any()) throw ApiException(409, "username_taken")
        return username
    }

    /** A username made from [name], numbered when it is taken. */
    private fun JdbcTransaction.freeUsername(name: String): String {
        val base = Usernames.baseFor(name)
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base$it" }
            .first { candidate -> Users.selectAll().where { Users.username eq candidate }.empty() }
    }

    private fun JdbcTransaction.isGroupInternal(conversationId: UUID): Boolean =
        Conversations.select(Conversations.isGroup).where { Conversations.id eq conversationId }.singleOrNull()?.get(Conversations.isGroup) == true

    /** People whose phone number [userId] may see: their own, and friends (also ones still to answer) they found by number. */
    private fun JdbcTransaction.knownPhones(userId: UUID): Set<UUID> =
        Contacts.select(Contacts.contactId).where { (Contacts.ownerId eq userId) and (Contacts.knowsPhone eq true) }
            .map { it[Contacts.contactId] }.toSet() +
            FriendRequests.select(FriendRequests.toId).where { (FriendRequests.fromId eq userId) and (FriendRequests.knowsPhone eq true) }
                .map { it[FriendRequests.toId] } + userId

    private fun JdbcTransaction.friendInternal(me: UUID, other: UUID): FriendDto {
        val user = Users.selectAll().where { Users.id eq other }.singleOrNull()?.toUser(knownPhones(me)) ?: throw ApiException(404, "not_found")
        val since = Contacts.select(Contacts.createdAt).where { (Contacts.ownerId eq me) and (Contacts.contactId eq other) }.singleOrNull()
        if (since != null) return FriendDto(user, "friend", since[Contacts.createdAt])
        val request = FriendRequests.selectAll()
            .where { ((FriendRequests.fromId eq me) and (FriendRequests.toId eq other)) or ((FriendRequests.fromId eq other) and (FriendRequests.toId eq me)) }
            .firstOrNull() ?: return FriendDto(user, "none")
        return FriendDto(user, if (request[FriendRequests.fromId] == me) "outgoing" else "incoming", request[FriendRequests.createdAt])
    }

    /** Makes changes between two people wait for each other, so asking each other at the same moment ends in one friendship. */
    private fun JdbcTransaction.lockPair(a: UUID, b: UUID) {
        Users.select(Users.id).where { Users.id inList listOf(a, b) }.orderBy(Users.id).forUpdate().toList()
    }

    private fun JdbcTransaction.areFriends(a: UUID, b: UUID): Boolean =
        Contacts.selectAll().where { (Contacts.ownerId eq a) and (Contacts.contactId eq b) }.any()

    private fun JdbcTransaction.requestExists(from: UUID, to: UUID): Boolean =
        FriendRequests.selectAll().where { (FriendRequests.fromId eq from) and (FriendRequests.toId eq to) }.any()

    private fun JdbcTransaction.deleteRequests(a: UUID, b: UUID): Int = FriendRequests.deleteWhere {
        ((FriendRequests.fromId eq a) and (FriendRequests.toId eq b)) or ((FriendRequests.fromId eq b) and (FriendRequests.toId eq a))
    }

    private fun JdbcTransaction.befriend(a: UUID, b: UUID) {
        for ((owner, contact) in listOf(a to b, b to a)) {
            val typedNumber = FriendRequests.selectAll()
                .where { (FriendRequests.fromId eq owner) and (FriendRequests.toId eq contact) and (FriendRequests.knowsPhone eq true) }.any()
            Contacts.insertIgnore {
                it[ownerId] = owner
                it[contactId] = contact
                it[knowsPhone] = typedNumber
                it[createdAt] = now()
            }
        }
        deleteRequests(a, b)
    }

    private fun JdbcTransaction.rememberPhone(owner: UUID, contact: UUID) {
        Contacts.update({ (Contacts.ownerId eq owner) and (Contacts.contactId eq contact) }) { it[knowsPhone] = true }
    }

    /** Nobody is pulled into a chat or a group by someone they did not accept. */
    private fun JdbcTransaction.requireFriends(me: UUID, others: List<UUID>) {
        val friends = Contacts.select(Contacts.contactId).where { (Contacts.ownerId eq me) and (Contacts.contactId inList others) }.count()
        if (friends != others.size.toLong()) throw ApiException(403, "not_friends")
    }

    private fun JdbcTransaction.addMembers(conversationId: UUID, ids: List<UUID>) {
        ids.forEach { uid ->
            ConversationMembers.insertIgnore {
                it[ConversationMembers.conversationId] = conversationId
                it[userId] = uid
                it[pinned] = false
                it[joinedAt] = now()
            }
        }
    }

    private fun JdbcTransaction.memberConversationIds(userId: UUID): List<UUID> =
        ConversationMembers.select(ConversationMembers.conversationId).where { ConversationMembers.userId eq userId }.map { it[ConversationMembers.conversationId] }

    private fun JdbcTransaction.membersOf(conversationId: UUID): List<UUID> =
        ConversationMembers.select(ConversationMembers.userId)
            .where { ConversationMembers.conversationId eq conversationId }
            .orderBy(ConversationMembers.joinedAt)
            .map { it[ConversationMembers.userId] }

    private fun JdbcTransaction.requireMember(conversationId: UUID, userId: UUID) {
        val isMember = ConversationMembers.selectAll()
            .where { (ConversationMembers.conversationId eq conversationId) and (ConversationMembers.userId eq userId) }
            .any()
        // 404 rather than 403, so non-members cannot probe which conversation ids exist.
        if (!isMember) throw ApiException(404, "not_found")
    }

    private fun JdbcTransaction.requireGroupMember(conversationId: UUID, userId: UUID) {
        requireMember(conversationId, userId)
        if (!isGroupInternal(conversationId)) throw ApiException(400, "not_a_group")
    }

    private fun JdbcTransaction.readPointers(conversationId: UUID): Map<UUID, Long> =
        MessageReads.selectAll().where { MessageReads.conversationId eq conversationId }
            .associate { it[MessageReads.userId] to it[MessageReads.upToMessageId] }

    private fun JdbcTransaction.markReadInternal(conversationId: UUID, userId: UUID, upTo: Long) {
        MessageReads.upsert {
            it[MessageReads.conversationId] = conversationId
            it[MessageReads.userId] = userId
            it[upToMessageId] = upTo
            it[readAt] = now()
        }
    }

    private fun JdbcTransaction.conversationFor(id: UUID, userId: UUID): ConversationDto {
        val conv = Conversations.selectAll().where { Conversations.id eq id }.single()
        val members = membersOf(id)
        val membership = ConversationMembers.selectAll()
            .where { (ConversationMembers.conversationId eq id) and (ConversationMembers.userId eq userId) }
            .single()
        val reads = readPointers(id)
        val myPointer = reads[userId] ?: 0L
        val unread = Messages.selectAll()
            .where {
                visibleIn(id, userId) and (Messages.id greater myPointer) and (Messages.senderId neq userId) and
                    (Messages.sentAt greaterEq membership[ConversationMembers.joinedAt])
            }
            .count().toInt()
        val last = Messages.selectAll().where { visibleIn(id, userId) }
            .orderBy(Messages.id, SortOrder.DESC).limit(1).singleOrNull()?.toMessage(reads)
        return ConversationDto(
            id = id.toString(),
            isGroup = conv[Conversations.isGroup],
            title = conv[Conversations.title],
            memberIds = members.map(UUID::toString),
            pinned = membership[ConversationMembers.pinned],
            unread = unread,
            lastMessage = last,
            createdAt = conv[Conversations.createdAt],
            avatarUrl = conv[Conversations.avatarUrl],
            ownerId = conv[Conversations.ownerId]?.toString(),
        )
    }

    /** "seen" once any member other than the sender has read up to this message. */
    private fun ResultRow.toMessage(reads: Map<UUID, Long>): MessageDto {
        val id = this[Messages.id]
        val sender = this[Messages.senderId]
        val seen = reads.any { (reader, upTo) -> reader != sender && upTo >= id }
        val url = this[Messages.attachmentUrl].orEmpty()
        val body = when (this[Messages.type]) {
            "photo" -> MessageBodyDto.Photo(url, this[Messages.width] ?: 1, this[Messages.height] ?: 1, this[Messages.text].orEmpty())
            "file" -> MessageBodyDto.File(url, this[Messages.fileName].orEmpty(), this[Messages.sizeBytes] ?: 0)
            "voice" -> MessageBodyDto.Voice(url, this[Messages.seconds] ?: 0)
            else -> MessageBodyDto.Text(this[Messages.text].orEmpty())
        }
        return MessageDto(
            id = id.toString(),
            clientId = this[Messages.clientId],
            conversationId = this[Messages.conversationId].toString(),
            senderId = sender.toString(),
            sentAt = this[Messages.sentAt],
            status = if (seen) "seen" else "sent",
            body = body,
            editedAt = this[Messages.editedAt],
            recalled = this[Messages.recalledAt] != null,
        )
    }

    private companion object {
        /** PostgreSQL's SQLSTATE for a broken unique constraint. */
        const val UNIQUE_VIOLATION = "23505"
        const val MAX_SUGGESTIONS = 10
    }
}
