package com.lifesync.sheets

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServiceAccountAuthTest {
    private lateinit var server: MockWebServer
    private var clock = Instant.parse("2026-08-27T10:00:00Z")

    private companion object {
        // Class-level, not per-test: JUnit builds a fresh instance per test
        // method, so a field initializer here would generate a 2048-bit RSA
        // key a dozen times over and make the class slow and flaky under load.
        val keyPair: java.security.KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun exchangesSignedJwtForAccessToken() {
        server.enqueue(tokenResponse("ya29.test-token", 3600))

        val token = auth().accessToken()

        assertEquals("ya29.test-token", token)
        val form = server.takeRequest().body.readUtf8()
        assertTrue(form.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"))
    }

    /** The JWT must actually verify against the key — a well-shaped but invalid
     *  signature would be rejected by Google, not by any structural assertion. */
    @Test
    fun assertionIsAValidRs256SignatureOverHeaderAndClaims() {
        server.enqueue(tokenResponse("t", 3600))
        auth().accessToken()

        val assertion = server.takeRequest().body.readUtf8()
            .substringAfter("assertion=").substringBefore("&")
            .let { java.net.URLDecoder.decode(it, "UTF-8") }

        val (headerB64, claimsB64, signatureB64) = assertion.split(".").let { Triple(it[0], it[1], it[2]) }
        val verified = Signature.getInstance("SHA256withRSA").run {
            initVerify(keyPair.public)
            update("$headerB64.$claimsB64".toByteArray())
            verify(Base64.getUrlDecoder().decode(signatureB64))
        }
        assertTrue("JWT signature does not verify against the private key", verified)

        val header = JSONObject(String(Base64.getUrlDecoder().decode(headerB64)))
        assertEquals("RS256", header.getString("alg"))

        val claims = JSONObject(String(Base64.getUrlDecoder().decode(claimsB64)))
        assertEquals("lifesync@test.iam.gserviceaccount.com", claims.getString("iss"))
        assertEquals("https://www.googleapis.com/auth/spreadsheets", claims.getString("scope"))
        assertEquals(server.url("/token").toString(), claims.getString("aud"))
        assertTrue("exp must be after iat", claims.getLong("exp") > claims.getLong("iat"))
    }

    @Test
    fun base64UrlHasNoPaddingOrUnsafeChars() {
        server.enqueue(tokenResponse("t", 3600))
        auth().accessToken()

        val assertion = server.takeRequest().body.readUtf8()
            .substringAfter("assertion=").substringBefore("&")
            .let { java.net.URLDecoder.decode(it, "UTF-8") }

        assertTrue("padding leaked into the JWT", !assertion.contains("="))
        assertTrue("non-url-safe char in the JWT", !assertion.contains("+") && !assertion.contains("/"))
    }

    @Test
    fun cachesTokenAcrossCalls() {
        server.enqueue(tokenResponse("first", 3600))

        val subject = auth()
        assertEquals("first", subject.accessToken())
        assertEquals("first", subject.accessToken())

        assertEquals("second call should not re-exchange", 1, server.requestCount)
    }

    @Test
    fun refreshesOnceExpired() {
        server.enqueue(tokenResponse("first", 3600))
        server.enqueue(tokenResponse("second", 3600))

        val subject = auth()
        assertEquals("first", subject.accessToken())
        clock = clock.plusSeconds(3600)
        assertEquals("second", subject.accessToken())
        assertEquals(2, server.requestCount)
    }

    /** Guards the margin: a token seconds from expiry must not be handed out. */
    @Test
    fun refreshesInsideTheExpiryMargin() {
        server.enqueue(tokenResponse("first", 3600))
        server.enqueue(tokenResponse("second", 3600))

        val subject = auth()
        subject.accessToken()
        clock = clock.plusSeconds(3600 - 30)
        assertEquals("second", subject.accessToken())
    }

    @Test
    fun invalidateForcesReExchange() {
        server.enqueue(tokenResponse("first", 3600))
        server.enqueue(tokenResponse("second", 3600))

        val subject = auth()
        subject.accessToken()
        subject.invalidate()
        assertEquals("second", subject.accessToken())
    }

    @Test
    fun malformedJsonIsPermanent() {
        val error = assertThrows(SheetsAuthError::class.java) { ServiceAccountAuth("not json") }
        assertTrue(error.permanent)
    }

    @Test
    fun missingClientEmailIsPermanent() {
        val json = JSONObject().put("private_key", pem()).toString()
        val error = assertThrows(SheetsAuthError::class.java) { ServiceAccountAuth(json) }
        assertTrue(error.permanent)
        assertTrue(error.message!!.contains("client_email"))
    }

    @Test
    fun unusablePrivateKeyIsPermanent() {
        val json = JSONObject()
            .put("client_email", "x@y.iam.gserviceaccount.com")
            .put("private_key", "-----BEGIN PRIVATE KEY-----\nbm90YWtleQ==\n-----END PRIVATE KEY-----\n")
            .put("token_uri", server.url("/token").toString())
            .toString()

        val error = assertThrows(SheetsAuthError::class.java) { ServiceAccountAuth(json).accessToken() }
        assertTrue(error.permanent)
    }

    /** Transient by design: a bad key and a flaky exchange are indistinguishable here. */
    @Test
    fun exchangeRejectionIsNotPermanent() {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}"""))

        val error = assertThrows(SheetsAuthError::class.java) { auth().accessToken() }
        assertTrue(!error.permanent)
        assertTrue(error.message!!.contains("invalid_grant"))
    }

    @Test
    fun networkFailureSurfacesAsAuthError() {
        server.shutdown()
        val error = assertThrows(SheetsAuthError::class.java) { auth().accessToken() }
        assertTrue(error.message!!.contains("Token exchange failed"))
    }

    private fun auth() = ServiceAccountAuth(serviceAccountJson(), now = { clock })

    private fun serviceAccountJson() = JSONObject()
        .put("type", "service_account")
        .put("client_email", "lifesync@test.iam.gserviceaccount.com")
        .put("private_key", pem())
        .put("token_uri", server.url("/token").toString())
        .toString()

    private fun pem(): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.private.encoded)
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }

    private fun tokenResponse(token: String, expiresIn: Long) = MockResponse().setBody(
        JSONObject().put("access_token", token).put("expires_in", expiresIn)
            .put("token_type", "Bearer").toString(),
    )
}
