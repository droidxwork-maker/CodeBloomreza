package com.example.appagent.dependency

import org.w3c.dom.Element
import java.io.File

/**
 * Generates clean ViewBinding Java classes (`<packageName>.databinding.<LayoutCamelCase>Binding`)
 * from layout XML files when `AppProjectConfig.viewBindingEnabled == true`.
 */
object ViewBindingGenerator {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val TOOLS_NS = "http://schemas.android.com/tools"

    private data class BoundViewField(
        val fieldName: String,
        val idName: String,
        val viewClass: String
    )

    fun generate(
        resDirsInPriority: List<File>,
        packageName: String,
        outputSrcDir: File
    ): Int {
        if (packageName.isBlank()) return 0

        // Deduplicate layouts by filename (last directory in list wins)
        val layoutsByName = LinkedHashMap<String, File>()
        resDirsInPriority.forEach { resDir ->
            if (!resDir.exists() || !resDir.isDirectory) return@forEach
            resDir.listFiles { f -> f.isDirectory && f.name.startsWith("layout") }
                ?.sortedBy { it.name }
                ?.forEach { layoutDir ->
                    layoutDir.listFiles { f -> f.isFile && f.extension.equals("xml", true) }
                        ?.forEach { xml ->
                            val base = xml.nameWithoutExtension
                            if (base.isNotBlank()) layoutsByName[base] = xml
                        }
                }
        }

        if (layoutsByName.isEmpty()) return 0

        val bindingPkg = "$packageName.databinding"
        val outPkgDir = File(outputSrcDir, bindingPkg.replace('.', '/')).apply { mkdirs() }
        var generated = 0

        layoutsByName.forEach { (layoutName, xmlFile) ->
            val doc = runCatching { XmlDomHelper.parse(xmlFile) }.getOrNull() ?: return@forEach
            val docRoot = doc.documentElement ?: return@forEach

            // Skip binding generation only if explicitly disabled via tools:viewBindingIgnore="true"
            val ignore = docRoot.getAttributeNS(TOOLS_NS, "viewBindingIgnore")
                .ifEmpty { docRoot.getAttribute("tools:viewBindingIgnore") }
            if (ignore.equals("true", ignoreCase = true)) return@forEach

            val effectiveRoot = if (docRoot.tagName == "layout") {
                findFirstNonDataChild(docRoot) ?: return@forEach
            } else {
                docRoot
            }

            val isMergeRoot = effectiveRoot.tagName == "merge"
            val rootViewType = if (isMergeRoot) "android.view.View" else resolveViewClassName(effectiveRoot.tagName)
            val fields = LinkedHashMap<String, BoundViewField>()
            collectBoundViews(effectiveRoot, fields, isRoot = true)

            val className = "${snakeToCamel(layoutName, capitalizeFirst = true)}Binding"
            val javaCode = buildBindingClassSource(
                bindingPkg = bindingPkg,
                appPackage = packageName,
                className = className,
                layoutResName = layoutName,
                rootViewType = rootViewType,
                isMergeRoot = isMergeRoot,
                fields = fields.values.toList()
            )
            File(outPkgDir, "$className.java").writeText(javaCode, Charsets.UTF_8)
            generated++
        }

        return generated
    }

    private fun findFirstNonDataChild(layoutElem: Element): Element? {
        val children = layoutElem.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && node.tagName != "data") return node
        }
        return null
    }

    private fun collectBoundViews(
        elem: Element,
        outFields: MutableMap<String, BoundViewField>,
        isRoot: Boolean
    ) {
        if (!isRoot) {
            val rawId = elem.getAttributeNS(ANDROID_NS, "id").ifEmpty { elem.getAttribute("android:id") }
            val idName = extractIdName(rawId)
            if (idName != null) {
                val fieldName = snakeToCamel(idName, capitalizeFirst = false)
                val viewClass = resolveViewClassName(elem.tagName)
                outFields.putIfAbsent(idName, BoundViewField(fieldName, idName, viewClass))
            }
        }
        val children = elem.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                collectBoundViews(child, outFields, isRoot = false)
            }
        }
    }

    private fun extractIdName(rawId: String): String? {
        val trimmed = rawId.trim()
        return when {
            trimmed.startsWith("@+id/") -> trimmed.removePrefix("@+id/").takeIf { it.isNotBlank() }
            trimmed.startsWith("@id/") -> trimmed.removePrefix("@id/").takeIf { it.isNotBlank() }
            else -> null
        }
    }

    private fun resolveViewClassName(tagName: String): String = when {
        '.' in tagName -> tagName
        tagName == "View" || tagName == "ViewStub" || tagName == "ViewGroup" || tagName == "SurfaceView" ||
            tagName == "TextureView" -> "android.view.$tagName"
        tagName == "WebView" -> "android.webkit.WebView"
        tagName == "include" || tagName == "fragment" || tagName == "FragmentContainerView" -> "android.view.View"
        else -> "android.widget.$tagName"
    }

    private fun snakeToCamel(raw: String, capitalizeFirst: Boolean): String {
        val parts = raw.split('_', '-', '.').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return if (capitalizeFirst) "View" else "view"
        val sb = StringBuilder()
        parts.forEachIndexed { idx, part ->
            val seg = if (idx == 0 && !capitalizeFirst) {
                part.replaceFirstChar { it.lowercaseChar() }
            } else {
                part.replaceFirstChar { it.uppercaseChar() }
            }
            sb.append(seg)
        }
        return sb.toString()
    }

    private fun buildBindingClassSource(
        bindingPkg: String,
        appPackage: String,
        className: String,
        layoutResName: String,
        rootViewType: String,
        isMergeRoot: Boolean,
        fields: List<BoundViewField>
    ): String = buildString {
        appendLine("/* AUTO-GENERATED VIEW BINDING CLASS */")
        appendLine("package $bindingPkg;")
        appendLine()
        appendLine("import android.view.LayoutInflater;")
        appendLine("import android.view.View;")
        appendLine("import android.view.ViewGroup;")
        appendLine("import $appPackage.R;")
        appendLine()
        appendLine("public final class $className {")
        appendLine("    private final $rootViewType rootView;")
        fields.forEach { f ->
            appendLine("    public final ${f.viewClass} ${f.fieldName};")
        }
        appendLine()
        append("    private $className($rootViewType rootView")
        fields.forEach { f -> append(", ${f.viewClass} ${f.fieldName}") }
        appendLine(") {")
        appendLine("        this.rootView = rootView;")
        fields.forEach { f ->
            appendLine("        this.${f.fieldName} = ${f.fieldName};")
        }
        appendLine("    }")
        appendLine()
        appendLine("    public $rootViewType getRoot() {")
        appendLine("        return rootView;")
        appendLine("    }")
        appendLine()

        if (isMergeRoot) {
            appendLine("    public static $className inflate(LayoutInflater inflater, ViewGroup parent) {")
            appendLine("        if (parent == null) {")
            appendLine("            throw new NullPointerException(\"parent\");")
            appendLine("        }")
            appendLine("        inflater.inflate(R.layout.$layoutResName, parent);")
            appendLine("        return bind(parent);")
            appendLine("    }")
        } else {
            appendLine("    public static $className inflate(LayoutInflater inflater) {")
            appendLine("        return inflate(inflater, null, false);")
            appendLine("    }")
            appendLine()
            appendLine("    public static $className inflate(LayoutInflater inflater, ViewGroup parent, boolean attachToParent) {")
            appendLine("        View root = inflater.inflate(R.layout.$layoutResName, parent, false);")
            appendLine("        if (attachToParent && parent != null) {")
            appendLine("            parent.addView(root);")
            appendLine("        }")
            appendLine("        return bind(root);")
            appendLine("    }")
        }
        appendLine()
        appendLine("    public static $className bind(View rootView) {")
        if (fields.isEmpty()) {
            appendLine("        return new $className(($rootViewType) rootView);")
        } else {
            fields.forEach { f ->
                appendLine("        ${f.viewClass} ${f.fieldName} = (${f.viewClass}) rootView.findViewById(R.id.${f.idName});")
                appendLine("        if (${f.fieldName} == null) {")
                appendLine("            throw new NullPointerException(\"Missing required view with ID: \" + rootView.getResources().getResourceName(R.id.${f.idName}));")
                appendLine("        }")
            }
            val argList = (listOf("($rootViewType) rootView") + fields.map { it.fieldName }).joinToString(", ")
            appendLine("        return new $className($argList);")
        }
        appendLine("    }")
        appendLine("}")
    }
}
