package com.lifesync.sheets

import java.io.IOException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** Read/write access to spreadsheets the account has been shared on — nothing else. */
private const val SCOPE = "https://www.googleapis.com/auth/spreadsheets"

private const val JWT_BEARER = "urn:ietf:params:oauth:grant-type:jwt-bearer"

/** Assertion lifetime. Google caps this at 1h; the token it returns is what we cache. */
private val ASSERTION_TTL = TimeUnit.MINUTES.toSeconds(30)

/** Refresh this far before actual expiry so a call never races the boundary. */
private val EXPIRY_MARGIN = TimeUnit.MINUTES.toSeconds(2)

/**
 * Turns a service-account key into a Sheets access token.
 *
 * Chosen over user OAuth because a consent screen in Testing status expires
 * refresh tokens after 7 days, which would silently kill an unattended
 * background exporter (architecture.md §2.6). This flow has no consent screen
 * and no refresh-token lifecycle: sign a JWT, exchange it, cache the result.
 */
class ServiceAccountAuth(
    serviceAccountJson: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val now: () -> Instant = Instant::now,
) {
    private val clientEmail: String
    private val tokenUri: String
    private val privateKeyPem: String

    @Volatile private var cached: CachedToken? = null

    private data class CachedToken(val token: String, val expiresAt: Instant)

    init {
        val json = try {
            JSONObject(serviceAccountJson)
        } catch (e: JSONException) {
            throw SheetsAuthError("Service account key is not valid JSON", permanent = true, cause = e)
        }
        clientEmail = json.optString("client_email").ifBlank {
            throw SheetsAuthError("Service account key has no client_email", permanent = true)
        }
        privateKeyPem = json.optString("private_key").ifBlank {
            throw SheetsAuthError("Service account key has no private_key", permanent = true)
        }
        // Present in every key Google issues, but defaulted rather than required
        // so an older key file missing it still works.
        tokenUri = json.optString("token_uri").ifBlank { "https://oauth2.googleapis.com/token" }
    }

    /** Cached access token, refreshed when within [EXPIRY_MARGIN] of expiry. */
    fun accessToken(): String {
        cached?.let { if (now().plusSeconds(EXPIRY_MARGIN).isBefore(it.expiresAt)) return it.token }
        return exchange().also { cached = it }.token
    }

    /** Drop the cached token so the next call re-exchanges. For 401 recovery. */
    fun invalidate() {
        cached = null
    }

    private fun exchange(): CachedToken {
        val assertion = signedAssertion()
        val request = Request.Builder()
            .url(tokenUri)
            .post(
                FormBody.Builder()
                    .add("grant_type", JWT_BEARER)
                    .add("assertion", assertion)
                    .build(),
            )
            .build()

        val body = try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    // A clock-skew or bad-key rejection looks identical to a
                    // transient failure at the HTTP layer, so this is not
                    // marked permanent — the error text carries the detail.
                    throw SheetsAuthError("Token exchange failed: HTTP ${response.code} $text")
                }
                text
            }
        } catch (e: IOException) {
            throw SheetsAuthError("Token exchange failed: ${e.message}", cause = e)
        }

        return try {
            val json = JSONObject(body)
            CachedToken(
                token = json.getString("access_token"),
                expiresAt = now().plusSeconds(json.getLong("expires_in")),
            )
        } catch (e: JSONException) {
            throw SheetsAuthError("Token response was not usable: $body", cause = e)
        }
    }

    private fun signedAssertion(): String {
        val issuedAt = now().epochSecond
        val header = JSONObject().put("alg", "RS256").put("typ", "JWT")
        val claims = JSONObject()
            .put("iss", clientEmail)
            .put("scope", SCOPE)
            .put("aud", tokenUri)
            .put("iat", issuedAt)
            .put("exp", issuedAt + ASSERTION_TTL)

        val signingInput = "${header.toString().b64url()}.${claims.toString().b64url()}"
        val signature = try {
            Signature.getInstance("SHA256withRSA").run {
                initSign(loadPrivateKey())
                update(signingInput.toByteArray())
                sign()
            }
        } catch (e: Exception) {
            throw SheetsAuthError("Could not sign with the service account key", permanent = true, cause = e)
        }
        return "$signingInput.${signature.b64url()}"
    }

    private fun loadPrivateKey() = try {
        val der = Base64.getMimeDecoder().decode(
            privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", ""),
        )
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
    } catch (e: Exception) {
        throw SheetsAuthError("private_key is not a usable PKCS#8 RSA key", permanent = true, cause = e)
    }
}

// JWTs use base64url without padding; the standard encoder's '+', '/' and '='
// would all be rejected.
private fun String.b64url() = toByteArray().b64url()

private fun ByteArray.b64url(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(this)
