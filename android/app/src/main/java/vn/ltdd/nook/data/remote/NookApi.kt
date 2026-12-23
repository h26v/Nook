package vn.ltdd.nook.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** REST endpoints of the back end (see backend/README.md). Errors surface as retrofit2.HttpException. */
interface NookApi {
    @POST("auth/signup") suspend fun signUp(@Body body: SignUpRequest): AuthResponse
    @POST("auth/signin") suspend fun signIn(@Body body: SignInRequest): AuthResponse

    @GET("me") suspend fun me(): UserDto
    @PATCH("me") suspend fun updateMe(@Body body: UpdateProfileRequest): UserDto
    @POST("me/password") suspend fun changePassword(@Body body: ChangePasswordRequest): Response<Unit>

    @GET("users/lookup") suspend fun lookup(@Query("phone") phone: String): UserDto
    @GET("users/search") suspend fun searchUsers(@Query("q") term: String): List<UserDto>
    @GET("users/known") suspend fun knownUsers(): List<UserDto>

    @GET("contacts") suspend fun contacts(): List<UserDto>
    @POST("contacts") suspend fun addContact(@Body body: AddContactRequest): Response<Unit>

    @GET("conversations") suspend fun conversations(): List<ConversationDto>
    @GET("conversations/{id}") suspend fun conversation(@Path("id") id: String): ConversationDto
    @POST("conversations/direct") suspend fun openDirect(@Body body: DirectRequest): ConversationDto
    @POST("conversations/group") suspend fun createGroup(@Body body: GroupRequest): ConversationDto

    @POST("conversations/{id}/members") suspend fun addMembers(@Path("id") id: String, @Body body: MembersRequest): ConversationDto

    @GET("conversations/{id}/messages")
    suspend fun messages(@Path("id") id: String, @Query("before") before: Long? = null, @Query("limit") limit: Int = 50): List<MessageDto>

    @POST("conversations/{id}/messages") suspend fun send(@Path("id") id: String, @Body body: SendMessageRequest): MessageDto
    @POST("conversations/{id}/read") suspend fun markRead(@Path("id") id: String, @Body body: ReadRequest): Response<Unit>
    @POST("conversations/{id}/pin") suspend fun pin(@Path("id") id: String, @Body body: PinRequest): Response<Unit>

    @POST("uploads") suspend fun createUpload(@Body body: UploadRequest): UploadResponse

    @GET("calls") suspend fun calls(): List<CallLogDto>
    @GET("calls/ice-servers") suspend fun iceServers(): IceServersResponse
}
