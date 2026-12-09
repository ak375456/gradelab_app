package com.aftab.gradelab.feedback

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal const val FeedbackMessageLimit = 4_000
internal const val FeedbackScreenshotLimit = 300_000

private const val database = "projects/gradelab-feedback/databases/(default)"
private const val documents = "https://firestore.googleapis.com/v1/$database/documents"
private val reportId = Regex("report_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

internal data class FeedbackSubmission(
    val category: String,
    val area: String,
    val message: String,
    val diagnostics: Map<String, String>?,
    val screenshot: ByteArray?,
)

internal data class FeedbackReceipt(val message: String, val reply: String? = null)

internal class FeedbackClient(
    file: File,
    private val request: (String, JSONObject?) -> Pair<Int, String> = ::feedbackRequest,
) {
    constructor(context: Context) : this(context.noBackupFilesDir.resolve("feedback-receipt.json"))

    private val store = AtomicFile(file)

    private companion object {
        // A recreated activity can check the receipt while a previous request is finishing.
        val lock = Mutex()
    }

    suspend fun cachedReceipt(): FeedbackReceipt? = lock.withLock {
        withContext(Dispatchers.IO) { readReport()?.message?.let(::FeedbackReceipt) }
    }

    suspend fun checkReply(): FeedbackReceipt? = lock.withLock {
        withContext(Dispatchers.IO) {
            val report = readReport() ?: return@withContext null
            val receipt = fetch(report)
            if (receipt == null && report.message != null) store.delete()
            receipt
        }
    }

    suspend fun send(submission: FeedbackSubmission): FeedbackReceipt = lock.withLock {
        withContext(Dispatchers.IO) {
            val message = submission.message.trim()
            require(message.isNotEmpty() && message.toByteArray().size <= FeedbackMessageLimit)
            require(submission.screenshot == null || submission.screenshot.size in 1..FeedbackScreenshotLimit)
            val report = readReport() ?: Report("report_" + UUID.randomUUID(), null).also(::saveReport)
            report.message?.let { return@withContext FeedbackReceipt(it) }
            try {
                val (status, _) = request("$documents:commit", submission.copy(message = message).payload(report.id))
                if (status !in 200..299) throw IOException("Feedback submission failed (HTTP $status)")
            } catch (error: IOException) {
                // A dropped response can follow a successful write. Reuse the same ID and recover its receipt.
                val existing = try { fetch(report) } catch (_: IOException) { null }
                if (existing != null) return@withContext existing
                throw error
            }
            saveReport(report.copy(message = message))
            FeedbackReceipt(message)
        }
    }

    private fun fetch(report: Report): FeedbackReceipt? {
        val (status, response) = request("$documents/feedback/${report.id}?mask.fieldPaths=message&mask.fieldPaths=developer", null)
        if (status == 404) return null
        if (status != 200) throw IOException("Feedback lookup failed (HTTP $status)")
        val fields = JSONObject(response).getJSONObject("fields")
        val message = fields.getJSONObject("message").getString("stringValue")
        val reply = fields.optJSONObject("developer")?.optString("stringValue")?.trim()?.takeIf(String::isNotEmpty)
        if (report.message == null) saveReport(report.copy(message = message))
        return FeedbackReceipt(message, reply)
    }

    private data class Report(val id: String, val message: String?)

    private fun readReport(): Report? {
        val bytes = try {
            store.readFully()
        } catch (error: FileNotFoundException) {
            if (store.baseFile.exists()) throw error
            return null
        }
        val data = JSONObject(bytes.toString(Charsets.UTF_8))
        val id = data.getString("id")
        if (!reportId.matches(id)) throw IOException("Invalid feedback receipt")
        return Report(id, if (data.has("message")) data.getString("message") else null)
    }

    private fun saveReport(report: Report) {
        val bytes = JSONObject().put("id", report.id).put("message", report.message).toString().toByteArray()
        val writer = store.startWrite()
        try {
            writer.write(bytes)
            store.finishWrite(writer)
        } catch (error: IOException) {
            store.failWrite(writer)
            throw error
        }
    }
}

private fun FeedbackSubmission.payload(id: String): JSONObject {
    fun text(value: String) = JSONObject().put("stringValue", value)
    val fields = JSONObject()
        .put("category", text(category))
        .put("area", text(area))
        .put("message", text(message))
        .put("developer", text(""))
    diagnostics?.let { details ->
        val values = JSONObject(details.mapValues { text(it.value) })
        fields.put("diagnostics", JSONObject().put("mapValue", JSONObject().put("fields", values)))
    }
    screenshot?.let { bytes ->
        fields.put("screenshot", JSONObject().put("bytesValue", Base64.encodeToString(bytes, Base64.NO_WRAP)))
    }
    val write = JSONObject()
        .put("update", JSONObject().put("name", "$database/documents/feedback/$id").put("fields", fields))
        .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "createdAt")
            .put("setToServerValue", "REQUEST_TIME")))
        .put("currentDocument", JSONObject().put("exists", false))
    return JSONObject().put("writes", JSONArray().put(write))
}

private fun feedbackRequest(endpoint: String, payload: JSONObject?): Pair<Int, String> {
    val connection = URL(endpoint).openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 20_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        if (payload != null) {
            val body = payload.toString().toByteArray()
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }
        val status = connection.responseCode
        val response = if (payload == null && status == 200) {
            connection.inputStream.bufferedReader().use { it.readText() }
        } else ""
        return status to response
    } finally {
        connection.disconnect()
    }
}
