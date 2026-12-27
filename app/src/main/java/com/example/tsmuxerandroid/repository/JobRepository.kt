package com.example.tsmuxerandroid.repository

import android.content.Context
import com.example.tsmuxerandroid.model.JobStatus
import com.example.tsmuxerandroid.model.MuxJob
import com.example.tsmuxerandroid.model.OutputFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local offline JSON persistence for muxing job history.
 * No cloud or network services are used.
 */
class JobRepository(context: Context) {

    private val storageFile = File(context.filesDir, "job_history.json")
    private val _jobs = MutableStateFlow<List<MuxJob>>(loadFromDisk())
    val jobs: StateFlow<List<MuxJob>> = _jobs

    fun upsertJob(job: MuxJob) {
        val current = _jobs.value.toMutableList()
        val idx = current.indexOfFirst { it.id == job.id }
        if (idx >= 0) {
            current[idx] = job
        } else {
            current.add(0, job)
        }
        val trimmed = current.take(100)
        _jobs.value = trimmed
        saveToDisk(trimmed)
    }

    fun deleteJob(jobId: String): Boolean {
        val target = _jobs.value.firstOrNull { it.id == jobId } ?: return false
        if (target.status == JobStatus.RUNNING || target.status == JobStatus.CANCELLING) {
            return false
        }
        val updated = _jobs.value.filterNot { it.id == jobId }
        _jobs.value = updated
        saveToDisk(updated)
        return true
    }

    fun clearHistory() {
        val activeOnly = _jobs.value.filter { it.status == JobStatus.RUNNING || it.status == JobStatus.CANCELLING }
        _jobs.value = activeOnly
        saveToDisk(activeOnly)
    }

    private fun saveToDisk(list: List<MuxJob>) {
        try {
            val arr = JSONArray()
            for (j in list) {
                val obj = JSONObject().apply {
                    put("id", j.id)
                    put("jobName", j.jobName)
                    put("inputNames", JSONArray(j.inputNames))
                    put("outputName", j.outputName)
                    put("outputUriString", j.outputUriString)
                    put("format", j.format.key)
                    put("status", j.status.name)
                    put("progressPercent", j.progressPercent)
                    put("startedAtMs", j.startedAtMs)
                    if (j.finishedAtMs != null) put("finishedAtMs", j.finishedAtMs)
                    if (j.errorMessage != null) put("errorMessage", j.errorMessage)
                    put("logExcerpt", j.logExcerpt.takeLast(8000))
                }
                arr.put(obj)
            }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun loadFromDisk(): List<MuxJob> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            val out = mutableListOf<MuxJob>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val inputs = mutableListOf<String>()
                val inArr = obj.optJSONArray("inputNames")
                if (inArr != null) {
                    for (k in 0 until inArr.length()) inputs += inArr.getString(k)
                }
                val rawStatus = obj.optString("status", JobStatus.FAILED.name)
                var status = try {
                    JobStatus.valueOf(rawStatus)
                } catch (_: Exception) {
                    JobStatus.FAILED
                }
                // Any job left RUNNING from a killed process is honestly marked FAILED on reload.
                var errorMessage = if (obj.has("errorMessage")) obj.optString("errorMessage") else null
                if (status == JobStatus.RUNNING || status == JobStatus.CANCELLING) {
                    status = JobStatus.FAILED
                    errorMessage = "Process terminated before job completed."
                }
                out += MuxJob(
                    id = obj.getString("id"),
                    jobName = obj.optString("jobName", "Mux Job"),
                    inputNames = inputs,
                    outputName = obj.optString("outputName", ""),
                    outputUriString = obj.optString("outputUriString", ""),
                    format = OutputFormat.fromKey(obj.optString("format", "TS")),
                    status = status,
                    progressPercent = obj.optDouble("progressPercent", -1.0),
                    startedAtMs = obj.optLong("startedAtMs", System.currentTimeMillis()),
                    finishedAtMs = if (obj.has("finishedAtMs")) obj.optLong("finishedAtMs") else null,
                    errorMessage = errorMessage,
                    logExcerpt = obj.optString("logExcerpt", "")
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}
