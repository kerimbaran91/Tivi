package com.kerim.tivi.data

import org.json.JSONObject

data class Playlist(
    val id: String,
    val name: String,
    val type: String, // "m3u" or "xtream"
    val url: String = "",
    val server: String = "",
    val user: String = "",
    val pass: String = "",
    val epgUrl: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type).put("url", url)
        .put("server", server).put("user", user).put("pass", pass).put("epgUrl", epgUrl)

    fun sameSource(o: Playlist): Boolean =
        type == o.type && if (type == "m3u") url.trim() == o.url.trim()
        else server.trim().trimEnd('/') == o.server.trim().trimEnd('/') && user == o.user

    /** M3U links from Xtream panels (get.php?username=..&password=..) can use the much faster Xtream API */
    fun asXtream(): Playlist? {
        if (type != "m3u") return null
        return try {
            val u = android.net.Uri.parse(url.trim())
            val user = u.getQueryParameter("username") ?: return null
            val pass = u.getQueryParameter("password") ?: return null
            if (u.path?.contains("get.php") != true) return null
            val port = if (u.port > 0) ":${u.port}" else ""
            copy(type = "xtream", server = "${u.scheme}://${u.host}$port", user = user, pass = pass)
        } catch (e: Exception) { null }
    }

    fun xtreamBase(): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s
    }

    companion object {
        fun fromJson(o: JSONObject) = Playlist(
            o.optString("id"), o.optString("name"), o.optString("type", "m3u"),
            o.optString("url"), o.optString("server"), o.optString("user"),
            o.optString("pass"), o.optString("epgUrl")
        )

        /** Payload format used by the upload pages: {"t":"m3u"|"xtream", ...} */
        fun fromPayload(o: JSONObject): Playlist? {
            val t = o.optString("t")
            val id = System.currentTimeMillis().toString()
            return when (t) {
                "m3u" -> {
                    val url = o.optString("url").trim()
                    if (url.isEmpty()) null else Playlist(
                        id, o.optString("name").ifBlank { "M3U Playlist" }, "m3u",
                        url = url, epgUrl = o.optString("epg").trim()
                    ).let { it.asXtream() ?: it }
                }
                "xtream" -> {
                    val s = o.optString("server").trim()
                    val u = o.optString("user").trim()
                    if (s.isEmpty() || u.isEmpty()) null else Playlist(
                        id, o.optString("name").ifBlank { "Xtream" }, "xtream",
                        server = s, user = u, pass = o.optString("pass").trim(),
                        epgUrl = o.optString("epg").trim()
                    )
                }
                else -> null
            }
        }
    }
}

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val logo: String,
    val url: String,
    val epgId: String,
    val num: Int,
    val archive: Int = 0,          // catch-up days (0 = none)
    val catchupSrc: String = ""    // M3U catchup-source template
) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("n", name).put("g", group)
        .put("l", logo).put("u", url).put("e", epgId).put("c", num).put("a", archive).put("cs", catchupSrc)

    companion object {
        fun fromJson(o: JSONObject) = Channel(
            o.optString("i"), o.optString("n"), o.optString("g"), o.optString("l"),
            o.optString("u"), o.optString("e"), o.optInt("c"), o.optInt("a"), o.optString("cs")
        )
    }
}

data class Programme(val start: Long, val stop: Long, val title: String, val desc: String)
