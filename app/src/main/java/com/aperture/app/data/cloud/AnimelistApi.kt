package com.aperture.app.data.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Animelist account/sync API on Cloudflare Workers + D1 (Vikas's own account). */
object AnimelistApiConfig {
    const val BASE_URL = "https://animelist-api.socailmediaon.workers.dev"
}

class AnimelistApiException(message: String, val status: Int = 0) : IOException(message)

@Singleton
class AnimelistApi @Inject constructor() {
    // Own client: password hashing on the Worker can take a couple of seconds,
    // longer than the app-wide client's short timeouts.
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun register(email: String, password: String, displayName: String): JSONObject =
        call("POST", "/auth/register", JSONObject()
            .put("email", email).put("password", password).put("displayName", displayName))

    suspend fun login(email: String, password: String): JSONObject =
        call("POST", "/auth/login", JSONObject().put("email", email).put("password", password))

    suspend fun logout(token: String): JSONObject =
        call("POST", "/auth/logout", JSONObject(), token)

    suspend fun forgotPassword(email: String): JSONObject =
        call("POST", "/auth/forgot-password", JSONObject().put("email", email))

    suspend fun resetPassword(token: String, newPassword: String): JSONObject =
        call("POST", "/auth/reset-password", JSONObject()
            .put("token", token).put("newPassword", newPassword))

    suspend fun me(token: String): JSONObject = call("GET", "/me", null, token)

    suspend fun deleteMe(token: String): JSONObject = call("DELETE", "/me", null, token)

    suspend fun getSync(token: String): JSONObject = call("GET", "/sync", null, token)

    suspend fun putSync(token: String, payload: JSONObject): JSONObject =
        call("PUT", "/sync", payload, token)

    private suspend fun call(
        method: String,
        path: String,
        body: JSONObject?,
        token: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(AnimelistApiConfig.BASE_URL + path)
            .header("User-Agent", "Animelist-Android")
            .header("Accept", "application/json")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(
                method,
                (body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA),
            )
        }
        val response = try {
            client.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw AnimelistApiException("Network unavailable. Check your connection and try again.")
        }
        response.use {
            val text = it.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (!it.isSuccessful) {
                val message = json.optString("error").ifBlank {
                    when (it.code) {
                        401 -> "Session expired. Please sign in again."
                        429 -> "Too many attempts. Please try again later."
                        else -> "Server error (${it.code}). Please try again."
                    }
                }
                throw AnimelistApiException(message, it.code)
            }
            json
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
