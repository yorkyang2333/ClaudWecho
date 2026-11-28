package com.yorkyang2333.claudwecho.data.api

import okhttp3.Cookie
import okhttp3.HttpUrl

private val cookieAttributes = setOf(
    "domain", "path", "expires", "max-age", "secure", "httponly", "samesite", "priority", "partitioned"
)

internal fun parseQrCookies(responseUrl: HttpUrl, cookieBody: String): List<Cookie> {
    // The API joins complete Set-Cookie values with semicolons, also used within each value.
    val origin = responseUrl.newBuilder().encodedPath("/").query(null).build()
    val cookies = mutableListOf<Cookie>()
    val current = StringBuilder()
    for (part in cookieBody.split(';')) {
        val field = part.trim()
        if (field.isEmpty()) continue
        val name = field.substringBefore('=').trim().lowercase()
        if (name in cookieAttributes) {
            if (current.isNotEmpty()) current.append("; ").append(field)
        } else if ('=' in field) {
            Cookie.parse(origin, current.toString())?.let(cookies::add)
            current.clear().append(field)
        }
    }
    Cookie.parse(origin, current.toString())?.let(cookies::add)
    return cookies
}
