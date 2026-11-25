package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AuthRoutesTest {

    @Test
    fun `sign up normalizes the phone number to E164`() = apiTest { client ->
        val res = client.post("/auth/signup") { json(SignUpRequest("  Minh Anh ", "0912 345 678", "secret1")) }
        assertEquals(HttpStatusCode.Created, res.status)
        val body: AuthResponse = res.body()
        assertEquals("+84912345678", body.user.phone)
        assertEquals("Minh Anh", body.user.name)
        assertTrue(body.accessToken.isNotEmpty() && body.refreshToken.isNotEmpty())
    }

    @Test
    fun `sign up rejects a taken phone number in any format`() = apiTest { client ->
        client.signUp("A", "0912345678")
        val res = client.post("/auth/signup") { json(SignUpRequest("B", "+84 912 345 678", "secret1")) }
        assertEquals(HttpStatusCode.Conflict, res.status)
        assertEquals("phone_taken", res.body<ErrorResponse>().error)
    }

    @Test
    fun `sign up validates phone, name and password`() = apiTest { client ->
        suspend fun error(req: SignUpRequest) = client.post("/auth/signup") { json(req) }.body<ErrorResponse>().error
        assertEquals("invalid_phone", error(SignUpRequest("A", "0212345678", "secret1")))
        assertEquals("invalid_name", error(SignUpRequest("   ", "0912345678", "secret1")))
        assertEquals("weak_password", error(SignUpRequest("A", "0912345678", "123")))
    }

    @Test
    fun `sign in checks the password`() = apiTest { client ->
        client.signUp("A", "0912345678", "secret1")
        val ok = client.post("/auth/signin") { json(SignInRequest("84912345678", "secret1")) }
        assertEquals(HttpStatusCode.OK, ok.status)
        val wrong = client.post("/auth/signin") { json(SignInRequest("0912345678", "nope123")) }
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals("wrong_credentials", wrong.body<ErrorResponse>().error)
        val unknown = client.post("/auth/signin") { json(SignInRequest("0987000111", "secret1")) }
        assertEquals(HttpStatusCode.Unauthorized, unknown.status)
    }

    @Test
    fun `protected routes need an access token`() = apiTest { client ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me").status)
        val s = client.signUp("A", "0912345678")
        // A refresh token must not work as an access token.
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me") { bearerAuth(s.refreshToken) }.status)
        assertEquals("+84912345678", client.get("/me") { auth(s) }.body<UserDto>().phone)
    }

    @Test
    fun `refresh issues a new token pair`() = apiTest { client ->
        val s = client.signUp("A", "0912345678")
        val res = client.post("/auth/refresh") { json(RefreshRequest(s.refreshToken)) }
        assertEquals(HttpStatusCode.OK, res.status)
        val pair: TokenPair = res.body()
        assertNotEquals(s.token, pair.accessToken)
        assertEquals(HttpStatusCode.OK, client.get("/me") { bearerAuth(pair.accessToken) }.status)
        // An access token is not a refresh token.
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/refresh") { json(RefreshRequest(s.token)) }.status)
    }

    @Test
    fun `profile can be updated`() = apiTest { client ->
        val s = client.signUp("A", "0912345678")
        val updated: UserDto = client.patch("/me") { auth(s); json(UpdateProfileRequest(name = "Anh", bio = " Hello ")) }.body()
        assertEquals("Anh", updated.name)
        assertEquals("Hello", updated.bio)
        val blank = client.patch("/me") { auth(s); json(UpdateProfileRequest(name = " ")) }
        assertEquals(HttpStatusCode.BadRequest, blank.status)
    }

    @Test
    fun `password can be changed with the current one`() = apiTest { client ->
        val s = client.signUp("A", "0912345678", "secret1")
        val wrong = client.post("/me/password") { auth(s); json(ChangePasswordRequest("nope123", "newpass1")) }
        // 400, not 401: a wrong current password must not look like an expired session.
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
        assertEquals("wrong_password", wrong.body<ErrorResponse>().error)
        val weak = client.post("/me/password") { auth(s); json(ChangePasswordRequest("secret1", "123")) }
        assertEquals("weak_password", weak.body<ErrorResponse>().error)

        assertEquals(HttpStatusCode.NoContent, client.post("/me/password") { auth(s); json(ChangePasswordRequest("secret1", "newpass1")) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/auth/signin") { json(SignInRequest("0912345678", "secret1")) }.status)
        assertEquals(HttpStatusCode.OK, client.post("/auth/signin") { json(SignInRequest("0912345678", "newpass1")) }.status)
    }
}
