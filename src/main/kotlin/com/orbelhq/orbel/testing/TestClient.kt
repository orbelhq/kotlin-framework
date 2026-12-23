package com.orbelhq.orbel.testing

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.foundation.OrbelApi
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.RequestBody
import com.orbelhq.orbel.http.Response
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer

/** Sends requests to an API without a server: `client.post("/v1/users", """{"name": "Ada"}""")`. */
public class TestClient(
    private val api: OrbelApi,
) {
    public suspend fun get(
        path: String,
        vararg headers: Pair<String, String>,
    ): Response = send(Request("GET", path, Headers(*headers)))

    public suspend fun delete(
        path: String,
        vararg headers: Pair<String, String>,
    ): Response = send(Request("DELETE", path, Headers(*headers)))

    public suspend fun post(
        path: String,
        json: String,
        vararg headers: Pair<String, String>,
    ): Response = send(Request("POST", path, typed(headers), bodyOf(json.encodeToByteArray())))

    public suspend fun put(
        path: String,
        json: String,
        vararg headers: Pair<String, String>,
    ): Response = send(Request("PUT", path, typed(headers), bodyOf(json.encodeToByteArray())))

    public suspend fun patch(
        path: String,
        json: String,
        vararg headers: Pair<String, String>,
    ): Response = send(Request("PATCH", path, typed(headers), bodyOf(json.encodeToByteArray())))

    /** Any other request: `client.send(Request("OPTIONS", "/v1/users"))`. */
    public suspend fun send(request: Request): Response = api.answer(request)

    /** A body is JSON, unless a header says otherwise. */
    private fun typed(headers: Array<out Pair<String, String>>): Headers =
        Headers("Content-Type" to "application/json").with(Headers(*headers))
}

/** A body that is in memory already, with the limit that a server applies. */
public fun bodyOf(bytes: ByteArray): RequestBody =
    RequestBody { limit ->
        if (bytes.size > limit) throw HttpProblem(413, "The request body is larger than $limit bytes.")
        bytes
    }

/** The JSON of a response. */
public fun Response.json(): JsonElement = OrbelJson.parseToJsonElement(text())

/** The value in `data` of a response. */
public inline fun <reified T> Response.data(): T = OrbelJson.decodeFromJsonElement(serializer<T>(), json().jsonObject.getValue("data"))

/** What is at a path of a JSON document, `null` in JSON when nothing is: `response.json().at("errors.name.0")`. */
public fun JsonElement.at(path: String): JsonElement =
    path.split('.').fold(this) { element, part ->
        when (element) {
            is JsonArray -> part.toIntOrNull()?.let(element::getOrNull)
            is JsonObject -> element[part]
            else -> null
        } ?: JsonNull
    }
