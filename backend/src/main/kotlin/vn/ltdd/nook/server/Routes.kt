package vn.ltdd.nook.server

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.http.content.LocalFileContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** REST endpoints from the API contract in docs/HANDOFF.md. */
fun Route.apiRoutes(config: AppConfig, service: ChatService, tokens: Tokens, realtime: Realtime, storage: FileStorage) {
    get("/health") { call.respond(mapOf("status" to "ok")) }

    // The app's built-in updater. Public, like the APK itself: there may be nobody signed in yet.
    val releases = Releases(config.releaseDir)
    get("/app/latest") {
        val release = withContext(Dispatchers.IO) { releases.latest() }
        if (release == null) call.respond(HttpStatusCode.NoContent) else call.respond(release.first)
    }
    get("/app/releases/{file}") {
        val apk = withContext(Dispatchers.IO) { releases.latest() }?.second?.takeIf { it.name == call.parameters["file"] }
            ?: throw ApiException(404, "not_found")
        call.respond(LocalFileContent(apk, ContentType("application", "vnd.android.package-archive")))
    }

    route("/auth") {
        post("/signup") {
            val req = call.receive<SignUpRequest>()
            val user = service.signUp(req.name, req.phone, req.password, req.username)
            call.respond(HttpStatusCode.Created, authResponse(tokens, user))
        }
        post("/signin") {
            val req = call.receive<SignInRequest>()
            call.respond(authResponse(tokens, service.signIn(req.phone, req.password)))
        }
        post("/refresh") {
            val req = call.receive<RefreshRequest>()
            val userId = tokens.verifyRefresh(req.refreshToken) ?: throw ApiException(401, "invalid_refresh_token")
            service.user(userId) // The account must still exist.
            val (access, refresh) = tokens.issue(userId)
            call.respond(TokenPair(access, refresh))
        }
    }

    authenticate("jwt") {
        get("/me") { call.respond(service.user(call.userId())) }
        patch("/me") {
            val req = call.receive<UpdateProfileRequest>()
            call.respond(service.updateProfile(call.userId(), req.name, req.bio, req.username))
        }
        post("/me/password") {
            val req = call.receive<ChangePasswordRequest>()
            service.changePassword(call.userId(), req.currentPassword, req.newPassword)
            call.respond(HttpStatusCode.NoContent)
        }

        get("/users/lookup") {
            val username = call.request.queryParameters["username"]
            if (username != null) {
                call.respond(service.lookupUsername(username, call.userId()))
            } else {
                val phone = call.request.queryParameters["phone"] ?: throw ApiException(400, "invalid_phone")
                call.respond(service.lookup(phone))
            }
        }
        get("/users/search") { call.respond(service.searchUsernames(call.request.queryParameters["q"].orEmpty(), call.userId())) }
        // Not in contract v0: everyone the user shares a conversation with, so group members have names.
        get("/users/known") { call.respond(service.knownUsers(call.userId())) }

        get("/contacts") { call.respond(service.contacts(call.userId())) }
        // Older apps "add a contact" here; it now asks them to be friends.
        post("/contacts") {
            val req = call.receive<FriendRequest>()
            service.requestFriend(call.userId(), req.userId.toUuid(), req.phone)
            realtime.friendChanged(call.userId(), req.userId.toUuid())
            call.respond(HttpStatusCode.NoContent)
        }
        delete("/contacts/{userId}") {
            if (service.removeFriend(call.userId(), call.otherUserId())) realtime.friendChanged(call.userId(), call.otherUserId())
            call.respond(HttpStatusCode.NoContent)
        }

        route("/friend-requests") {
            get { call.respond(service.friendRequests(call.userId())) }
            post {
                val req = call.receive<FriendRequest>()
                val friend = service.requestFriend(call.userId(), req.userId.toUuid(), req.phone)
                realtime.friendChanged(call.userId(), req.userId.toUuid())
                call.respond(friend)
            }
            post("/{userId}/accept") {
                val friend = service.acceptFriend(call.userId(), call.otherUserId())
                realtime.friendChanged(call.userId(), call.otherUserId())
                call.respond(friend)
            }
            // Declines a request from this person, or takes back the one sent to them.
            delete("/{userId}") {
                if (service.removeFriendRequest(call.userId(), call.otherUserId())) realtime.friendChanged(call.userId(), call.otherUserId())
                call.respond(HttpStatusCode.NoContent)
            }
        }

        route("/conversations") {
            get { call.respond(service.conversations(call.userId())) }
            post("/direct") {
                val req = call.receive<DirectRequest>()
                call.respond(service.openDirect(call.userId(), req.userId.toUuid(), req.phone))
            }
            post("/group") {
                val req = call.receive<GroupRequest>()
                val group = service.createGroup(call.userId(), req.title, req.memberIds.map { it.toUuid() })
                realtime.conversationUpdated(UUID.fromString(group.id))
                call.respond(group)
            }
            post("/{id}/members") {
                val req = call.receive<AddMembersRequest>()
                val added = service.addMembers(call.conversationId(), call.userId(), req.memberIds.map { it.toUuid() })
                if (added) realtime.conversationUpdated(call.conversationId())
                call.respond(service.conversation(call.conversationId(), call.userId()))
            }
            // Leaves the group when it is the caller's own id; otherwise only the owner may do it.
            delete("/{id}/members/{userId}") {
                val member = call.otherUserId()
                if (service.removeMember(call.conversationId(), call.userId(), member)) realtime.memberRemoved(call.conversationId(), member)
                call.respond(HttpStatusCode.NoContent)
            }
            patch("/{id}") {
                val req = call.receive<UpdateGroupRequest>()
                val updated = service.updateGroup(call.conversationId(), call.userId(), req.title, req.avatarUrl)
                realtime.conversationUpdated(call.conversationId())
                call.respond(updated)
            }
            get("/{id}") { call.respond(service.conversation(call.conversationId(), call.userId())) }
            get("/{id}/messages") {
                val before = call.request.queryParameters["before"]?.toLongOrNull()
                val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
                call.respond(service.messages(call.conversationId(), call.userId(), before, limit))
            }
            post("/{id}/messages") {
                val req = call.receive<SendMessageRequest>()
                val (message, created) = service.send(call.conversationId(), call.userId(), req.clientId, req.body)
                if (created) realtime.messageCreated(message)
                call.respond(message)
            }
            patch("/{id}/messages/{messageId}") {
                val req = call.receive<EditMessageRequest>()
                val message = service.editMessage(call.conversationId(), call.userId(), call.messageId(), req.text)
                realtime.messageChanged(message)
                call.respond(message)
            }
            // For everyone; only the sender may.
            post("/{id}/messages/{messageId}/recall") {
                val (message, attachment) = service.recallMessage(call.conversationId(), call.userId(), call.messageId())
                attachment?.let { storage.delete(call.userId(), it) }
                realtime.messageChanged(message)
                call.respond(message)
            }
            // For the caller only.
            delete("/{id}/messages/{messageId}") {
                service.hideMessage(call.conversationId(), call.userId(), call.messageId())
                realtime.messageHidden(call.conversationId(), call.messageId(), call.userId())
                call.respond(HttpStatusCode.NoContent)
            }
            post("/{id}/read") {
                val req = call.receive<ReadRequest>()
                val upTo = req.upToMessageId.toLongOrNull() ?: throw ApiException(400, "invalid_message_id")
                realtime.messagesSeen(service.markRead(call.conversationId(), call.userId(), upTo))
                call.respond(HttpStatusCode.NoContent)
            }
            // Not in contract v0: pinning is per member.
            post("/{id}/pin") {
                val req = call.receive<PinRequest>()
                service.setPinned(call.conversationId(), call.userId(), req.pinned)
                call.respond(HttpStatusCode.NoContent)
            }
        }

        post("/uploads") {
            val req = call.receive<UploadRequest>()
            if (req.sizeBytes <= 0 || req.sizeBytes > config.maxUploadBytes) throw ApiException(413, "file_too_large")
            if (req.fileName.isBlank()) throw ApiException(400, "invalid_file_name")
            val target = storage.createUpload(call.userId(), req.fileName, req.mimeType, config.publicBaseUrl ?: call.baseUrl())
            call.respond(UploadResponse(target.uploadUrl, target.fileUrl))
        }

        get("/calls") { call.respond(service.callLogs(call.userId())) }
        get("/calls/ice-servers") { call.respond(IceServers.forUser(config.stunUrls, config.turn, call.userId())) }
    }

    if (storage is LocalFileStorage) localFileRoutes(storage, config.maxUploadBytes)
}

/** Upload and download endpoints used when files are stored on the server's disk. */
private fun Route.localFileRoutes(storage: LocalFileStorage, maxBytes: Long) {
    put("/files/{key...}") {
        val key = call.objectKey()
        val expires = call.request.queryParameters["expires"]?.toLongOrNull() ?: throw ApiException(403, "invalid_signature")
        val sig = call.request.queryParameters["sig"] ?: throw ApiException(403, "invalid_signature")
        if (!storage.verify(key, expires, sig)) throw ApiException(403, "invalid_signature")
        val file = storage.fileFor(key) ?: throw ApiException(400, "invalid_key")
        val declared = call.request.headers["Content-Length"]?.toLongOrNull()
        if (declared != null && declared > maxBytes) throw ApiException(413, "file_too_large")
        withContext(Dispatchers.IO) {
            file.parentFile.mkdirs()
            val tooLarge = call.receiveStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) return@use true
                        output.write(buffer, 0, n)
                    }
                    false
                }
            }
            if (tooLarge) {
                file.delete()
                throw ApiException(413, "file_too_large")
            }
        }
        call.respond(HttpStatusCode.OK)
    }
    get("/files/{key...}") {
        val file = storage.fileFor(call.objectKey())?.takeIf { it.isFile } ?: throw ApiException(404, "not_found")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        // Photos and voice notes are shown inline by the app; anything else (an uploaded .html, .svg, ...)
        // is a download, so it can never run as a page on this origin.
        val inline = file.extension.lowercase() in INLINE_EXTENSIONS
        if (!inline) call.response.headers.append(HttpHeaders.ContentDisposition, "attachment")
        call.respondFile(file)
    }
}

private val INLINE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "m4a", "aac", "mp3", "ogg", "wav", "mp4", "txt", "pdf")

private fun authResponse(tokens: Tokens, user: UserDto): AuthResponse {
    val (access, refresh) = tokens.issue(UUID.fromString(user.id))
    return AuthResponse(access, refresh, user)
}

private fun ApplicationCall.userId(): UUID =
    principal<JWTPrincipal>()?.subject?.let(UUID::fromString) ?: throw ApiException(401, "unauthorized")

private fun ApplicationCall.conversationId(): UUID = parameters["id"]?.toUuid() ?: throw ApiException(404, "not_found")

private fun ApplicationCall.otherUserId(): UUID = parameters["userId"].orEmpty().toUuid()

private fun ApplicationCall.messageId(): Long = parameters["messageId"]?.toLongOrNull() ?: throw ApiException(404, "not_found")

private fun ApplicationCall.objectKey(): String = parameters.getAll("key")?.joinToString("/").orEmpty()

private fun ApplicationCall.baseUrl(): String {
    val o = request.origin
    val defaultPort = (o.scheme == "http" && o.serverPort == 80) || (o.scheme == "https" && o.serverPort == 443)
    return if (defaultPort) "${o.scheme}://${o.serverHost}" else "${o.scheme}://${o.serverHost}:${o.serverPort}"
}

private fun String.toUuid(): UUID = runCatching { UUID.fromString(this) }.getOrElse { throw ApiException(404, "not_found") }
