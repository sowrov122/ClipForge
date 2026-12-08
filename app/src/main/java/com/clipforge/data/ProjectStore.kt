package com.clipforge.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ProjectInfo(val id: String, val name: String, val updatedAt: Long, val clipCount: Int)

/** Saves each project as one small JSON file in the app's private storage. */
class ProjectStore(context: Context) {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }
    private fun file(id: String) = File(dir, "$id.json")

    fun save(id: String, name: String, s: ProjectSnapshot) {
        val o = JSONObject()
        o.put("name", name)
        o.put("updatedAt", System.currentTimeMillis())
        o.put("aspect", s.aspect.name)
        o.put("fill", s.fill)
        o.put("clips", JSONArray().also { a ->
            s.clips.forEach { c ->
                a.put(JSONObject().apply {
                    put("id", c.id); put("uri", c.uri.toString()); put("src", c.sourceDurationMs)
                    put("start", c.startMs); put("end", c.endMs); put("muted", c.muted)
                    put("speed", c.speed.toDouble()); put("w", c.width); put("h", c.height); put("img", c.isImage)
                })
            }
        })
        o.put("texts", JSONArray().also { a ->
            s.texts.forEach { t ->
                a.put(JSONObject().apply {
                    put("id", t.id); put("text", t.text); put("start", t.startMs); put("end", t.endMs)
                    put("x", t.x.toDouble()); put("y", t.y.toDouble()); put("size", t.size.toDouble())
                    put("color", t.color); put("image", t.imageUri?.toString() ?: "")
                    put("video", t.videoUri?.toString() ?: ""); put("aspect", t.aspect.toDouble()); put("srcDur", t.sourceDurationMs)
                })
            }
        })
        s.audio?.let { a ->
            o.put("audio", JSONObject().apply {
                put("uri", a.uri.toString()); put("dur", a.durationMs)
                put("start", a.startMs); put("vol", a.volume.toDouble())
            })
        }
        val l = s.look
        o.put("look", JSONObject().apply {
            put("filter", l.filter.name); put("intensity", l.intensity.toDouble())
            put("brightness", l.brightness.toDouble()); put("contrast", l.contrast.toDouble())
            put("saturation", l.saturation.toDouble()); put("warmth", l.warmth.toDouble())
            put("fadeIn", l.fadeInMs); put("fadeOut", l.fadeOutMs)
        })
        val tmp = File(dir, "$id.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file(id))
    }

    fun load(id: String): Pair<String, ProjectSnapshot>? = try {
        val o = JSONObject(file(id).readText())
        val ca = o.getJSONArray("clips")
        val clips = (0 until ca.length()).map { i ->
            val c = ca.getJSONObject(i)
            Clip(
                id = c.getLong("id"), uri = Uri.parse(c.getString("uri")),
                sourceDurationMs = c.getLong("src"), startMs = c.getLong("start"), endMs = c.getLong("end"),
                muted = c.optBoolean("muted"), speed = c.optDouble("speed", 1.0).toFloat(),
                width = c.optInt("w", 1920), height = c.optInt("h", 1080), isImage = c.optBoolean("img"),
            )
        }
        val ta = o.optJSONArray("texts") ?: JSONArray()
        val texts = (0 until ta.length()).map { i ->
            val t = ta.getJSONObject(i)
            TextItem(
                id = t.getLong("id"), text = t.optString("text"), startMs = t.getLong("start"),
                endMs = t.getLong("end"), x = t.optDouble("x", 0.5).toFloat(), y = t.optDouble("y", 0.5).toFloat(),
                size = t.optDouble("size", 0.07).toFloat(), color = t.optInt("color", 0xFFFFFFFF.toInt()),
                imageUri = t.optString("image").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) },
                videoUri = t.optString("video").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) },
                aspect = t.optDouble("aspect", 0.5625).toFloat(), sourceDurationMs = t.optLong("srcDur"),
            )
        }
        val audio = o.optJSONObject("audio")?.let { a ->
            AudioItem(Uri.parse(a.getString("uri")), a.getLong("dur"), a.optLong("start"), a.optDouble("vol", 1.0).toFloat())
        }
        val lk = o.optJSONObject("look")
        val look = if (lk == null) Look() else Look(
            filter = runCatching { FilterType.valueOf(lk.optString("filter")) }.getOrDefault(FilterType.NONE),
            intensity = lk.optDouble("intensity", 1.0).toFloat(),
            brightness = lk.optDouble("brightness", 0.0).toFloat(),
            contrast = lk.optDouble("contrast", 0.0).toFloat(),
            saturation = lk.optDouble("saturation", 0.0).toFloat(),
            warmth = lk.optDouble("warmth", 0.0).toFloat(),
            fadeInMs = lk.optLong("fadeIn"), fadeOutMs = lk.optLong("fadeOut"),
        )
        val aspect = runCatching { Aspect.valueOf(o.optString("aspect")) }.getOrDefault(Aspect.ORIGINAL)
        o.optString("name", "Project") to ProjectSnapshot(clips, texts, audio, aspect, o.optBoolean("fill", true), look)
    } catch (e: Exception) {
        null
    }

    fun list(): List<ProjectInfo> =
        (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                ProjectInfo(
                    f.nameWithoutExtension, o.optString("name", "Project"),
                    o.optLong("updatedAt"), o.optJSONArray("clips")?.length() ?: 0,
                )
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.updatedAt }

    fun delete(id: String) {
        file(id).delete()
    }
}
