package com.pik.app.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

/**
 * [SyncStorage] over the Google Drive REST API v3, in the hidden appDataFolder (scope drive.appdata). Plain HTTPS,
 * no Google client library. [accessToken] comes from the authorization client and is valid for about an hour, so a
 * storage object lives for one sync.
 */
class DriveStorage(private val accessToken: String) : SyncStorage {

    private data class DriveFile(val id: String, val name: String, val modified: Long, val version: String, val size: Long)

    override suspend fun list(): List<RemoteFile> = withContext(Dispatchers.IO) {
        listFiles(null).map { RemoteFile(it.name, it.modified, it.version, it.size) }
    }

    override suspend fun read(name: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = listFiles(name).maxByOrNull { it.modified } ?: return@withContext null
        val conn = open("$FILES_URL/${file.id}?alt=media", "GET")
        try {
            val code = conn.responseCode
            if (code == 404) return@withContext null
            ensureOk(code)
            conn.inputStream.use { it.readBytes() }
        } catch (e: IOException) {
            throw SyncNetworkException("Download failed", e)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun write(name: String, data: ByteArray): RemoteFile = withContext(Dispatchers.IO) {
        val existing = listFiles(name).sortedByDescending { it.modified }
        val result = if (existing.isEmpty()) create(name, data) else update(existing.first().id, data)
        // two devices that created the same file at once leave duplicates: keep the one just written
        for (extra in existing.drop(1)) deleteById(extra.id)
        RemoteFile(name, result.modified, result.version, result.size)
    }

    override suspend fun delete(name: String) = withContext(Dispatchers.IO) {
        for (file in listFiles(name)) deleteById(file.id)
    }

    // ---- calls ----

    private fun listFiles(name: String?): List<DriveFile> {
        val out = ArrayList<DriveFile>()
        var pageToken: String? = null
        do {
            val query = StringBuilder("$FILES_URL?spaces=appDataFolder&pageSize=1000&fields=")
            query.append(enc("nextPageToken,files($FIELDS)"))
            if (name != null) query.append("&q=").append(enc("name = '$name'"))
            if (pageToken != null) query.append("&pageToken=").append(enc(pageToken))
            val json = JSONObject(getText(query.toString()))
            val files = json.optJSONArray("files") ?: JSONArray()
            for (i in 0 until files.length()) out += parse(files.getJSONObject(i))
            pageToken = json.optString("nextPageToken", "").ifEmpty { null }
        } while (pageToken != null)
        return out
    }

    private fun create(name: String, data: ByteArray): DriveFile {
        val boundary = "pik" + System.nanoTime()
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder")).toString()
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n"
        val tail = "\r\n--$boundary--"
        val body = head.toByteArray(Charsets.UTF_8) + data + tail.toByteArray(Charsets.UTF_8)
        val url = "$UPLOAD_URL?uploadType=multipart&fields=${enc(FIELDS)}"
        return parse(JSONObject(send(url, "POST", "multipart/related; boundary=$boundary", body)))
    }

    private fun update(id: String, data: ByteArray): DriveFile {
        val url = "$UPLOAD_URL/$id?uploadType=media&fields=${enc(FIELDS)}"
        // HttpURLConnection has no PATCH; Google's servers accept the override header.
        return parse(JSONObject(send(url, "POST", "application/octet-stream", data, patch = true)))
    }

    private fun deleteById(id: String) {
        val conn = open("$FILES_URL/$id", "DELETE")
        try {
            val code = conn.responseCode
            if (code != 404) ensureOk(code)
        } catch (e: IOException) {
            throw SyncNetworkException("Delete failed", e)
        } finally {
            conn.disconnect()
        }
    }

    private fun getText(url: String): String {
        val conn = open(url, "GET")
        try {
            ensureOk(conn.responseCode)
            return conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } catch (e: IOException) {
            throw SyncNetworkException("Request failed", e)
        } finally {
            conn.disconnect()
        }
    }

    private fun send(url: String, method: String, contentType: String, body: ByteArray, patch: Boolean = false): String {
        val conn = open(url, method)
        try {
            if (patch) conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", contentType)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            ensureOk(conn.responseCode)
            return conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } catch (e: IOException) {
            throw SyncNetworkException("Upload failed", e)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, method: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    /** Maps an error response to the exception that tells the engine what to do. */
    private fun ensureOk(code: Int) {
        if (code in 200..299) return
        throw when (code) {
            401 -> SyncAuthException("Google rejected the access token")
            403 -> SyncAuthException("Drive access was not granted")
            429, in 500..599 -> SyncNetworkException("Drive is busy ($code)")
            else -> SyncNetworkException("Drive error $code")
        }
    }

    private fun parse(o: JSONObject): DriveFile {
        val modifiedText = o.optString("modifiedTime", "")
        val modified = try {
            Instant.parse(modifiedText).toEpochMilli()
        } catch (e: Exception) {
            0L
        }
        return DriveFile(
            id = o.getString("id"),
            name = o.optString("name", ""),
            modified = modified,
            version = modifiedText + "|" + o.optString("md5Checksum", ""),
            size = o.optString("size", "0").toLongOrNull() ?: 0L,
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        const val FIELDS = "id,name,modifiedTime,size,md5Checksum"
    }
}
