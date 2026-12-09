package com.example.networklayer.api

import org.json.JSONArray
import org.json.JSONObject

/**
 * Models + JSON parsing with org.json (built into Android).
 * Each model knows how to build itself from a JSONObject and fails loudly on missing fields.
 */
data class Post(val id: Int, val userId: Int, val title: String, val body: String) {
    companion object {
        fun from(o: JSONObject) = Post(
            id = o.getInt("id"),
            userId = o.getInt("userId"),
            title = o.getString("title"),
            body = o.getString("body")
        )
    }
}

data class Address(val street: String, val city: String, val zipcode: String)
data class Company(val name: String, val catchPhrase: String)

data class User(
    val id: Int, val name: String, val username: String, val email: String,
    val phone: String, val website: String, val address: Address, val company: Company
) {
    companion object {
        fun from(o: JSONObject): User {
            val a = o.getJSONObject("address")                 // nested objects
            val c = o.getJSONObject("company")
            return User(
                id = o.getInt("id"), name = o.getString("name"), username = o.getString("username"),
                email = o.getString("email"), phone = o.getString("phone"), website = o.getString("website"),
                address = Address(a.getString("street"), a.getString("city"), a.getString("zipcode")),
                company = Company(c.getString("name"), c.getString("catchPhrase"))
            )
        }
    }
}

/** Body for creating a post (POST /posts). */
data class NewPost(val userId: Int, val title: String, val body: String) {
    fun toJson(): String = JSONObject()
        .put("userId", userId)
        .put("title", title)
        .put("body", body)
        .toString()
}

/** Helpers to turn a JSON array into a typed list. */
fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
    (0 until length()).map { transform(getJSONObject(it)) }

/** Pretty-prints any JSON text for display (falls back to the raw text). */
fun prettyJson(text: String): String = runCatching {
    val t = text.trim()
    when {
        t.startsWith("[") -> JSONArray(t).toString(2)
        t.startsWith("{") -> JSONObject(t).toString(2)
        else -> text
    }
}.getOrDefault(text)
