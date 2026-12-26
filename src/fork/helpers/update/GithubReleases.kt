package desu.inugram.helpers.update

import org.json.JSONArray
import org.json.JSONObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// releases published by .github/workflows/release.yml, read through the public GitHub api
internal object GithubReleases {
    const val REPO = "azad-y/inugram"
    const val PAGE_URL = "https://github.com/$REPO/releases"

    private val APK_RE = Regex("^inugram-(.+)-(\\d+)-(full|pluginless)\\.apk$")
    private val SHORT_SHA_RE = Regex("-([0-9a-f]{7,40})$")
    private val RTL_RE = Regex("[\\u0590-\\u08FF]")

    class Apk(
        val verCode: Int,
        val appVerName: String,
        val url: String,
        private val id: Long,
        private val name: String,
        private val size: Long,
        private val sha256: String,
    ) {
        // the update ui is built around telegram documents, so describe the asset as one.
        // the digest travels in file_reference so it survives SharedConfig serialization
        fun toDocument(): TLRPC.Document = TLRPC.TL_document().also {
            it.id = id
            it.dc_id = 1
            it.size = size
            it.mime_type = "application/vnd.android.package-archive"
            it.file_reference = sha256.toByteArray()
            it.attributes.add(TLRPC.TL_documentAttributeFilename().apply { file_name = name })
        }
    }

    class Entry(val body: String, private val apks: Map<String, Apk>) {
        fun apk(variant: String): Apk? = apks[variant]
    }

    /** blocking, call off the main thread */
    fun fetch(limit: Int): List<Entry> {
        val connection = open("https://api.github.com/repos/$REPO/releases?per_page=$limit")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub HTTP ${connection.responseCode}")
            }
            val releases = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            return (0 until releases.length()).map { parse(releases.getJSONObject(it)) }
        } finally {
            connection.disconnect()
        }
    }

    fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Inugram")
    }

    private fun parse(release: JSONObject): Entry {
        val apks = HashMap<String, Apk>()
        val assets = release.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.getString("name")
            val match = APK_RE.matchEntire(name) ?: continue
            apks[match.groupValues[3]] = Apk(
                verCode = match.groupValues[2].toIntOrNull() ?: continue,
                appVerName = match.groupValues[1].replace(SHORT_SHA_RE, ""),
                url = asset.getString("browser_download_url"),
                id = asset.getLong("id"),
                name = name,
                size = asset.getLong("size"),
                sha256 = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:").orEmpty(),
            )
        }
        return Entry(if (release.isNull("body")) "" else release.getString("body"), apks)
    }

    fun changelog(body: String): TL_iv.RichMessage = TL_iv.RichMessage().apply {
        rtl = RTL_RE.containsMatchIn(body)
        for (raw in body.lineSequence()) {
            val line = raw.trim().replace("**", "").replace("`", "")
            if (line.isEmpty()) continue
            blocks.add(
                if (line.startsWith("#")) {
                    TL_iv.pageBlockHeading2().apply { text = plain(line.trimStart('#').trim()) }
                } else {
                    val bullet = line.startsWith("- ") || line.startsWith("* ")
                    TL_iv.pageBlockParagraph().apply { text = plain(if (bullet) "• " + line.drop(2) else line) }
                }
            )
        }
    }

    private fun plain(value: String) = TL_iv.textPlain().apply { text = value }
}
