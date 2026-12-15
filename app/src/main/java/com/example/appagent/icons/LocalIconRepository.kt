package com.example.appagent.icons

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LocalIconEntry(
    val id: String,
    val drawableName: String,
    val fileName: String,
    val title: String,
    val category: String,
    val tags: List<String>,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val pathData: String
)

data class LocalIconBrowsePage(
    val totalCatalogCount: Int,
    val totalMatchedCount: Int,
    val offset: Int,
    val limit: Int,
    val hasMore: Boolean,
    val categories: Map<String, Int>,
    val icons: List<LocalIconEntry>
)

data class AddedIconResult(
    val iconId: String,
    val title: String,
    val category: String,
    val drawableName: String,
    val relativePath: String,
    val absolutePath: String,
    val xmlReference: String,
    val javaReference: String,
    val sizeBytes: Long,
    val overwritten: Boolean,
    val tintColor: String?
)

/**
 * Built-in local Android Vector Drawable icon catalog stored in APK assets (`icon_catalog/`)
 * or a local directory for unit tests. Supports searching, category filtering, XML tinting,
 * safe resource-name sanitization, and copying directly into `<projectDir>/app/src/main/res/drawable/`.
 */
class LocalIconRepository(
    private val assets: AssetManager? = null,
    private val localCatalogDir: File? = null
) {
    @Volatile
    private var cachedEntries: List<LocalIconEntry>? = null

    fun loadAll(): List<LocalIconEntry> {
        cachedEntries?.let { return it }
        val jsonText = readCatalogJson() ?: return emptyList()
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("icons") ?: JSONArray()
        val list = ArrayList<LocalIconEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tagsArr = o.optJSONArray("tags") ?: JSONArray()
            val tags = ArrayList<String>(tagsArr.length())
            for (j in 0 until tagsArr.length()) {
                val t = tagsArr.optString(j).trim()
                if (t.isNotEmpty()) tags.add(t)
            }
            val id = o.optString("id").trim()
            val drawableName = o.optString("drawableName", id).trim()
            val fileName = o.optString("fileName", "$drawableName.xml").trim()
            val pathData = o.optString("pathData").trim()
            if (id.isNotEmpty() && drawableName.isNotEmpty() && pathData.isNotEmpty()) {
                list.add(
                    LocalIconEntry(
                        id = id,
                        drawableName = drawableName,
                        fileName = fileName,
                        title = o.optString("title", id).trim(),
                        category = o.optString("category", "action").trim().lowercase(),
                        tags = tags,
                        viewportWidth = o.optInt("viewportWidth", 24).coerceIn(1, 512),
                        viewportHeight = o.optInt("viewportHeight", 24).coerceIn(1, 512),
                        pathData = pathData
                    )
                )
            }
        }
        cachedEntries = list
        return list
    }

    fun listCategories(): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        loadAll().forEach { entry ->
            counts[entry.category] = (counts[entry.category] ?: 0) + 1
        }
        return counts
    }

    fun browse(
        query: String = "",
        category: String? = null,
        offset: Int = 0,
        limit: Int = 40
    ): LocalIconBrowsePage {
        val all = loadAll()
        val categories = linkedMapOf<String, Int>()
        all.forEach { entry ->
            categories[entry.category] = (categories[entry.category] ?: 0) + 1
        }
        val cleanCat = category?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "all" }
        val tokens = query.trim().lowercase()
            .split(Regex("\\s+|,|;"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val matched = all.filter { entry ->
            val catMatch = cleanCat == null || entry.category == cleanCat
            if (!catMatch) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = buildString {
                append(entry.id.lowercase()).append(' ')
                append(entry.drawableName.lowercase()).append(' ')
                append(entry.title.lowercase()).append(' ')
                append(entry.category.lowercase()).append(' ')
                entry.tags.forEach { append(it.lowercase()).append(' ') }
            }
            tokens.all { haystack.contains(it) }
        }

        val safeOffset = offset.coerceAtLeast(0).coerceAtMost(matched.size)
        val safeLimit = limit.coerceIn(1, 150)
        val slice = matched.drop(safeOffset).take(safeLimit)
        return LocalIconBrowsePage(
            totalCatalogCount = all.size,
            totalMatchedCount = matched.size,
            offset = safeOffset,
            limit = safeLimit,
            hasMore = (safeOffset + slice.size) < matched.size,
            categories = categories,
            icons = slice
        )
    }

    fun findIcon(iconIdOrName: String): LocalIconEntry? {
        val raw = iconIdOrName.trim()
            .removePrefix("@drawable/")
            .removePrefix("R.drawable.")
            .removeSuffix(".xml")
            .trim()
            .lowercase()
        if (raw.isEmpty()) return null
        val all = loadAll()
        return all.firstOrNull {
            it.id.lowercase() == raw ||
                it.drawableName.lowercase() == raw ||
                it.id.removePrefix("ic_").lowercase() == raw
        }
    }

    fun readIconXml(iconIdOrName: String): String? {
        val entry = findIcon(iconIdOrName) ?: return null
        val localFile = localCatalogDir?.let { File(it, "icons/${entry.fileName}") }
        if (localFile != null && localFile.exists()) {
            return localFile.readText(Charsets.UTF_8)
        }
        val assetPath = "$ASSET_ROOT/icons/${entry.fileName}"
        val fromAssets = assets?.let { am ->
            runCatching {
                am.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
        if (!fromAssets.isNullOrBlank()) return fromAssets
        return buildFallbackVectorXml(entry, DEFAULT_FILL_COLOR)
    }

    fun addIconToProject(
        projectDir: File,
        iconIdOrName: String,
        targetName: String? = null,
        tintColor: String? = null,
        overwrite: Boolean = true
    ): AddedIconResult {
        val entry = findIcon(iconIdOrName)
            ?: throw IllegalArgumentException(
                "Icon '$iconIdOrName' not found in local icon repository. Call `app_browse_local_icons` to see available icons."
            )
        val sanitizedName = sanitizeDrawableResourceName(targetName ?: entry.drawableName)
        val rawXml = readIconXml(entry.id)
            ?: throw IllegalStateException("Icon XML asset missing for '${entry.id}'")

        val normalizedTint = normalizeHexColorOrNull(tintColor)
        if (!tintColor.isNullOrBlank() && normalizedTint == null) {
            throw IllegalArgumentException(
                "Invalid tint_color '$tintColor'. Use Android hex format like #FFFFFF, #FF6200EE, or #212121."
            )
        }

        val finalXml = if (normalizedTint != null) {
            applyTintColor(rawXml, normalizedTint)
        } else {
            rawXml
        }

        val drawableDir = File(projectDir, "app/src/main/res/drawable").apply { mkdirs() }
        val outFile = File(drawableDir, "$sanitizedName.xml")
        if (outFile.exists() && !overwrite) {
            throw IllegalStateException(
                "Drawable 'app/src/main/res/drawable/$sanitizedName.xml' already exists (set overwrite=true or choose another target_name)."
            )
        }
        val existed = outFile.exists()
        outFile.writeText(finalXml, Charsets.UTF_8)

        val relPath = "app/src/main/res/drawable/$sanitizedName.xml"
        return AddedIconResult(
            iconId = entry.id,
            title = entry.title,
            category = entry.category,
            drawableName = sanitizedName,
            relativePath = relPath,
            absolutePath = outFile.absolutePath,
            xmlReference = "@drawable/$sanitizedName",
            javaReference = "R.drawable.$sanitizedName",
            sizeBytes = outFile.length(),
            overwritten = existed,
            tintColor = normalizedTint
        )
    }

    fun addIconsToProject(
        projectDir: File,
        iconRequests: List<Triple<String, String?, String?>>,
        overwrite: Boolean = true
    ): List<AddedIconResult> {
        return iconRequests.map { (idOrName, customName, tint) ->
            addIconToProject(
                projectDir = projectDir,
                iconIdOrName = idOrName,
                targetName = customName,
                tintColor = tint,
                overwrite = overwrite
            )
        }
    }

    private fun readCatalogJson(): String? {
        val localFile = localCatalogDir?.let { File(it, "catalog.json") }
        if (localFile != null && localFile.exists()) {
            return localFile.readText(Charsets.UTF_8)
        }
        return assets?.let { am ->
            runCatching {
                am.open("$ASSET_ROOT/catalog.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
    }

    private fun applyTintColor(xml: String, hexColor: String): String {
        val fillRegex = Regex("""android:fillColor\s*=\s*"[^"]*"""")
        return if (fillRegex.containsMatchIn(xml)) {
            fillRegex.replace(xml, """android:fillColor="$hexColor"""")
        } else {
            xml.replaceFirst("<path", """<path android:fillColor="$hexColor"""")
        }
    }

    private fun buildFallbackVectorXml(entry: LocalIconEntry, fillColor: String): String =
        """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="${entry.viewportWidth}dp"
    android:height="${entry.viewportHeight}dp"
    android:viewportWidth="${entry.viewportWidth}"
    android:viewportHeight="${entry.viewportHeight}">
    <path
        android:fillColor="$fillColor"
        android:pathData="${entry.pathData}" />
</vector>
"""

    companion object {
        private const val ASSET_ROOT = "icon_catalog"
        private const val DEFAULT_FILL_COLOR = "#FF212121"

        fun sanitizeDrawableResourceName(rawName: String): String {
            var clean = rawName.trim()
                .removePrefix("@drawable/")
                .removePrefix("R.drawable.")
                .removeSuffix(".xml")
                .lowercase()
                .replace(Regex("[^a-z0-9_]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
            if (clean.isEmpty()) {
                throw IllegalArgumentException("Drawable resource name cannot be empty.")
            }
            if (!clean[0].isLetter()) {
                clean = "ic_$clean"
            }
            if (clean in JAVA_AND_ANDROID_RESERVED) {
                clean = "ic_$clean"
            }
            return clean.take(64)
        }

        fun normalizeHexColorOrNull(raw: String?): String? {
            val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val hex = if (s.startsWith("#")) s.substring(1) else s
            if (!hex.matches(Regex("^[0-9a-fA-F]+$"))) return null
            return when (hex.length) {
                3 -> "#FF${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}".uppercase()
                6 -> "#FF${hex.uppercase()}"
                8 -> "#${hex.uppercase()}"
                else -> null
            }
        }

        private val JAVA_AND_ANDROID_RESERVED = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null"
        )
    }
}
