package com.scan3d.pro.data

import org.json.JSONObject

data class ScanMeta(
    val id: String,
    val createdAt: Long,
    val pointCount: Int,
    val fileSizeBytes: Long,
    val minX: Float, val minY: Float, val minZ: Float,
    val maxX: Float, val maxY: Float, val maxZ: Float,
    val keyframeCount: Int,
    val quality: String,
    val hasVideo: Boolean,
    val depthSource: String,
    val durationMs: Long,
) {
    fun toJson(): String = JSONObject().apply {
        put("id", id)
        put("createdAt", createdAt)
        put("pointCount", pointCount)
        put("fileSizeBytes", fileSizeBytes)
        put("bbox", org.json.JSONArray(listOf(minX, minY, minZ, maxX, maxY, maxZ).map { it.toDouble() }))
        put("keyframeCount", keyframeCount)
        put("quality", quality)
        put("hasVideo", hasVideo)
        put("depthSource", depthSource)
        put("durationMs", durationMs)
    }.toString(2)

    companion object {
        fun fromJson(text: String): ScanMeta {
            val o = JSONObject(text)
            val b = o.getJSONArray("bbox")
            return ScanMeta(
                id = o.getString("id"),
                createdAt = o.getLong("createdAt"),
                pointCount = o.getInt("pointCount"),
                fileSizeBytes = o.getLong("fileSizeBytes"),
                minX = b.getDouble(0).toFloat(), minY = b.getDouble(1).toFloat(), minZ = b.getDouble(2).toFloat(),
                maxX = b.getDouble(3).toFloat(), maxY = b.getDouble(4).toFloat(), maxZ = b.getDouble(5).toFloat(),
                keyframeCount = o.optInt("keyframeCount", 0),
                quality = o.optString("quality", ""),
                hasVideo = o.optBoolean("hasVideo", false),
                depthSource = o.optString("depthSource", ""),
                durationMs = o.optLong("durationMs", 0L),
            )
        }
    }
}
