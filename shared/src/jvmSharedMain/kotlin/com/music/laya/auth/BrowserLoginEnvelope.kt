package com.music.laya.auth

import java.net.URI
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Parses authenticated browser handoffs before any WebView cookie is changed. */
object BrowserLoginEnvelope {
    const val CONNECT_PAGE = "https://lowshot31.github.io/quietscroll-music/connect/"
    private val json = Json { ignoreUnknownKeys = false }
    private val youtubeNames = setOf("SID", "HSID", "SSID", "APISID", "SAPISID", "LOGIN_INFO", "SIDCC",
        "__Secure-1PSID", "__Secure-3PSID", "__Secure-1PAPISID", "__Secure-3PAPISID",
        "__Secure-1PSIDTS", "__Secure-3PSIDTS", "__Secure-1PSIDCC", "__Secure-3PSIDCC",
        "YSC", "PREF", "VISITOR_INFO1_LIVE", "CONSENT", "SOCS", "__Secure-YEC")
    private val instagramNames = setOf("sessionid", "csrftoken", "ds_user_id", "mid", "ig_did", "ig_nrcb", "rur", "datr", "wd")

    @Serializable
    enum class Service { youtube, instagram }

    @Serializable
    enum class Destination { music, video }

    @Serializable
    data class Ticket(val key: String, val state: String, val service: Service,
        val destination: Destination, val expires: Long)

    @Serializable
    data class Cookie(val name: String, val value: String, val domain: String, val path: String,
        val secure: Boolean, val httpOnly: Boolean, val hostOnly: Boolean, val expirationDate: Double? = null)

    data class Imported(val ticket: Ticket, val cookies: List<Cookie>)

    /** Consumes only a fully authenticated, validated handoff, before callers mutate a cookie jar. */
    class Inbox(private val load: () -> Ticket?, private val clear: () -> Unit) {
        @Synchronized fun receive(callback: String, now: Long): Imported {
            val ticket = requireNotNull(load())
            val cookies = decrypt(callback, ticket, now)
            clear()
            return Imported(ticket, cookies)
        }
    }

    @Serializable
    private data class Payload(val v: Int, val service: Service, val created: Long, val cookies: List<Cookie>)

    fun domains(service: Service): Set<String> = when (service) {
        Service.youtube -> setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
        Service.instagram -> setOf("instagram.com", "www.instagram.com")
    }
    fun cookieNames(service: Service): Set<String> = when (service) {
        Service.youtube -> youtubeNames
        Service.instagram -> instagramNames
    }
    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun decode(value: String): ByteArray {
        require(value.matches(Regex("[A-Za-z0-9_-]+")))
        return Base64.getUrlDecoder().decode(value)
    }
    fun connectUrl(ticket: Ticket): String = CONNECT_PAGE + "#v=1&service=" + ticket.service.name +
        "&state=" + ticket.state + "&key=" + ticket.key + "&expires=" + ticket.expires

    fun decrypt(callback: String, ticket: Ticket, now: Long): List<Cookie> {
        require(callback.length <= 65536 && ticket.expires > now && ticket.expires <= now + 300)
        require(decode(ticket.key).size == 32 && decode(ticket.state).size == 24)
        val uri = URI(callback)
        require(uri.scheme == "voryve" && uri.host == "browser-login" && uri.port == -1 && uri.userInfo == null &&
            uri.fragment == null && uri.path.isNullOrEmpty())
        val entries = uri.rawQuery.orEmpty().split('&').map { it.split('=', limit = 2).also { parts -> require(parts.size == 2) } }
        require(entries.size == 3 && entries.map { it[0] }.toSet() == setOf("v", "state", "payload"))
        val query = entries.associate { it[0] to it[1] }
        require(query["v"] == "1" && query["state"] == ticket.state)
        val combined = decode(requireNotNull(query["payload"]))
        require(combined.size in 29..48000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(decode(ticket.key), "AES"), GCMParameterSpec(128, combined.copyOfRange(0, 12)))
        cipher.updateAAD("voryve-browser-login:1:${ticket.state}:${ticket.service.name}".toByteArray(Charsets.UTF_8))
        val plain = cipher.doFinal(combined.copyOfRange(12, combined.size))
        require(plain.size <= 32768)
        val payload = json.decodeFromString<Payload>(plain.toString(Charsets.UTF_8))
        require(payload.v == 1 && payload.service == ticket.service && payload.created in (ticket.expires - 300)..(now + 15))
        require(payload.cookies.size in 1..64)
        val seen = mutableSetOf<String>()
        payload.cookies.forEach { cookie ->
            require(cookie.domain.removePrefix(".") in domains(ticket.service) && cookie.name in cookieNames(ticket.service))
            require(cookie.value.isNotEmpty() && cookie.value.length <= 8192 && cookie.value.all { it.code in 33..126 && it != ';' })
            require(cookie.path == "/" && (!cookie.name.startsWith("__Secure-") || cookie.secure))
            require(cookie.expirationDate == null || cookie.expirationDate.isFinite() && cookie.expirationDate > now)
            require(seen.add("${cookie.name}|${cookie.domain}|${cookie.path}"))
        }
        val required = if (ticket.service == Service.youtube) setOf("SAPISID", "__Secure-1PAPISID", "__Secure-3PAPISID") else setOf("sessionid")
        require(payload.cookies.any { it.name in required })
        return payload.cookies
    }
}
