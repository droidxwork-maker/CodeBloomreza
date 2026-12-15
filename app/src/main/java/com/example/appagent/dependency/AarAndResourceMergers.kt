package com.example.appagent.dependency

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.StringWriter
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

data class ExtractedAar(
    val coordinate: String,
    val packageName: String,
    val extractDir: File,
    val classesJars: List<File>,
    val resDir: File?,
    val assetsDir: File?,
    val jniDir: File?,
    val manifestFile: File?,
    val rTxtFile: File?,
    val proguardFile: File?,
    val proguardFiles: List<File> = listOfNotNull(proguardFile)
)

object AarExtractor {
    fun extract(aarFile: File, outputDir: File, coordinate: String): ExtractedAar {
        val signature = "${coordinate}|${aarFile.length()}|${sha256Prefix(aarFile)}"
        val marker = File(outputDir, ".extracted.ok")
        val alreadyExtracted = marker.exists() && runCatching { marker.readText(Charsets.UTF_8) }.getOrNull() == signature

        if (!alreadyExtracted) {
            outputDir.deleteRecursively()
            outputDir.mkdirs()
            val canonicalOut = outputDir.canonicalPath
            ZipInputStream(FileInputStream(aarFile)).use { zis ->
                var entry = zis.nextEntry
                val buf = ByteArray(16 * 1024)
                while (entry != null) {
                    val dest = File(outputDir, entry.name)
                    if (!dest.canonicalPath.startsWith(canonicalOut + File.separator) &&
                        dest.canonicalPath != canonicalOut
                    ) {
                        throw SecurityException("Zip slip detected in AAR: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                    } else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { fos ->
                            var read: Int
                            while (zis.read(buf).also { read = it } != -1) {
                                fos.write(buf, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            marker.writeText(signature, Charsets.UTF_8)
        }

        val classesJars = mutableListOf<File>()
        val mainClassesJar = File(outputDir, "classes.jar")
        if (mainClassesJar.exists() && mainClassesJar.length() > 0) classesJars.add(mainClassesJar)
        val libsDir = File(outputDir, "libs")
        if (libsDir.exists() && libsDir.isDirectory) {
            libsDir.listFiles { f -> f.isFile && f.extension.equals("jar", true) }
                ?.sortedBy { it.name }
                ?.forEach { classesJars.add(it) }
        }

        val manifestFile = File(outputDir, "AndroidManifest.xml").takeIf { it.exists() }
        val pkgName = manifestFile?.let { readManifestPackage(it) }.orEmpty()
        val resDir = File(outputDir, "res").takeIf { it.exists() && it.isDirectory }
        val assetsDir = File(outputDir, "assets").takeIf { it.exists() && it.isDirectory }
        val jniDir = File(outputDir, "jni").takeIf { it.exists() && it.isDirectory }
        val rTxtFile = File(outputDir, "R.txt").takeIf { it.exists() && it.length() > 0 }

        val proguardList = mutableListOf<File>()
        listOf("proguard.txt", "consumer-proguard.txt", "consumer-rules.pro").forEach { name ->
            File(outputDir, name).takeIf { it.exists() && it.length() > 0 }?.let { proguardList.add(it) }
        }
        File(outputDir, "proguard").takeIf { it.exists() && it.isDirectory }?.walkTopDown()
            ?.filter { it.isFile && it.length() > 0 }
            ?.forEach { proguardList.add(it) }

        return ExtractedAar(
            coordinate = coordinate,
            packageName = pkgName,
            extractDir = outputDir,
            classesJars = classesJars,
            resDir = resDir,
            assetsDir = assetsDir,
            jniDir = jniDir,
            manifestFile = manifestFile,
            rTxtFile = rTxtFile,
            proguardFile = proguardList.firstOrNull(),
            proguardFiles = proguardList.distinctBy { it.absolutePath }
        )
    }

    fun readManifestPackage(manifestFile: File): String {
        return runCatching {
            val doc = XmlDomHelper.parse(manifestFile)
            doc.documentElement.getAttribute("package").trim()
        }.getOrDefault("")
    }

    private fun sha256Prefix(file: File): String = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                md.update(buf, 0, read)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }.take(16)
    }.getOrDefault("0")
}

object LibraryRGeneratorV3 {
    private val JAVA_KEYWORDS = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
        "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
        "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
        "interface", "long", "native", "new", "package", "private", "protected", "public",
        "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
        "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null"
    )

    private val PACKAGE_REGEX = Regex("""^[a-zA-Z_][a-zA-Z0-9_]*(\.[a-zA-Z_][a-zA-Z0-9_]*)*$""")

    private data class RSymbol(
        val type: String,
        val name: String,
        val value: String,
        val isArray: Boolean
    )

    fun generateForLibraries(
        appRJavaDir: File,
        appPackageName: String,
        libraries: List<ExtractedAar>,
        outputSrcDir: File
    ): Int {
        val appValues = parseRJavaIds(appRJavaDir, appPackageName)
        var generatedFiles = 0
        val byPackage = libraries
            .filter { it.packageName.isNotBlank() && it.packageName != appPackageName && isValidPackage(it.packageName) }
            .groupBy { it.packageName }

        byPackage.forEach { (pkg, aars) ->
            val byType = LinkedHashMap<String, LinkedHashMap<String, RSymbol>>()
            aars.forEach { aar ->
                val rTxt = aar.rTxtFile ?: return@forEach
                rTxt.readLines(Charsets.UTF_8).forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty()) return@forEach
                    val parts = line.split(Regex("\\s+"), limit = 4)
                    if (parts.size < 4) return@forEach
                    val javaType = parts[0]
                    val resType = parts[1]
                    val rawSymName = parts[2]
                    var symName = sanitizeIdentifier(rawSymName)
                    val rawVal = parts[3]

                    val typeMap = byType.getOrPut(resType) { LinkedHashMap() }
                    val newSym = if (javaType == "int[]") {
                        val resolvedArray = resolveStyleableArray(rawVal, rawSymName, appValues)
                        RSymbol(resType, symName, resolvedArray, true)
                    } else if (javaType == "int") {
                        val resolved = resolveScalarValue(resType, rawSymName, rawVal, appValues)
                        RSymbol(resType, symName, resolved, false)
                    } else {
                        return@forEach
                    }

                    val existing = typeMap[symName]
                    if (existing != null && existing.value != newSym.value && existing.isArray == newSym.isArray) {
                        var suffix = 2
                        while (typeMap.containsKey("${symName}_$suffix")) suffix++
                        val uniqueName = "${symName}_$suffix"
                        typeMap[uniqueName] = newSym.copy(name = uniqueName)
                    } else {
                        typeMap[symName] = newSym
                    }
                }
            }

            if (byType.isNotEmpty()) {
                writeLibraryRJava(outputSrcDir, pkg, byType)
                generatedFiles++
            }
        }
        return generatedFiles
    }

    internal fun isValidPackage(pkg: String): Boolean = PACKAGE_REGEX.matches(pkg.trim())

    /**
     * Parses R.java with balanced brace awareness so nested `int[] ActionBar = { ... };` initializers
     * inside `public static final class styleable { ... }` never truncate remaining classes/fields.
     */
    internal fun parseRJavaIds(rJavaRoot: File, appPkg: String): Map<String, String> {
        val map = HashMap<String, String>()
        val rFile = File(rJavaRoot, "${appPkg.replace('.', '/')}/R.java")
        if (!rFile.exists()) return map
        val content = runCatching { rFile.readText(Charsets.UTF_8) }.getOrNull() ?: return map

        val classHeaderRegex = Regex("""public\s+static\s+(?:final\s+)?class\s+(\w+)\s*\{""")
        val fieldRegex = Regex("""public\s+static\s+(?:final\s+)?int\s+(\w+)\s*=\s*(0x[0-9a-fA-F]+|-?\d+)\s*;""")
        val arrRegex = Regex("""public\s+static\s+(?:final\s+)?int\[\]\s+(\w+)\s*=\s*\{([^}]*)\}\s*;""")

        for (match in classHeaderRegex.findAll(content)) {
            val resType = match.groupValues[1]
            val bodyStart = match.range.last + 1
            var depth = 1
            var idx = bodyStart
            var inString = false
            while (idx < content.length && depth > 0) {
                val c = content[idx]
                if (c == '"' && (idx == 0 || content[idx - 1] != '\\')) {
                    inString = !inString
                } else if (!inString) {
                    if (c == '{') depth++
                    else if (c == '}') depth--
                }
                idx++
            }
            val bodyEnd = if (depth == 0) idx - 1 else content.length
            val body = content.substring(bodyStart, bodyEnd)

            fieldRegex.findAll(body).forEach { fm ->
                map["$resType:${fm.groupValues[1]}"] = fm.groupValues[2]
            }
            arrRegex.findAll(body).forEach { am ->
                map["$resType[]:${am.groupValues[1]}"] = "{${am.groupValues[2].trim()}}"
            }
        }
        return map
    }

    private fun resolveScalarValue(
        resType: String,
        symName: String,
        fallback: String,
        appValues: Map<String, String>
    ): String {
        appValues["$resType:$symName"]?.let { return it }
        val sanitized = sanitizeIdentifier(symName)
        appValues["$resType:$sanitized"]?.let { return it }
        if (resType == "styleable") {
            // Try progressively trimming prefixes `Prefix_Sub_attr` -> match exact styleable entry if underscored
            var pos = symName.indexOf('_')
            while (pos > 0) {
                val suffixAttr = symName.substring(pos + 1)
                appValues["attr:$suffixAttr"]?.let { return it }
                pos = symName.indexOf('_', pos + 1)
            }
        }
        return fallback
    }

    private fun resolveStyleableArray(
        rawArray: String,
        symName: String,
        appValues: Map<String, String>
    ): String {
        appValues["styleable[]:$symName"]?.let { return it }
        val sanitized = sanitizeIdentifier(symName)
        appValues["styleable[]:$sanitized"]?.let { return it }
        val trimmed = rawArray.trim()
        if (!trimmed.startsWith("{")) return rawArray
        // Re-map any symbolic `styleable:` or `attr:` tokens if present inside `{ ... }`
        val inner = trimmed.removePrefix("{").removeSuffix("}").trim()
        if (inner.isEmpty()) return "{}"
        val parts = inner.split(",").map { token ->
            val t = token.trim()
            if (t.startsWith("0x") || t.toIntOrNull() != null) t else appValues["attr:$t"] ?: "0"
        }
        return "{${parts.joinToString(", ")}}"
    }

    private fun sanitizeIdentifier(raw: String): String {
        val cleaned = raw.replace('.', '_').replace('-', '_')
        return when {
            cleaned.isEmpty() -> "_sym"
            cleaned in JAVA_KEYWORDS -> "${cleaned}_"
            cleaned[0].isDigit() -> "_$cleaned"
            else -> cleaned
        }
    }

    private fun writeLibraryRJava(
        outputSrcDir: File,
        pkg: String,
        byType: Map<String, Map<String, RSymbol>>
    ) {
        val outFile = File(outputSrcDir, "${pkg.replace('.', '/')}/R.java")
        outFile.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.appendLine("/* AUTO-GENERATED LIBRARY R CLASS (non-final) */")
        sb.appendLine("package $pkg;")
        sb.appendLine()
        sb.appendLine("public final class R {")
        byType.forEach { (resType, syms) ->
            sb.appendLine("    public static final class ${sanitizeIdentifier(resType)} {")
            syms.values.forEach { sym ->
                if (sym.isArray) {
                    sb.appendLine("        public static int[] ${sym.name} = ${sym.value};")
                } else {
                    sb.appendLine("        public static int ${sym.name} = ${sym.value};")
                }
            }
            sb.appendLine("    }")
        }
        sb.appendLine("}")
        outFile.writeText(sb.toString(), Charsets.UTF_8)
    }
}

object XmlDomHelper {
    fun parse(file: File): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
        }
        return factory.newDocumentBuilder().parse(file)
    }

    fun newDocument(): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().newDocument()
    }

    fun write(doc: Document, target: File) {
        target.parentFile?.mkdirs()
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.STANDALONE, "no")
            setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4")
        }
        val sw = StringWriter()
        transformer.transform(DOMSource(doc), StreamResult(sw))
        val normalized = sw.toString()
            .replace(Regex("""<\?xml[^?]*\?>\s*"""), "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        target.writeText(normalized, Charsets.UTF_8)
    }

    /**
     * Recursively removes all `tools:*` attributes and `<tools:...>` elements from a DOM subtree
     * before passing manifests/resources to AAPT2.
     */
    fun stripToolsNamespace(element: Element) {
        val toRemoveAttrs = mutableListOf<String>()
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val ns = attr.namespaceURI
            val qname = attr.nodeName
            if (ns == "http://schemas.android.com/tools" ||
                qname.startsWith("tools:") ||
                qname == "xmlns:tools"
            ) {
                toRemoveAttrs.add(qname)
            }
        }
        toRemoveAttrs.forEach { qn ->
            element.removeAttribute(qn)
            val local = qn.substringAfter(':')
            element.removeAttributeNS("http://schemas.android.com/tools", local)
        }

        val childElements = mutableListOf<Element>()
        val children = element.childNodes
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c is Element) childElements.add(c)
        }
        childElements.forEach { child ->
            if (child.namespaceURI == "http://schemas.android.com/tools" || child.tagName.startsWith("tools:")) {
                element.removeChild(child)
            } else {
                stripToolsNamespace(child)
            }
        }
    }
}

object ExportedAttributeEnforcer {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private val COMPONENT_TAGS = setOf("activity", "activity-alias", "service", "receiver", "provider")

    fun enforce(doc: Document, targetSdk: Int) {
        if (targetSdk < 31) return
        val app = findFirstChild(doc.documentElement, "application") ?: return
        val children = app.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node !is Element || node.tagName !in COMPONENT_TAGS) continue
            val hasExported = node.hasAttributeNS(ANDROID_NS, "exported") || node.hasAttribute("android:exported")
            if (hasExported) continue
            if (node.tagName == "provider") {
                node.setAttributeNS(ANDROID_NS, "android:exported", "false")
                continue
            }
            val filters = childElements(node, "intent-filter")
            if (filters.isNotEmpty()) {
                val isLauncher = filters.any { hasMainLauncher(it) }
                node.setAttributeNS(ANDROID_NS, "android:exported", if (isLauncher) "true" else "false")
            }
        }
    }

    private fun hasMainLauncher(intentFilter: Element): Boolean {
        var hasMain = false
        var hasLauncher = false
        childElements(intentFilter, "action").forEach { a ->
            val name = a.getAttributeNS(ANDROID_NS, "name").ifEmpty { a.getAttribute("android:name") }
            if (name == "android.intent.action.MAIN") hasMain = true
        }
        childElements(intentFilter, "category").forEach { c ->
            val name = c.getAttributeNS(ANDROID_NS, "name").ifEmpty { c.getAttribute("android:name") }
            if (name == "android.intent.category.LAUNCHER") hasLauncher = true
        }
        return hasMain && hasLauncher
    }

    private fun findFirstChild(parent: Element, tag: String): Element? {
        val list = parent.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n is Element && n.tagName == tag) return n
        }
        return null
    }

    private fun childElements(parent: Element, tag: String): List<Element> {
        val out = mutableListOf<Element>()
        val list = parent.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n is Element && n.tagName == tag) out.add(n)
        }
        return out
    }
}

object ManifestMergerV2 {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val TOOLS_NS = "http://schemas.android.com/tools"

    fun merge(
        appManifest: File,
        libraryManifests: List<File>,
        outputManifest: File,
        packageName: String,
        minSdk: Int,
        targetSdk: Int,
        versionCode: Int,
        versionName: String
    ) {
        val appDoc = XmlDomHelper.parse(appManifest)
        val root = appDoc.documentElement
        root.setAttribute("package", packageName)
        if (!root.hasAttribute("xmlns:android")) {
            root.setAttribute("xmlns:android", ANDROID_NS)
        }
        root.setAttributeNS(ANDROID_NS, "android:versionCode", versionCode.toString())
        root.setAttributeNS(ANDROID_NS, "android:versionName", versionName)

        // Ensure uses-sdk matches build settings
        val existingSdk = directChildElements(root, "uses-sdk").firstOrNull()
        val sdkElem = existingSdk ?: appDoc.createElement("uses-sdk").also {
            root.insertBefore(it, root.firstChild)
        }
        sdkElem.setAttributeNS(ANDROID_NS, "android:minSdkVersion", minSdk.toString())
        sdkElem.setAttributeNS(ANDROID_NS, "android:targetSdkVersion", targetSdk.toString())

        val appElem = directChildElements(root, "application").firstOrNull()
            ?: appDoc.createElement("application").also { root.appendChild(it) }

        expandRelativeNames(appElem, packageName)

        val seenPermissions = directChildElements(root, "uses-permission")
            .mapNotNull { attrName(it) }
            .toMutableSet()
        val seenSdk23Permissions = directChildElements(root, "uses-permission-sdk-23")
            .mapNotNull { attrName(it) }
            .toMutableSet()
        val seenFeatures = directChildElements(root, "uses-feature")
            .mapNotNull { attrName(it) ?: it.getAttributeNS(ANDROID_NS, "glEsVersion").ifEmpty { it.getAttribute("android:glEsVersion") } }
            .toMutableSet()
        val existingComponents = indexComponents(appElem)

        libraryManifests.forEach { libFile ->
            if (!libFile.exists()) return@forEach
            val libDoc = runCatching { XmlDomHelper.parse(libFile) }.getOrNull() ?: return@forEach
            val libRoot = libDoc.documentElement
            val libPkg = libRoot.getAttribute("package").ifBlank { packageName }

            // Collect additional non-tools namespace declarations (e.g. xmlns:dist)
            val libRootAttrs = libRoot.attributes
            for (i in 0 until libRootAttrs.length) {
                val a = libRootAttrs.item(i)
                if (a.nodeName.startsWith("xmlns:") && a.nodeName != "xmlns:tools" && !root.hasAttribute(a.nodeName)) {
                    root.setAttribute(a.nodeName, a.nodeValue)
                }
            }

            // Merge top-level permissions, features, and queries
            directChildElements(libRoot, "uses-permission").forEach { perm ->
                val name = attrName(perm)
                if (!name.isNullOrBlank() && seenPermissions.add(name)) {
                    val imported = appDoc.importNode(perm, true) as Element
                    replacePlaceholders(imported, packageName)
                    root.insertBefore(imported, appElem)
                }
            }
            directChildElements(libRoot, "uses-permission-sdk-23").forEach { perm ->
                val name = attrName(perm)
                if (!name.isNullOrBlank() && seenSdk23Permissions.add(name)) {
                    val imported = appDoc.importNode(perm, true) as Element
                    replacePlaceholders(imported, packageName)
                    root.insertBefore(imported, appElem)
                }
            }
            directChildElements(libRoot, "uses-feature").forEach { feat ->
                val fKey = attrName(feat)
                    ?: feat.getAttributeNS(ANDROID_NS, "glEsVersion").ifEmpty { feat.getAttribute("android:glEsVersion") }
                if (fKey.isNotBlank() && seenFeatures.add(fKey)) {
                    val imported = appDoc.importNode(feat, true) as Element
                    replacePlaceholders(imported, packageName)
                    root.insertBefore(imported, appElem)
                }
            }
            directChildElements(libRoot, "queries").forEach { q ->
                val imported = appDoc.importNode(q, true) as Element
                replacePlaceholders(imported, packageName)
                root.insertBefore(imported, appElem)
            }

            // Merge <application> attributes (library fills in attributes app didn't define, e.g., appComponentFactory)
            val libApp = directChildElements(libRoot, "application").firstOrNull() ?: return@forEach
            val libAppAttrs = libApp.attributes
            for (i in 0 until libAppAttrs.length) {
                val a = libAppAttrs.item(i)
                val ns = a.namespaceURI
                val local = a.localName ?: a.nodeName.substringAfter(':')
                val qname = a.nodeName
                if (ns == TOOLS_NS || qname.startsWith("tools:")) continue
                val alreadySet = if (ns != null) appElem.hasAttributeNS(ns, local) else appElem.hasAttribute(qname)
                if (!alreadySet) {
                    val replacedVal = a.nodeValue
                        ?.replace("\${applicationId}", packageName)
                        ?.replace("\${packageName}", packageName)
                        ?: continue
                    if (ns != null) appElem.setAttributeNS(ns, qname, replacedVal) else appElem.setAttribute(qname, replacedVal)
                }
            }

            expandRelativeNames(libApp, libPkg)

            val children = libApp.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node !is Element) continue
                val toolsNode = node.getAttributeNS(TOOLS_NS, "node").ifEmpty { node.getAttribute("tools:node") }
                val key = componentKey(node)
                val existing = existingComponents[key]

                if (toolsNode == "remove") {
                    if (existing != null) {
                        appElem.removeChild(existing)
                        existingComponents.remove(key)
                    }
                    continue
                }

                if (existing != null) {
                    if (toolsNode == "replace") {
                        val imported = appDoc.importNode(node, true) as Element
                        replacePlaceholders(imported, packageName)
                        appElem.replaceChild(imported, existing)
                        existingComponents[key] = imported
                    } else {
                        mergeComponentChildrenAndMissingAttrs(appDoc, existing, node, packageName)
                    }
                    continue
                }

                val imported = appDoc.importNode(node, true) as Element
                replacePlaceholders(imported, packageName)
                appElem.appendChild(imported)
                existingComponents[key] = imported
            }
        }

        // Remove ProcessLifecycleInitializer meta-data if androidx.startup.InitializationProvider is absent
        val hasInitProvider = directChildElements(appElem, "provider").any {
            attrName(it) == "androidx.startup.InitializationProvider"
        }
        if (!hasInitProvider) {
            directChildElements(appElem, "meta-data")
                .filter { attrName(it)?.contains("ProcessLifecycleInitializer") == true }
                .forEach { appElem.removeChild(it) }
        }

        replacePlaceholders(root, packageName)
        ExportedAttributeEnforcer.enforce(appDoc, targetSdk)
        XmlDomHelper.stripToolsNamespace(root)
        XmlDomHelper.write(appDoc, outputManifest)
    }

    private fun mergeComponentChildrenAndMissingAttrs(
        appDoc: Document,
        target: Element,
        source: Element,
        packageName: String
    ) {
        val srcAttrs = source.attributes
        for (i in 0 until srcAttrs.length) {
            val a = srcAttrs.item(i)
            val ns = a.namespaceURI
            val local = a.localName ?: a.nodeName.substringAfter(':')
            val qname = a.nodeName
            if (ns == TOOLS_NS || qname.startsWith("tools:")) continue
            val has = if (ns != null) target.hasAttributeNS(ns, local) else target.hasAttribute(qname)
            if (!has) {
                val valReplaced = a.nodeValue
                    ?.replace("\${applicationId}", packageName)
                    ?.replace("\${packageName}", packageName)
                    ?: continue
                if (ns != null) target.setAttributeNS(ns, qname, valReplaced) else target.setAttribute(qname, valReplaced)
            }
        }
        val existingChildKeys = indexComponents(target).keys.toMutableSet()
        val srcChildren = source.childNodes
        for (i in 0 until srcChildren.length) {
            val sc = srcChildren.item(i)
            if (sc !is Element) continue
            val scKey = componentKey(sc)
            if (existingChildKeys.add(scKey)) {
                val imported = appDoc.importNode(sc, true) as Element
                replacePlaceholders(imported, packageName)
                target.appendChild(imported)
            }
        }
    }

    private fun expandRelativeNames(container: Element, pkg: String) {
        val list = container.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n !is Element) continue
            val raw = n.getAttributeNS(ANDROID_NS, "name").ifEmpty { n.getAttribute("android:name") }
            if (raw.startsWith(".") && pkg.isNotBlank()) {
                n.setAttributeNS(ANDROID_NS, "android:name", "$pkg$raw")
            }
        }
    }

    private fun replacePlaceholders(element: Element, pkg: String) {
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val v = attr.nodeValue ?: continue
            if (v.contains("\${applicationId}") || v.contains("\${packageName}")) {
                attr.nodeValue = v.replace("\${applicationId}", pkg).replace("\${packageName}", pkg)
            }
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c is Element) replacePlaceholders(c, pkg)
        }
    }

    private fun indexComponents(container: Element): LinkedHashMap<String, Element> {
        val map = LinkedHashMap<String, Element>()
        val list = container.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n is Element) {
                map[componentKey(n)] = n
            }
        }
        return map
    }

    private fun componentKey(e: Element): String {
        val name = attrName(e)
        return if (name != null) "${e.tagName}:$name" else "${e.tagName}:${e.textContent.trim().hashCode()}"
    }

    private fun attrName(e: Element): String? =
        e.getAttributeNS(ANDROID_NS, "name").ifEmpty { e.getAttribute("android:name") }.takeIf { it.isNotEmpty() }

    private fun directChildElements(parent: Element, tag: String): List<Element> {
        val list = mutableListOf<Element>()
        val cn = parent.childNodes
        for (i in 0 until cn.length) {
            val n = cn.item(i)
            if (n is Element && n.tagName == tag) list.add(n)
        }
        return list
    }
}

object StyleThemeMerger {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val TOOLS_NS = "http://schemas.android.com/tools"

    /**
     * Merges duplicate <style>, <declare-styleable>, and <resources> item definitions inside values* folders
     * in priority order (libraries first, app last), preserving XML namespaces (xmlns:android, xmlns:app, ...)
     * and stripping tools:* attributes so AAPT2 compiles seamlessly.
     */
    fun mergeAll(resDirsInOrder: List<File>, outputResDir: File) {
        outputResDir.mkdirs()
        val valuesQualifiers = linkedSetOf<String>()
        resDirsInOrder.forEach { dir ->
            dir.listFiles { f -> f.isDirectory && f.name.startsWith("values") }
                ?.forEach { valuesQualifiers.add(it.name) }
        }

        valuesQualifiers.forEach { qual ->
            val mergedResources = LinkedHashMap<String, Element>()
            val mergedStyles = LinkedHashMap<String, Element>()
            val mergedStyleables = LinkedHashMap<String, Element>()
            val collectedNamespaces = LinkedHashMap<String, String>()
            collectedNamespaces["xmlns:android"] = ANDROID_NS

            val outValuesDir = File(outputResDir, qual).apply { mkdirs() }
            val targetDoc = XmlDomHelper.newDocument()
            val rootResources = targetDoc.createElement("resources")
            targetDoc.appendChild(rootResources)

            resDirsInOrder.forEach { resDir ->
                val qualDir = File(resDir, qual)
                if (!qualDir.exists() || !qualDir.isDirectory) return@forEach
                qualDir.listFiles { f -> f.isFile && f.extension.equals("xml", true) }
                    ?.sortedBy { it.name }
                    ?.forEach { xmlFile ->
                        val doc = runCatching { XmlDomHelper.parse(xmlFile) }.getOrNull() ?: return@forEach
                        val docRoot = doc.documentElement
                        val rootAttrs = docRoot.attributes
                        for (i in 0 until rootAttrs.length) {
                            val a = rootAttrs.item(i)
                            if (a.nodeName.startsWith("xmlns:") && a.nodeName != "xmlns:tools") {
                                collectedNamespaces.putIfAbsent(a.nodeName, a.nodeValue)
                            }
                        }

                        val children = docRoot.childNodes
                        for (i in 0 until children.length) {
                            val node = children.item(i)
                            if (node !is Element) continue
                            val tag = node.tagName
                            val name = node.getAttribute("name")
                            when {
                                tag == "eat-comment" || tag == "skip" -> Unit
                                tag == "style" && name.isNotBlank() -> {
                                    val importedStyle = (targetDoc.importNode(node, true) as Element).also {
                                        XmlDomHelper.stripToolsNamespace(it)
                                    }
                                    val existing = mergedStyles[name]
                                    if (existing == null) {
                                        mergedStyles[name] = importedStyle
                                    } else {
                                        val parentAttr = importedStyle.getAttribute("parent")
                                        if (importedStyle.hasAttribute("parent")) {
                                            if (parentAttr.isNotBlank()) existing.setAttribute("parent", parentAttr)
                                            else existing.removeAttribute("parent")
                                        }
                                        val items = importedStyle.childNodes
                                        for (j in 0 until items.length) {
                                            val item = items.item(j)
                                            if (item is Element && item.tagName == "item") {
                                                val itemName = item.getAttribute("name")
                                                replaceOrAppendChildByAttr(existing, targetDoc, item, "item", "name", itemName)
                                            }
                                        }
                                    }
                                }
                                tag == "declare-styleable" && name.isNotBlank() -> {
                                    val importedStyleable = (targetDoc.importNode(node, true) as Element).also {
                                        XmlDomHelper.stripToolsNamespace(it)
                                    }
                                    val existing = mergedStyleables[name]
                                    if (existing == null) {
                                        mergedStyleables[name] = importedStyleable
                                    } else {
                                        val attrs = importedStyleable.childNodes
                                        for (j in 0 until attrs.length) {
                                            val attrNode = attrs.item(j)
                                            if (attrNode is Element && attrNode.tagName == "attr") {
                                                val attrName = attrNode.getAttribute("name")
                                                replaceOrAppendChildByAttr(existing, targetDoc, attrNode, "attr", "name", attrName)
                                            }
                                        }
                                    }
                                }
                                name.isNotBlank() -> {
                                    val key = if (tag == "item") {
                                        val itemType = node.getAttribute("type").ifBlank { "item" }
                                        "item:$itemType:$name"
                                    } else {
                                        "$tag:$name"
                                    }
                                    val imported = (targetDoc.importNode(node, true) as Element).also {
                                        XmlDomHelper.stripToolsNamespace(it)
                                    }
                                    mergedResources[key] = imported
                                }
                            }
                        }
                    }
            }

            collectedNamespaces.forEach { (k, v) -> rootResources.setAttribute(k, v) }
            mergedResources.values.forEach { rootResources.appendChild(it) }
            mergedStyles.values.forEach { rootResources.appendChild(it) }
            mergedStyleables.values.forEach { rootResources.appendChild(it) }
            if (rootResources.hasChildNodes()) {
                XmlDomHelper.write(targetDoc, File(outValuesDir, "values.xml"))
            }
        }
    }

    private fun replaceOrAppendChildByAttr(
        parent: Element,
        doc: Document,
        newChild: Element,
        tagName: String,
        attrName: String,
        attrVal: String
    ) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val existing = children.item(i)
            if (existing is Element && existing.tagName == tagName && existing.getAttribute(attrName) == attrVal) {
                parent.replaceChild(doc.importNode(newChild, true), existing)
                return
            }
        }
        parent.appendChild(doc.importNode(newChild, true))
    }
}

object ResourceQualifierMerger {
    /**
     * Merges values* via StyleThemeMerger and copies non-values resource folders
     * in priority order (libraries first, app last). Also resolves conflicting base-name extensions
     * (e.g. foo.png overridden by foo.xml in the same qualifier folder) cleanly.
     */
    fun merge(resDirsInOrder: List<File>, outputResDir: File) {
        outputResDir.deleteRecursively()
        outputResDir.mkdirs()

        StyleThemeMerger.mergeAll(resDirsInOrder, outputResDir)

        resDirsInOrder.forEach { resDir ->
            if (!resDir.exists() || !resDir.isDirectory) return@forEach
            resDir.listFiles { f -> f.isDirectory && !f.name.startsWith("values") }
                ?.forEach { folder ->
                    val destFolder = File(outputResDir, folder.name).apply { mkdirs() }
                    folder.listFiles { f -> f.isFile }?.forEach { file ->
                        // Remove any prior file sharing the same resource base name in the qualifier folder
                        // (e.g., library ic_logo.png replaced by app ic_logo.xml) except 9-patch suffix differentiation
                        val base = resourceBaseName(file.name)
                        destFolder.listFiles { existing ->
                            existing.isFile && existing.name != file.name && resourceBaseName(existing.name) == base
                        }?.forEach { it.delete() }

                        val destFile = File(destFolder, file.name)
                        file.copyTo(destFile, overwrite = true)
                    }
                }
        }
    }

    private fun resourceBaseName(fileName: String): String =
        if (fileName.endsWith(".9.png", ignoreCase = true)) {
            fileName.dropLast(6)
        } else {
            fileName.substringBeforeLast('.')
        }
}

object AssetsMerger {
    fun merge(assetsDirsInOrder: List<File>, outputAssetsDir: File) {
        outputAssetsDir.deleteRecursively()
        outputAssetsDir.mkdirs()
        assetsDirsInOrder.forEach { dir ->
            if (!dir.exists() || !dir.isDirectory) return@forEach
            dir.walkTopDown().filter { it.isFile }.forEach { src ->
                val rel = src.relativeTo(dir).path
                val dst = File(outputAssetsDir, rel)
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }
    }
}

object NativeLibsPacker {
    fun collectNativeLibs(
        projectJniLibsDir: File?,
        aarJniDirs: List<File>,
        outputJniDir: File
    ): Map<String, List<File>> {
        outputJniDir.deleteRecursively()
        outputJniDir.mkdirs()
        val result = LinkedHashMap<String, MutableList<File>>()
        val allDirs = buildList {
            addAll(aarJniDirs)
            if (projectJniLibsDir != null && projectJniLibsDir.exists()) add(projectJniLibsDir)
        }
        allDirs.forEach { jniRoot ->
            if (!jniRoot.exists() || !jniRoot.isDirectory) return@forEach
            jniRoot.listFiles { f -> f.isDirectory }?.forEach { abiDir ->
                val abi = abiDir.name
                val destAbi = File(outputJniDir, abi).apply { mkdirs() }
                abiDir.listFiles { f -> f.isFile && f.extension.equals("so", true) }?.forEach { soFile ->
                    val dst = File(destAbi, soFile.name)
                    soFile.copyTo(dst, overwrite = true)
                    result.getOrPut(abi) { mutableListOf() }.add(dst)
                }
            }
        }
        return result
    }
}

object ProguardRulesIntegrator {
    fun mergeRules(
        aarProguardFiles: List<File>,
        projectProguardFile: File?,
        generatedKeepRules: List<String>,
        outputRulesFile: File,
        jarFiles: List<File> = emptyList()
    ): File {
        outputRulesFile.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.appendLine("# Merged ProGuard / R8 Rules")
        generatedKeepRules.forEach { sb.appendLine(it) }
        aarProguardFiles.forEach { file ->
            if (file.exists()) {
                sb.appendLine("# From AAR: ${file.parentFile?.name}")
                sb.appendLine(file.readText(Charsets.UTF_8))
                sb.appendLine()
            }
        }
        jarFiles.filter { it.exists() && it.length() > 0 }.forEach { jar ->
            extractJarProguardRules(jar).forEach { (entryName, ruleText) ->
                sb.appendLine("# From JAR ${jar.name}:$entryName")
                sb.appendLine(ruleText)
                sb.appendLine()
            }
        }
        if (projectProguardFile != null && projectProguardFile.exists()) {
            sb.appendLine("# Project Rules")
            sb.appendLine(projectProguardFile.readText(Charsets.UTF_8))
        }
        outputRulesFile.writeText(sb.toString(), Charsets.UTF_8)
        return outputRulesFile
    }

    private fun extractJarProguardRules(jar: File): List<Pair<String, String>> {
        val rules = mutableListOf<Pair<String, String>>()
        runCatching {
            ZipInputStream(FileInputStream(jar)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val n = entry.name
                    if (!entry.isDirectory && (n.startsWith("META-INF/proguard/") || n.startsWith("META-INF/com.android.tools/proguard/"))) {
                        val content = zis.readBytes().toString(Charsets.UTF_8)
                        if (content.isNotBlank()) rules.add(n to content)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return rules
    }
}

object PackageRenamer {
    fun renamePackageInDirectory(javaRoot: File, oldPackage: String, newPackage: String) {
        if (oldPackage == newPackage || oldPackage.isBlank() || !javaRoot.exists()) return
        val pkgRegex = Regex("""(?<![A-Za-z0-9_.])${Regex.escape(oldPackage)}(?![A-Za-z0-9_])""")
        val oldDir = File(javaRoot, oldPackage.replace('.', '/'))
        val newDir = File(javaRoot, newPackage.replace('.', '/'))
        if (oldDir.exists() && oldDir.isDirectory) {
            newDir.mkdirs()
            oldDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(oldDir).path
                val dst = File(newDir, rel)
                dst.parentFile?.mkdirs()
                val updated = pkgRegex.replace(file.readText(Charsets.UTF_8), newPackage)
                dst.writeText(updated, Charsets.UTF_8)
            }
            oldDir.deleteRecursively()
        }
        javaRoot.walkTopDown().filter { it.isFile && it.extension.equals("java", true) }.forEach { f ->
            val content = f.readText(Charsets.UTF_8)
            if (content.contains(oldPackage)) {
                f.writeText(pkgRegex.replace(content, newPackage), Charsets.UTF_8)
            }
        }
    }
}

object StringsXmlEditor {
    fun updateAppName(stringsXmlFile: File, newAppName: String) {
        if (!stringsXmlFile.exists()) {
            stringsXmlFile.parentFile?.mkdirs()
            stringsXmlFile.writeText(
                """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">${escapeXml(newAppName)}</string>
</resources>
""",
                Charsets.UTF_8
            )
            return
        }
        val doc = XmlDomHelper.parse(stringsXmlFile)
        val root = doc.documentElement
        val list = root.childNodes
        var updated = false
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n is Element && n.tagName == "string" && n.getAttribute("name") == "app_name") {
                n.textContent = newAppName
                updated = true
                break
            }
        }
        if (!updated) {
            val elem = doc.createElement("string")
            elem.setAttribute("name", "app_name")
            elem.textContent = newAppName
            root.appendChild(elem)
        }
        XmlDomHelper.write(doc, stringsXmlFile)
    }

    private fun escapeXml(raw: String): String =
        raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
