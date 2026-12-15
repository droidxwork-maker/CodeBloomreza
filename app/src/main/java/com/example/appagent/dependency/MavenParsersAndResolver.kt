package com.example.appagent.dependency

import com.example.appagent.logger.AppAgentLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.coroutines.cancellation.CancellationException

data class GradleModuleDependency(
    val group: String,
    val module: String,
    val constraint: RichVersionConstraint,
    val excludes: List<Exclusion> = emptyList(),
    val classifier: String? = null
)

data class GradleModuleCapability(
    val group: String,
    val name: String,
    val version: String
)

data class GradleAvailableAt(
    val url: String,
    val group: String,
    val module: String,
    val version: String
)

data class GradleModuleFile(
    val name: String,
    val url: String,
    val size: Long = 0L,
    val sha256: String? = null
)

data class GradleModuleVariant(
    val name: String,
    val attributes: Map<String, String>,
    val dependencies: List<GradleModuleDependency>,
    val dependencyConstraints: List<GradleModuleDependency> = emptyList(),
    val capabilities: List<GradleModuleCapability> = emptyList(),
    val availableAt: GradleAvailableAt? = null,
    val files: List<GradleModuleFile>
)

data class ParsedGradleModule(
    val group: String,
    val module: String,
    val version: String,
    val variants: List<GradleModuleVariant>
) {
    fun bestVariantForSdk(targetMinSdk: Int, preferRuntime: Boolean = true): GradleModuleVariant? {
        val candidates = variants.filter { v ->
            val cat = v.attributes["org.gradle.category"] ?: "library"
            if (cat in setOf("documentation", "enforced-platform", "platform")) return@filter false
            val usage = v.attributes["org.gradle.usage"] ?: ""
            if (usage.contains("sources", ignoreCase = true) || usage.contains("javadoc", ignoreCase = true)) {
                return@filter false
            }
            if (v.name.contains("sources", ignoreCase = true) || v.name.contains("javadoc", ignoreCase = true)) {
                return@filter false
            }
            val minSdkAttr = v.attributes["com.android.build.api.attributes.MinSdkAttr"]?.toIntOrNull()
            if (minSdkAttr != null && minSdkAttr > targetMinSdk) return@filter false
            v.files.isNotEmpty() || v.dependencies.isNotEmpty() || v.availableAt != null
        }
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { v ->
            var score = 0
            val usage = v.attributes["org.gradle.usage"] ?: ""
            val env = v.attributes["org.gradle.jvm.environment"] ?: ""
            val libElem = v.attributes["org.gradle.libraryelements"] ?: ""
            val kotlinPlatform = v.attributes["org.jetbrains.kotlin.platform.type"] ?: ""

            if (preferRuntime && usage.contains("runtime")) score += 45
            if (!preferRuntime && usage.contains("api")) score += 45
            if (env == "android") score += 35 else if (env == "standard-jvm") score += 10
            if (kotlinPlatform == "androidJvm") score += 30 else if (kotlinPlatform == "jvm") score += 15
            if (libElem == "aar") score += 25 else if (libElem == "jar") score += 15
            if (v.name.contains("release", ignoreCase = true)) score += 10
            if (v.name.contains("android", ignoreCase = true)) score += 10
            if (v.files.any { it.name.endsWith(".aar") || it.name.endsWith(".jar") }) score += 20
            if (v.availableAt != null && v.files.isEmpty()) score += 5
            score
        }
    }
}

object GradleModuleParser {
    fun parse(jsonText: String): ParsedGradleModule? = runCatching {
        val root = JSONObject(jsonText)
        val comp = root.optJSONObject("component") ?: return@runCatching null
        val group = comp.optString("group")
        val module = comp.optString("module")
        val version = comp.optString("version")
        val variantsArr = root.optJSONArray("variants") ?: JSONArray()
        val variants = mutableListOf<GradleModuleVariant>()

        for (i in 0 until variantsArr.length()) {
            val vo = variantsArr.getJSONObject(i)
            val vName = vo.optString("name")
            val attrsObj = vo.optJSONObject("attributes") ?: JSONObject()
            val attrs = mutableMapOf<String, String>()
            attrsObj.keys().forEach { k -> attrs[k] = attrsObj.opt(k)?.toString() ?: "" }

            val deps = parseDepArray(vo.optJSONArray("dependencies"))
            val depConstraints = parseDepArray(vo.optJSONArray("dependencyConstraints"))

            val caps = mutableListOf<GradleModuleCapability>()
            vo.optJSONArray("capabilities")?.let { cArr ->
                for (cIdx in 0 until cArr.length()) {
                    val co = cArr.getJSONObject(cIdx)
                    val cg = co.optString("group")
                    val cn = co.optString("name")
                    val cv = co.optString("version")
                    if (cg.isNotBlank() && cn.isNotBlank()) {
                        caps.add(GradleModuleCapability(cg, cn, cv))
                    }
                }
            }

            val availObj = vo.optJSONObject("available-at")
            val availableAt = availObj?.let { ao ->
                val ag = ao.optString("group")
                val am = ao.optString("module")
                val av = ao.optString("version")
                val au = ao.optString("url")
                if (ag.isNotBlank() && am.isNotBlank() && av.isNotBlank()) {
                    GradleAvailableAt(au, ag, am, av)
                } else null
            }

            val filesArr = vo.optJSONArray("files") ?: JSONArray()
            val files = mutableListOf<GradleModuleFile>()
            for (j in 0 until filesArr.length()) {
                val fo = filesArr.getJSONObject(j)
                files.add(
                    GradleModuleFile(
                        name = fo.optString("name"),
                        url = fo.optString("url"),
                        size = fo.optLong("size", 0L),
                        sha256 = fo.optString("sha256").takeIf { it.isNotEmpty() }
                    )
                )
            }
            variants.add(
                GradleModuleVariant(
                    name = vName,
                    attributes = attrs,
                    dependencies = deps,
                    dependencyConstraints = depConstraints,
                    capabilities = caps,
                    availableAt = availableAt,
                    files = files
                )
            )
        }

        ParsedGradleModule(group, module, version, variants)
    }.getOrNull()

    private fun parseDepArray(depsArr: JSONArray?): List<GradleModuleDependency> {
        if (depsArr == null) return emptyList()
        val deps = mutableListOf<GradleModuleDependency>()
        for (j in 0 until depsArr.length()) {
            val d = depsArr.getJSONObject(j)
            val dg = d.optString("group")
            val dm = d.optString("module")
            if (dg.isBlank() || dm.isBlank()) continue

            val constraint = parseRichVersion(d)
            val exArr = d.optJSONArray("excludes") ?: JSONArray()
            val excludes = mutableListOf<Exclusion>()
            for (k in 0 until exArr.length()) {
                val eo = exArr.getJSONObject(k)
                excludes.add(Exclusion(eo.optString("group", "*"), eo.optString("module", "*")))
            }
            val classifier = d.optJSONObject("thirdPartyCompatibility")
                ?.optJSONObject("artifactSelector")
                ?.optString("classifier")
                ?.takeIf { it.isNotEmpty() }
            deps.add(GradleModuleDependency(dg, dm, constraint, excludes, classifier))
        }
        return deps
    }

    private fun parseRichVersion(depObj: JSONObject): RichVersionConstraint {
        val rawVer = depObj.opt("version")
        if (rawVer is String && rawVer.isNotBlank()) {
            return RichVersionConstraint(require = rawVer)
        }
        val verObj = rawVer as? JSONObject ?: return RichVersionConstraint()
        val rejects = mutableListOf<String>()
        // Gradle Module Metadata spec uses "reject" (array), while some fixtures use "rejects"
        val rArr = verObj.optJSONArray("reject") ?: verObj.optJSONArray("rejects")
        if (rArr != null) {
            for (k in 0 until rArr.length()) {
                val rVal = rArr.optString(k)
                if (rVal.isNotEmpty()) rejects.add(rVal)
            }
        }
        val strictly = verObj.optString("strictly").takeIf { it.isNotEmpty() }
        val requires = verObj.optString("requires").takeIf { it.isNotEmpty() }
        // Spec uses "prefer" (and tolerate legacy "prefers")
        val prefer = verObj.optString("prefer").takeIf { it.isNotEmpty() }
            ?: verObj.optString("prefers").takeIf { it.isNotEmpty() }
        return RichVersionConstraint(
            strictly = strictly,
            require = requires,
            prefer = prefer,
            rejects = rejects
        )
    }
}

data class SnapshotVersionEntry(
    val extension: String,
    val classifier: String?,
    val value: String
)

data class MavenMetadata(
    val latest: String?,
    val release: String?,
    val versions: List<String>,
    val snapshotTimestamp: String? = null,
    val snapshotBuildNumber: String? = null,
    val snapshotVersions: List<SnapshotVersionEntry> = emptyList()
)

object MavenMetadataParser {
    fun parse(xml: String): MavenMetadata {
        var latest: String? = null
        var release: String? = null
        val versions = mutableListOf<String>()
        var snapTimestamp: String? = null
        var snapBuildNumber: String? = null
        val snapVersions = mutableListOf<SnapshotVersionEntry>()
        runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))
            val path = mutableListOf<String>()
            var curSnapExt = ""
            var curSnapCls: String? = null
            var curSnapVal = ""
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        path.add(parser.name)
                        if (path.joinToString("/") == "metadata/versioning/snapshotVersions/snapshotVersion") {
                            curSnapExt = ""; curSnapCls = null; curSnapVal = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty()) {
                            val joined = path.joinToString("/")
                            when (joined) {
                                "metadata/versioning/latest" -> latest = txt
                                "metadata/versioning/release" -> release = txt
                                "metadata/versioning/versions/version" -> versions.add(txt)
                                "metadata/versioning/snapshot/timestamp" -> snapTimestamp = txt
                                "metadata/versioning/snapshot/buildNumber" -> snapBuildNumber = txt
                                "metadata/versioning/snapshotVersions/snapshotVersion/extension" -> curSnapExt = txt
                                "metadata/versioning/snapshotVersions/snapshotVersion/classifier" -> curSnapCls = txt
                                "metadata/versioning/snapshotVersions/snapshotVersion/value" -> curSnapVal = txt
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val joined = path.joinToString("/")
                        if (joined == "metadata/versioning/snapshotVersions/snapshotVersion" && curSnapVal.isNotEmpty()) {
                            snapVersions.add(SnapshotVersionEntry(curSnapExt, curSnapCls, curSnapVal))
                        }
                        if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                    }
                }
                event = parser.next()
            }
        }
        return MavenMetadata(latest, release, versions, snapTimestamp, snapBuildNumber, snapVersions)
    }
}

data class ParsedPom(
    val groupId: String,
    val artifactId: String,
    val version: String,
    val packaging: String,
    val parent: Triple<String, String, String>? = null,
    val properties: Map<String, String> = emptyMap(),
    val dependencyManagement: List<DependencyRequest> = emptyList(),
    val dependencies: List<DependencyRequest> = emptyList(),
    val relocatedTo: Triple<String, String, String>? = null
)

class PomParser(
    private val moduleCache: ModuleCacheManager
) {
    suspend fun parseWithParentChain(
        groupId: String,
        artifactId: String,
        version: String,
        targetMinSdk: Int = 24
    ): Pair<ParsedPom, String>? {
        val chain = mutableListOf<ParsedPom>()
        var curG = groupId
        var curA = artifactId
        var curV = version
        var primaryRepoUrl = ""
        val visited = mutableSetOf<String>()

        for (depth in 0 until 8) {
            val key = "$curG:$curA:$curV"
            if (!visited.add(key)) break
            val fetched = moduleCache.fetchPom(curG, curA, curV) ?: break
            if (depth == 0) primaryRepoUrl = fetched.second
            val parsed = parseRawXml(fetched.first, curG, curA, curV)
            chain.add(parsed)
            val parent = parsed.parent ?: break
            curG = parent.first
            curA = parent.second
            curV = parent.third
        }

        if (chain.isEmpty()) return null

        val leaf = chain[0]
        val mergedProps = buildMergedProperties(chain, leaf)

        // Merge dependencyManagement from root parent down to leaf, resolving BOM imports recursively
        val managedMap = LinkedHashMap<String, DependencyRequest>()
        for (i in chain.indices.reversed()) {
            for (dm in chain[i].dependencyManagement) {
                val g = substitute(dm.groupId, mergedProps)
                val a = substitute(dm.artifactId, mergedProps)
                val v = substitute(dm.versionConstraint, mergedProps)
                val rawType = dm.type?.let { substitute(it, mergedProps) } ?: dm.type
                val isBomImport = dm.requestedBy == "bom-import" ||
                    (dm.requestedBy.startsWith("raw-scope:") &&
                        substitute(dm.requestedBy.removePrefix("raw-scope:"), mergedProps).equals("import", true) &&
                        rawType.equals("pom", true))
                if (isBomImport) {
                    importBom(g, a, v, mergedProps, managedMap, mutableSetOf())
                } else {
                    managedMap["$g:$a"] = dm.copy(groupId = g, artifactId = a, versionConstraint = v, type = rawType)
                }
            }
        }

        // Preserve leaf packaging (never overwrite with parent's "pom")
        val leafPackaging = leaf.packaging.ifBlank { "jar" }
        val resolvedDeps = mutableListOf<DependencyRequest>()
        val seenDeps = mutableSetOf<String>()

        for (i in chain.indices) {
            for (d in chain[i].dependencies) {
                val g = substitute(d.groupId, mergedProps)
                val a = substitute(d.artifactId, mergedProps)
                val cls = d.classifier?.let { substitute(it, mergedProps) }?.takeIf { it.isNotEmpty() }
                val key = if (cls == null) "$g:$a" else "$g:$a:$cls"
                if (!seenDeps.add(key)) continue
                val managed = managedMap["$g:$a"]
                var v = substitute(d.versionConstraint, mergedProps)
                if (v.isBlank() && managed != null) v = managed.versionConstraint
                if (v.isBlank()) continue
                val scope = if (d.scope == Scope.COMPILE && managed != null && managed.scope == Scope.PROVIDED) {
                    Scope.PROVIDED
                } else d.scope
                if (scope == Scope.TEST) continue
                val exclusions = (d.exclusions + (managed?.exclusions ?: emptyList())).distinct()
                resolvedDeps.add(
                    DependencyRequest(
                        groupId = g,
                        artifactId = a,
                        versionConstraint = v,
                        scope = scope,
                        exclusions = exclusions,
                        isTransitive = true,
                        requestedBy = "${leaf.groupId}:${leaf.artifactId}:${leaf.version}",
                        classifier = cls,
                        type = d.type
                    )
                )
            }
        }

        val finalPom = leaf.copy(
            packaging = leafPackaging,
            properties = mergedProps,
            dependencyManagement = managedMap.values.toList(),
            dependencies = resolvedDeps
        )
        return finalPom to primaryRepoUrl
    }

    private fun buildMergedProperties(chain: List<ParsedPom>, leaf: ParsedPom): MutableMap<String, String> {
        val mergedProps = mutableMapOf<String, String>()
        mergedProps["project.groupId"] = leaf.groupId
        mergedProps["project.artifactId"] = leaf.artifactId
        mergedProps["project.version"] = leaf.version
        mergedProps["pom.groupId"] = leaf.groupId
        mergedProps["pom.artifactId"] = leaf.artifactId
        mergedProps["pom.version"] = leaf.version

        for (i in chain.indices.reversed()) {
            chain[i].properties.forEach { (k, v) -> mergedProps[k] = v }
        }
        return mergedProps
    }

    private suspend fun importBom(
        g: String,
        a: String,
        v: String,
        inheritedProps: Map<String, String>,
        managedMap: MutableMap<String, DependencyRequest>,
        visited: MutableSet<String>
    ) {
        val key = "$g:$a:$v"
        if (!visited.add(key)) return

        // Walk the BOM's own parent chain so BOM properties/management in parent BOMs resolve accurately
        val bomChain = mutableListOf<ParsedPom>()
        var curG = g
        var curA = a
        var curV = v
        val chainSeen = mutableSetOf<String>()
        for (depth in 0 until 6) {
            if (!chainSeen.add("$curG:$curA:$curV")) break
            val fetched = moduleCache.fetchPom(curG, curA, curV) ?: break
            val parsed = parseRawXml(fetched.first, curG, curA, curV)
            bomChain.add(parsed)
            val parent = parsed.parent ?: break
            curG = parent.first
            curA = parent.second
            curV = parent.third
        }
        if (bomChain.isEmpty()) return

        val props = inheritedProps.toMutableMap()
        val leafBom = bomChain[0]
        props["project.groupId"] = leafBom.groupId
        props["project.artifactId"] = leafBom.artifactId
        props["project.version"] = leafBom.version
        props["pom.groupId"] = leafBom.groupId
        props["pom.artifactId"] = leafBom.artifactId
        props["pom.version"] = leafBom.version
        for (i in bomChain.indices.reversed()) {
            bomChain[i].properties.forEach { (pk, pv) -> props[pk] = pv }
        }

        // Apply child BOM first then parent BOM via putIfAbsent so child overrides parent
        for (i in bomChain.indices) {
            for (entry in bomChain[i].dependencyManagement) {
                val eg = substitute(entry.groupId, props)
                val ea = substitute(entry.artifactId, props)
                val ev = substitute(entry.versionConstraint, props)
                if (entry.requestedBy == "bom-import") {
                    importBom(eg, ea, ev, props, managedMap, visited)
                } else {
                    managedMap.putIfAbsent("$eg:$ea", entry.copy(groupId = eg, artifactId = ea, versionConstraint = ev))
                }
            }
        }
    }

    private fun substitute(raw: String, props: Map<String, String>): String {
        var cur = raw.trim()
        repeat(5) {
            val next = PROPERTY_REGEX.replace(cur) { m -> props[m.groupValues[1]] ?: m.value }
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    fun parseRawXml(xml: String, defaultGroup: String, defaultArtifact: String, defaultVersion: String): ParsedPom {
        var groupId = ""
        var artifactId = ""
        var version = ""
        var packaging = ""
        var parentG = ""
        var parentA = ""
        var parentV = ""
        val props = mutableMapOf<String, String>()
        val depMgmt = mutableListOf<DependencyRequest>()
        val deps = mutableListOf<DependencyRequest>()
        var relocated: Triple<String, String, String>? = null

        runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))
            val path = mutableListOf<String>()

            var curDepG = ""
            var curDepA = ""
            var curDepV = ""
            var curDepScope = ""
            var curDepOpt = false
            var curDepType = ""
            var curDepClassifier = ""
            var curExclG = ""
            var curExclA = ""
            val curExclusions = mutableListOf<Exclusion>()
            var relocG = ""
            var relocA = ""
            var relocV = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name
                        path.add(name)
                        val joined = path.joinToString("/")
                        if (joined.endsWith("/dependencies/dependency")) {
                            curDepG = ""; curDepA = ""; curDepV = ""; curDepScope = ""
                            curDepOpt = false; curDepType = ""; curDepClassifier = ""
                            curExclusions.clear()
                        } else if (joined.endsWith("/exclusions/exclusion")) {
                            curExclG = ""; curExclA = ""
                        } else if (joined == "project/distributionManagement/relocation") {
                            relocG = ""; relocA = ""; relocV = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            val joined = path.joinToString("/")
                            when {
                                joined == "project/groupId" -> groupId = text
                                joined == "project/artifactId" -> artifactId = text
                                joined == "project/version" -> version = text
                                joined == "project/packaging" -> packaging = text
                                joined == "project/parent/groupId" -> parentG = text
                                joined == "project/parent/artifactId" -> parentA = text
                                joined == "project/parent/version" -> parentV = text
                                joined.startsWith("project/properties/") && path.size == 3 -> {
                                    props[path[2]] = text
                                }
                                joined == "project/dependencies/dependency/groupId" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/groupId" -> curDepG = text
                                joined == "project/dependencies/dependency/artifactId" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/artifactId" -> curDepA = text
                                joined == "project/dependencies/dependency/version" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/version" -> curDepV = text
                                joined == "project/dependencies/dependency/scope" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/scope" -> curDepScope = text
                                joined == "project/dependencies/dependency/optional" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/optional" -> curDepOpt = text.equals("true", true)
                                joined == "project/dependencies/dependency/type" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/type" -> curDepType = text
                                joined == "project/dependencies/dependency/classifier" ||
                                    joined == "project/dependencyManagement/dependencies/dependency/classifier" -> curDepClassifier = text
                                joined.endsWith("/exclusions/exclusion/groupId") -> curExclG = text
                                joined.endsWith("/exclusions/exclusion/artifactId") -> curExclA = text
                                joined == "project/distributionManagement/relocation/groupId" -> relocG = text
                                joined == "project/distributionManagement/relocation/artifactId" -> relocA = text
                                joined == "project/distributionManagement/relocation/version" -> relocV = text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val joined = path.joinToString("/")
                        if (joined.endsWith("/exclusions/exclusion")) {
                            if (curExclG.isNotEmpty() || curExclA.isNotEmpty()) {
                                curExclusions.add(Exclusion(curExclG.ifEmpty { "*" }, curExclA.ifEmpty { "*" }))
                            }
                        } else if (joined == "project/dependencies/dependency") {
                            if (!curDepOpt && curDepG.isNotEmpty() && curDepA.isNotEmpty()) {
                                val scope = Scope.fromString(curDepScope)
                                if (scope != Scope.TEST) {
                                    deps.add(
                                        DependencyRequest(
                                            groupId = curDepG,
                                            artifactId = curDepA,
                                            versionConstraint = curDepV,
                                            scope = scope,
                                            exclusions = curExclusions.toList(),
                                            classifier = curDepClassifier.ifBlank { null },
                                            type = curDepType.ifBlank { null }
                                        )
                                    )
                                }
                            }
                        } else if (joined == "project/dependencyManagement/dependencies/dependency") {
                            if (curDepG.isNotEmpty() && curDepA.isNotEmpty()) {
                                val isBom = curDepScope.equals("import", true) && curDepType.equals("pom", true)
                                val hasPropScope = curDepScope.contains("\${") || curDepType.contains("\${")
                                val marker = when {
                                    isBom -> "bom-import"
                                    hasPropScope -> "raw-scope:$curDepScope"
                                    else -> "dependencyManagement"
                                }
                                depMgmt.add(
                                    DependencyRequest(
                                        groupId = curDepG,
                                        artifactId = curDepA,
                                        versionConstraint = curDepV,
                                        scope = if (isBom) Scope.PROVIDED else Scope.fromString(curDepScope),
                                        exclusions = curExclusions.toList(),
                                        requestedBy = marker,
                                        classifier = curDepClassifier.ifBlank { null },
                                        type = curDepType.ifBlank { null }
                                    )
                                )
                            }
                        } else if (joined == "project/distributionManagement/relocation") {
                            if (relocG.isNotEmpty() || relocA.isNotEmpty()) {
                                relocated = Triple(
                                    relocG.ifEmpty { groupId.ifEmpty { defaultGroup } },
                                    relocA.ifEmpty { artifactId.ifEmpty { defaultArtifact } },
                                    relocV.ifEmpty { version.ifEmpty { defaultVersion } }
                                )
                            }
                        }
                        if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                    }
                }
                event = parser.next()
            }
        }

        val effG = groupId.ifEmpty { parentG.ifEmpty { defaultGroup } }
        val effA = artifactId.ifEmpty { defaultArtifact }
        val effV = version.ifEmpty { parentV.ifEmpty { defaultVersion } }
        val effPackaging = packaging.ifEmpty { "jar" }
        val parentTriple = if (parentG.isNotEmpty() && parentA.isNotEmpty() && parentV.isNotEmpty()) {
            Triple(parentG, parentA, parentV)
        } else null

        return ParsedPom(
            groupId = effG,
            artifactId = effA,
            version = effV,
            packaging = effPackaging,
            parent = parentTriple,
            properties = props,
            dependencyManagement = depMgmt,
            dependencies = deps,
            relocatedTo = relocated
        )
    }

    companion object {
        private val PROPERTY_REGEX = Regex("""\$\{([^}]+)\}""")
    }
}

object CapabilityResolver {
    private val KNOWN_EQUIVALENTS = mapOf(
        "androidx.collection:collection-jvm" to "androidx.collection:collection",
        "androidx.lifecycle:lifecycle-common-java8" to "androidx.lifecycle:lifecycle-common",
        "org.jetbrains.kotlin:kotlin-stdlib-jdk7" to "org.jetbrains.kotlin:kotlin-stdlib",
        "org.jetbrains.kotlin:kotlin-stdlib-jdk8" to "org.jetbrains.kotlin:kotlin-stdlib",
        "org.jetbrains.kotlin:kotlin-stdlib-common" to "org.jetbrains.kotlin:kotlin-stdlib",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm" to "org.jetbrains.kotlinx:kotlinx-coroutines-core"
    )

    fun canonicalizeKey(groupId: String, artifactId: String): String {
        val raw = "$groupId:$artifactId"
        return KNOWN_EQUIVALENTS[raw] ?: raw
    }

    fun shouldSkipDummyArtifact(groupId: String, artifactId: String, version: String): Boolean {
        return groupId == "com.google.guava" &&
            artifactId == "listenablefuture" &&
            version.contains("empty-to-avoid-conflict")
    }

    /**
     * Removes redundant capability-equivalent artifacts once the primary artifact wins
     * (e.g., drops kotlin-stdlib-jdk7 / jdk8 / kotlin-stdlib-common if kotlin-stdlib >= 1.8 is present).
     */
    fun deduplicateCapabilities(
        artifacts: List<ResolvedArtifact>,
        declaredCapabilities: Map<String, Set<String>> = emptyMap(),
        warnings: MutableList<String>? = null
    ): List<ResolvedArtifact> {
        val stdlib = artifacts.firstOrNull { it.groupId == "org.jetbrains.kotlin" && it.artifactId == "kotlin-stdlib" }
        val stdlibMerged = stdlib != null && MavenVersion(stdlib.version) >= MavenVersion("1.8.0")

        val presentCanon = artifacts.map { canonicalizeKey(it.groupId, it.artifactId) }.toSet()
        val chosenByCapability = LinkedHashMap<String, ResolvedArtifact>()
        artifacts.forEach { art ->
            val caps = declaredCapabilities[art.coordinate].orEmpty()
            caps.forEach { capKey ->
                val cur = chosenByCapability[capKey]
                if (cur == null || MavenVersion(art.version) > MavenVersion(cur.version)) {
                    chosenByCapability[capKey] = art
                }
            }
        }

        val out = mutableListOf<ResolvedArtifact>()
        for (art in artifacts) {
            if (stdlibMerged && art.groupId == "org.jetbrains.kotlin" &&
                art.artifactId in setOf("kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8", "kotlin-stdlib-common")
            ) {
                warnings?.add("Skipped ${art.coordinate}: superseded by kotlin-stdlib:${stdlib!!.version}")
                continue
            }
            val eqTarget = KNOWN_EQUIVALENTS[art.groupArtifactKey]
            if (eqTarget != null && eqTarget in presentCanon && art.groupArtifactKey != eqTarget &&
                art.artifactId in setOf("collection-jvm", "lifecycle-common-java8", "kotlinx-coroutines-core-jvm")
            ) {
                // Keep platform-specific impl only if primary isn't already resolved cleanly, otherwise drop duplicate
                if (artifacts.any { it.groupArtifactKey == eqTarget && it.type != ArtifactType.POM }) {
                    warnings?.add("Deduplicated ${art.coordinate} in favor of $eqTarget")
                    continue
                }
            }
            val caps = declaredCapabilities[art.coordinate].orEmpty()
            val shadowedByCap = caps.any { capKey ->
                val winner = chosenByCapability[capKey]
                winner != null && winner.coordinate != art.coordinate &&
                    winner.groupArtifactKey != art.groupArtifactKey &&
                    !art.groupArtifactKey.startsWith("androidx.")
            }
            if (shadowedByCap) {
                warnings?.add("Dropped ${art.coordinate} due to capability conflict")
                continue
            }
            out.add(art)
        }
        return out
    }
}

class GraphResolver(
    private val moduleCache: ModuleCacheManager,
    private val pomParser: PomParser,
    private val targetMinSdk: Int = 24,
    val strategy: ConflictStrategy = ConflictStrategy.HIGHEST_WINS
) {
    private data class ResolvedNodeInfo(
        val artifact: ResolvedArtifact,
        val childDeps: List<DependencyRequest>,
        val capabilities: Set<String>
    )

    suspend fun resolve(roots: List<DependencyRequest>): ResolutionGraph {
        if (roots.isEmpty()) return ResolutionGraph(emptyList(), emptyList(), emptyList())

        val warnings = mutableListOf<String>()
        val requestedVersionsByKey = LinkedHashMap<String, MutableList<Pair<String, Scope>>>()
        val richConstraintsByKey = LinkedHashMap<String, MutableList<RichVersionConstraint>>()
        val winningVersionByKey = LinkedHashMap<String, String>()
        val winningDepthByKey = LinkedHashMap<String, Int>()
        val metadataCache = LinkedHashMap<String, ResolvedNodeInfo>()

        // Collect RichVersionConstraints explicitly supplied on root requests
        roots.forEach { r ->
            if (!r.strictly.isNullOrBlank() || !r.prefer.isNullOrBlank() || r.reject.isNotEmpty()) {
                richConstraintsByKey.getOrPut(r.classifierKey) { mutableListOf() }.add(
                    RichVersionConstraint(r.strictly, r.versionConstraint, r.prefer, r.reject)
                )
            }
        }

        // --- PASS 1: Lock winning versions across transitive frontier without emitting stale losers ---
        data class QueueEntry(val req: DependencyRequest, val depth: Int)
        val queue = ArrayDeque<QueueEntry>()
        roots.forEach { queue.addLast(QueueEntry(it, 0)) }
        val visitedVersionNodes = mutableSetOf<String>()
        var nodeCount = 0

        while (queue.isNotEmpty() && nodeCount < MAX_NODES) {
            currentCoroutineContext().ensureActive()
            val (req, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) {
                warnings.add("Max dependency depth ($MAX_DEPTH) reached at ${req.coordinate}")
                continue
            }
            if (CapabilityResolver.shouldSkipDummyArtifact(req.groupId, req.artifactId, req.versionConstraint)) {
                continue
            }

            val key = req.classifierKey
            val targetVersion = resolveConcreteVersion(req, richConstraintsByKey[key].orEmpty()) ?: continue

            requestedVersionsByKey.getOrPut(key) { mutableListOf() }.apply {
                if (none { it.first == targetVersion && it.second == req.scope }) {
                    add(targetVersion to req.scope)
                }
            }

            val curWinner = winningVersionByKey[key]
            val curDepth = winningDepthByKey[key] ?: Int.MAX_VALUE
            val selected = if (strategy == ConflictStrategy.NEAREST_FIRST && curWinner != null) {
                if (depth < curDepth) targetVersion else curWinner
            } else {
                applyRichConstraints(
                    candidates = listOfNotNull(curWinner, targetVersion).distinct(),
                    constraints = richConstraintsByKey[key].orEmpty(),
                    warnings = warnings,
                    key = key
                )
            }
            if (selected != null) {
                if (curWinner != null && selected != curWinner) {
                    metadataCache.keys.removeAll { it.startsWith("$key:$curWinner:") }
                }
                winningVersionByKey[key] = selected
                if (selected == targetVersion && depth < curDepth) {
                    winningDepthByKey[key] = depth
                }
            }

            // Skip expanding a version that already lost to a locked winner
            val locked = winningVersionByKey[key]
            if (locked != null && targetVersion != locked &&
                (strategy == ConflictStrategy.NEAREST_FIRST || MavenVersion(targetVersion) < MavenVersion(locked))
            ) {
                continue
            }

            val nodeKey = "$key:$targetVersion:${req.scope.name}"
            if (!visitedVersionNodes.add(nodeKey)) continue
            nodeCount++

            val nodeInfo = fetchAndBuildNode(req, targetVersion, warnings) ?: continue
            // Follow Gradle availableAt redirect or Maven relocation cleanly
            if (nodeInfo.artifact.type == ArtifactType.UNKNOWN && nodeInfo.artifact.repositoryUrl.startsWith("redirect:")) {
                val parts = nodeInfo.artifact.repositoryUrl.removePrefix("redirect:").split("|")
                if (parts.size == 3) {
                    queue.addLast(QueueEntry(req.copy(groupId = parts[0], artifactId = parts[1], versionConstraint = parts[2]), depth + 1))
                    continue
                }
            }

            metadataCache[nodeKey] = nodeInfo

            // Register dependencyConstraints into richConstraintsByKey
            if (req.isTransitive) {
                nodeInfo.childDeps.forEach { child ->
                    if (!child.strictly.isNullOrBlank() || !child.prefer.isNullOrBlank() || child.reject.isNotEmpty()) {
                        richConstraintsByKey.getOrPut(child.classifierKey) { mutableListOf() }.add(
                            RichVersionConstraint(child.strictly, child.versionConstraint, child.prefer, child.reject)
                        )
                    }
                    val excluded = req.exclusions.any { it.matches(child.groupId, child.artifactId) }
                    if (!excluded) {
                        queue.addLast(QueueEntry(child, depth + 1))
                    }
                }
            }
        }

        // --- PASS 2: Re-walk from roots using ONLY final locked versions so superseded losers' transitives are pruned ---
        val finalArtifactsByKey = LinkedHashMap<String, ResolvedArtifact>()
        val scopeAggByKey = LinkedHashMap<String, MutableSet<Scope>>()
        val declaredCapabilities = LinkedHashMap<String, Set<String>>()
        val pass2Visited = mutableSetOf<String>()
        val pass2Queue = ArrayDeque<QueueEntry>()
        roots.forEach { pass2Queue.addLast(QueueEntry(it, 0)) }

        while (pass2Queue.isNotEmpty()) {
            val (req, depth) = pass2Queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            if (CapabilityResolver.shouldSkipDummyArtifact(req.groupId, req.artifactId, req.versionConstraint)) {
                continue
            }

            val key = req.classifierKey
            val resolvedV = resolveConcreteVersion(req, richConstraintsByKey[key].orEmpty()) ?: continue
            val lockedVersion = winningVersionByKey[key] ?: resolvedV

            scopeAggByKey.getOrPut(key) { mutableSetOf() }.add(req.scope)
            val passKey = "$key:$lockedVersion:${req.scope.name}:${req.exclusions.sortedBy { it.groupId + it.artifactId }}"
            if (!pass2Visited.add(passKey)) continue

            val nodeKey = "$key:$lockedVersion:${req.scope.name}"
            val nodeInfo = metadataCache[nodeKey] ?: fetchAndBuildNode(req, lockedVersion, warnings) ?: continue
            if (nodeInfo.artifact.type == ArtifactType.UNKNOWN && nodeInfo.artifact.repositoryUrl.startsWith("redirect:")) {
                val parts = nodeInfo.artifact.repositoryUrl.removePrefix("redirect:").split("|")
                if (parts.size == 3) {
                    pass2Queue.addLast(QueueEntry(req.copy(groupId = parts[0], artifactId = parts[1], versionConstraint = parts[2]), depth + 1))
                    continue
                }
            }

            if (nodeInfo.capabilities.isNotEmpty()) {
                declaredCapabilities[nodeInfo.artifact.coordinate] = nodeInfo.capabilities
            }

            if (nodeInfo.artifact.type != ArtifactType.POM && !finalArtifactsByKey.containsKey(key)) {
                finalArtifactsByKey[key] = nodeInfo.artifact
            }

            if (req.isTransitive) {
                nodeInfo.childDeps.forEach { child ->
                    val excluded = req.exclusions.any { it.matches(child.groupId, child.artifactId) }
                    if (!excluded) {
                        pass2Queue.addLast(QueueEntry(child, depth + 1))
                    }
                }
            }
        }

        // Adjust isProvidedOnly if any non-provided branch touched the key
        val adjustedArtifacts = finalArtifactsByKey.entries.map { (key, artifact) ->
            val scopes = scopeAggByKey[key].orEmpty()
            val nonProvided = scopes.any { it != Scope.PROVIDED && it != Scope.TEST }
            val effectiveScope = when {
                Scope.COMPILE in scopes -> Scope.COMPILE
                Scope.RUNTIME in scopes -> Scope.RUNTIME
                else -> artifact.scope
            }
            artifact.copy(scope = effectiveScope, isProvidedOnly = !nonProvided)
        }

        // Report real version conflicts
        val conflicts = mutableListOf<VersionConflict>()
        requestedVersionsByKey.forEach { (key, list) ->
            val distinctVersions = list.map { it.first }.distinct()
            val winner = winningVersionByKey[key]
            if (distinctVersions.size > 1 && winner != null) {
                val parts = key.split(":")
                conflicts.add(
                    VersionConflict(
                        groupId = parts.getOrElse(0) { "" },
                        artifactId = parts.getOrElse(1) { "" },
                        requestedVersions = distinctVersions,
                        selectedVersion = winner,
                        strategy = strategy.name
                    )
                )
            }
        }

        val deduped = CapabilityResolver.deduplicateCapabilities(adjustedArtifacts, declaredCapabilities, warnings)

        return ResolutionGraph(
            rootRequests = roots,
            resolvedArtifacts = deduped,
            conflicts = conflicts,
            warnings = warnings.distinct()
        )
    }

    private suspend fun resolveConcreteVersion(
        req: DependencyRequest,
        extraConstraints: List<RichVersionConstraint>
    ): String? {
        val raw = req.versionConstraint.trim()
        if (raw.isEmpty()) return null
        if (!VersionRangeResolver.isRange(raw) && extraConstraints.isEmpty()) {
            return raw
        }
        if (VersionRangeResolver.isRange(raw) || extraConstraints.any { it.strictly != null || it.rejects.isNotEmpty() || it.prefer != null }) {
            val metaXml = moduleCache.fetchMavenMetadata(req.groupId, req.artifactId)
            if (metaXml != null) {
                val meta = MavenMetadataParser.parse(metaXml)
                val rich = RichVersionConstraint(
                    strictly = extraConstraints.firstNotNullOfOrNull { it.strictly } ?: req.strictly,
                    require = raw,
                    prefer = extraConstraints.firstNotNullOfOrNull { it.prefer } ?: req.prefer,
                    rejects = (req.reject + extraConstraints.flatMap { it.rejects }).distinct()
                )
                val selected = rich.selectVersion(meta.versions, meta.latest, meta.release)
                if (!selected.isNullOrBlank()) return selected
            }
            if (!VersionRangeResolver.isRange(raw)) return raw
            return raw.trim('[', ']', '(', ')').split(',').firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }
        return raw
    }

    private fun applyRichConstraints(
        candidates: List<String>,
        constraints: List<RichVersionConstraint>,
        warnings: MutableList<String>,
        key: String
    ): String? {
        if (candidates.isEmpty()) return null
        val filtered = candidates.filter { v -> constraints.none { it.isRejected(v) } }
        val pool = if (filtered.isNotEmpty()) filtered else {
            warnings.add("All versions for $key matched a reject constraint; falling back to highest.")
            candidates
        }
        val strictlyRules = constraints.mapNotNull { it.strictly }
        if (strictlyRules.isNotEmpty()) {
            val strictMatches = pool.filter { v -> strictlyRules.all { VersionRangeResolver.matches(v, it) } }
            if (strictMatches.isNotEmpty()) {
                return strictMatches.maxWithOrNull { a, b -> MavenVersion(a).compareTo(MavenVersion(b)) }
            }
        }
        return pool.maxWithOrNull { a, b -> MavenVersion(a).compareTo(MavenVersion(b)) }
    }

    private suspend fun fetchAndBuildNode(
        req: DependencyRequest,
        targetVersion: String,
        warnings: MutableList<String>
    ): ResolvedNodeInfo? {
        val ga = req.groupArtifactKey
        val modulePair = moduleCache.fetchGradleModule(req.groupId, req.artifactId, targetVersion)
        val parsedModule = modulePair?.first?.let { GradleModuleParser.parse(it) }
        val bestVariant = parsedModule?.bestVariantForSdk(targetMinSdk, preferRuntime = (req.scope != Scope.PROVIDED))

        // Follow available-at redirect when the variant delegates binary delivery to another module
        if (bestVariant?.availableAt != null && bestVariant.files.isEmpty()) {
            val avail = bestVariant.availableAt
            return ResolvedNodeInfo(
                artifact = ResolvedArtifact(
                    groupId = avail.group,
                    artifactId = avail.module,
                    version = avail.version,
                    type = ArtifactType.UNKNOWN,
                    scope = req.scope,
                    repositoryUrl = "redirect:${avail.group}|${avail.module}|${avail.version}",
                    isProvidedOnly = (req.scope == Scope.PROVIDED)
                ),
                childDeps = emptyList(),
                capabilities = emptySet()
            )
        }

        val pomPair = pomParser.parseWithParentChain(req.groupId, req.artifactId, targetVersion, targetMinSdk)
        val pom = pomPair?.first

        if (pom?.relocatedTo != null) {
            val (rg, ra, rv) = pom.relocatedTo
            return ResolvedNodeInfo(
                artifact = ResolvedArtifact(
                    groupId = rg,
                    artifactId = ra,
                    version = rv,
                    type = ArtifactType.UNKNOWN,
                    scope = req.scope,
                    repositoryUrl = "redirect:$rg|$ra|$rv",
                    isProvidedOnly = (req.scope == Scope.PROVIDED)
                ),
                childDeps = emptyList(),
                capabilities = emptySet()
            )
        }

        val fallbackRepoUrl = moduleCache.repositoryManager.active().firstOrNull()?.normalizedBaseUrl().orEmpty()
        val repoUrl = modulePair?.second?.ifBlank { fallbackRepoUrl }
            ?: pomPair?.second?.ifBlank { fallbackRepoUrl }
            ?: fallbackRepoUrl
        val explicitType = ArtifactType.fromExtension(req.type)
        val pkg = when {
            explicitType != ArtifactType.UNKNOWN -> explicitType
            bestVariant?.files?.any { it.name.endsWith(".aar") } == true -> ArtifactType.AAR
            bestVariant?.files?.any { it.name.endsWith(".jar") } == true -> ArtifactType.JAR
            pom != null -> ArtifactType.fromPackaging(pom.packaging).let { if (it == ArtifactType.UNKNOWN) ArtifactType.JAR else it }
            else -> ArtifactType.JAR
        }

        val childDeps: List<DependencyRequest> = when {
            bestVariant != null && (bestVariant.dependencies.isNotEmpty() || bestVariant.dependencyConstraints.isNotEmpty()) -> {
                val depConstraintsMap = bestVariant.dependencyConstraints.associateBy { "${it.group}:${it.module}" }
                bestVariant.dependencies.map { gd ->
                    val dc = depConstraintsMap["${gd.group}:${gd.module}"]?.constraint
                    DependencyRequest(
                        groupId = gd.group,
                        artifactId = gd.module,
                        versionConstraint = gd.constraint.effectiveConstraint(),
                        scope = if (req.scope == Scope.PROVIDED) Scope.PROVIDED else Scope.COMPILE,
                        exclusions = (req.exclusions + gd.excludes).distinct(),
                        isTransitive = true,
                        requestedBy = "$ga:$targetVersion",
                        classifier = gd.classifier,
                        strictly = gd.constraint.strictly ?: dc?.strictly,
                        prefer = gd.constraint.prefer ?: dc?.prefer,
                        reject = (gd.constraint.rejects + (dc?.rejects ?: emptyList())).distinct()
                    )
                }
            }
            pom != null -> pom.dependencies.map { child ->
                child.copy(
                    scope = if (req.scope == Scope.PROVIDED) Scope.PROVIDED else child.scope,
                    exclusions = (req.exclusions + child.exclusions).distinct()
                )
            }
            else -> {
                warnings.add("Metadata missing for $ga:$targetVersion; attempting direct binary resolution.")
                emptyList()
            }
        }

        val caps = bestVariant?.capabilities?.map { "${it.group}:${it.name}" }?.toSet().orEmpty()
        val artifact = ResolvedArtifact(
            groupId = req.groupId,
            artifactId = req.artifactId,
            version = targetVersion,
            type = pkg,
            scope = req.scope,
            repositoryUrl = repoUrl,
            transitiveDeps = childDeps,
            isProvidedOnly = (req.scope == Scope.PROVIDED),
            classifier = req.classifier
        )
        return ResolvedNodeInfo(artifact, childDeps, caps)
    }

    companion object {
        private const val MAX_NODES = 5000
        private const val MAX_DEPTH = 200
    }
}

class CachedGraphResolver(
    private val graphResolver: GraphResolver,
    private val cacheStore: GraphCacheStore,
    private val repositoryManager: RepositoryManager,
    private val targetMinSdk: Int
) {
    suspend fun resolve(roots: List<DependencyRequest>, useCache: Boolean = true): ResolutionGraph {
        if (roots.isEmpty()) return ResolutionGraph(emptyList(), emptyList(), emptyList())
        val key = GraphCacheKey(
            requests = roots.map { r ->
                val ex = r.exclusions.joinToString(",") { "${it.groupId}:${it.artifactId}" }
                "${r.coordinate}:${r.scope.name}:${r.strictly.orEmpty()}:${r.prefer.orEmpty()}:${r.reject.joinToString(",")}:$ex"
            },
            minSdk = targetMinSdk,
            repos = repositoryManager.signature(),
            conflictStrategy = graphResolver.strategy.name,
            extraSalt = "v3-repo-aware"
        )
        if (useCache) {
            cacheStore.get(key)?.let { cached ->
                AppAgentLogger.i("GraphResolver", "Dependency graph cache HIT (${cached.artifacts.size} artifacts)")
                return ResolutionGraph(roots, cached.artifacts, cached.conflicts, cached.warnings)
            }
        }
        val graph = graphResolver.resolve(roots)
        if (useCache && graph.resolvedArtifacts.isNotEmpty()) {
            cacheStore.put(key, graph)
        }
        return graph
    }
}

class ArtifactDownloader(
    private val cache: DependencyCache,
    private val fetcher: HttpFetcherResilient,
    private val repositoryManager: RepositoryManager,
    private val verification: VerificationMetadata,
    private val moduleCache: ModuleCacheManager? = null
) {
    private val semaphore = Semaphore(4)

    suspend fun downloadAll(
        graph: ResolutionGraph,
        onProgress: (String) -> Unit = {}
    ): ResolutionResult = coroutineScope {
        var downloaded = 0
        var cached = 0
        val failed = mutableListOf<String>()
        val finalArtifacts = mutableListOf<ResolvedArtifact>()

        val jobs = graph.resolvedArtifacts.map { artifact ->
            async {
                semaphore.withPermit {
                    resolveSingleArtifact(artifact, onProgress)
                }
            }
        }

        jobs.awaitAll().forEach { (updated, wasCached, err) ->
            if (updated != null) {
                finalArtifacts.add(updated)
                if (wasCached) cached++ else downloaded++
            } else if (err != null) {
                failed.add(err)
            }
        }

        ResolutionResult(
            success = failed.isEmpty(),
            graph = graph.copy(resolvedArtifacts = finalArtifacts),
            downloadedCount = downloaded,
            cachedCount = cached,
            failedCoordinates = failed,
            errorMessage = if (failed.isEmpty()) null else "Failed to download ${failed.size} artifact(s): ${failed.joinToString()}"
        )
    }

    private suspend fun resolveSingleArtifact(
        artifact: ResolvedArtifact,
        onProgress: (String) -> Unit
    ): Triple<ResolvedArtifact?, Boolean, String?> {
        val typesToTry = listOf(artifact.type, if (artifact.type == ArtifactType.AAR) ArtifactType.JAR else ArtifactType.AAR)

        for (type in typesToTry) {
            val cachedFile = cache.getCachedArtifact(
                artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier
            )
            if (cachedFile != null && isValidZipArchive(cachedFile)) {
                verification.verifyOrRecord(artifact.coordinate, cachedFile)
                return Triple(artifact.copy(type = type, localPath = cachedFile.absolutePath), true, null)
            }
        }

        onProgress("Downloading ${artifact.coordinate}...")
        val normArtifactRepo = artifact.repositoryUrl.trimEnd('/')
        val repos = repositoryManager.active().sortedBy {
            if (it.normalizedBaseUrl() == normArtifactRepo) -1 else it.priority
        }
        if (repos.isEmpty()) {
            return Triple(null, false, "${artifact.coordinate} (no active Maven repositories configured)")
        }

        // Resolve timestamped -SNAPSHOT version filename if present
        val resolvedSnapshotVersion = if (artifact.version.endsWith("-SNAPSHOT") && moduleCache != null) {
            resolveSnapshotFileVersion(artifact, repos)
        } else null

        val lock = cache.layout.lockFor("dl:${artifact.coordinate}")
        lock.lock()
        try {
            // Re-check cache after acquiring lock in case concurrent task finished it
            for (type in typesToTry) {
                val cachedFile = cache.getCachedArtifact(
                    artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier
                )
                if (cachedFile != null) {
                    if (isValidZipArchive(cachedFile)) {
                        verification.verifyOrRecord(artifact.coordinate, cachedFile)
                        return Triple(artifact.copy(type = type, localPath = cachedFile.absolutePath), true, null)
                    } else {
                        cache.evictArtifact(artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier)
                    }
                }
            }

            for (type in typesToTry) {
                val target = cache.layout.artifactFile(
                    artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier
                )
                for (repo in repos) {
                    currentCoroutineContext().ensureActive()
                    val primaryUrl = if (resolvedSnapshotVersion != null) {
                        val ext = if (type == ArtifactType.AAR) "aar" else "jar"
                        val clsPart = if (artifact.classifier.isNullOrBlank()) "" else "-${artifact.classifier}"
                        "${repo.artifactBaseUrl(artifact.groupId, artifact.artifactId, artifact.version)}/${artifact.artifactId}-$resolvedSnapshotVersion$clsPart.$ext"
                    } else {
                        repo.binaryUrl(artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier)
                    }

                    val ok = try {
                        fetcher.downloadToFile(primaryUrl, target)
                        isValidZipArchive(target) && verifyOptionalSha1(repo.sha1Url(primaryUrl), target)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        false
                    }

                    if (ok && target.exists() && target.length() > 0) {
                        verification.verifyOrRecord(artifact.coordinate, target)
                        return Triple(
                            artifact.copy(
                                type = type,
                                repositoryUrl = repo.normalizedBaseUrl(),
                                localPath = target.absolutePath,
                                sha256 = verification.getSha256(target)
                            ),
                            false,
                            null
                        )
                    } else {
                        cache.evictArtifact(artifact.groupId, artifact.artifactId, artifact.version, type, artifact.classifier)
                    }
                }
            }
        } finally {
            lock.unlock()
        }
        return Triple(null, false, artifact.coordinate)
    }

    private suspend fun resolveSnapshotFileVersion(artifact: ResolvedArtifact, repos: List<Repository>): String? {
        val snapPair = moduleCache?.fetchSnapshotMetadata(
            artifact.groupId, artifact.artifactId, artifact.version, artifact.repositoryUrl
        ) ?: return null
        val meta = MavenMetadataParser.parse(snapPair.first)
        val exact = meta.snapshotVersions.firstOrNull {
            it.classifier == artifact.classifier && (it.extension == "aar" || it.extension == "jar")
        }?.value
        if (!exact.isNullOrBlank()) return exact
        val ts = meta.snapshotTimestamp
        val bn = meta.snapshotBuildNumber
        if (!ts.isNullOrBlank() && !bn.isNullOrBlank()) {
            return artifact.version.removeSuffix("-SNAPSHOT") + "-$ts-$bn"
        }
        return null
    }

    private suspend fun verifyOptionalSha1(sha1Url: String, targetFile: File): Boolean {
        val remoteSha1 = fetcher.getText(sha1Url)?.trim()?.substringBefore(' ')?.lowercase() ?: return true
        if (remoteSha1.length != 40 || !remoteSha1.all { it in '0'..'9' || it in 'a'..'f' }) return true
        val actualSha1 = sha1(targetFile)
        if (!actualSha1.equals(remoteSha1, ignoreCase = true)) {
            AppAgentLogger.w("ArtifactDownloader", "SHA1 mismatch for ${targetFile.name}: expected $remoteSha1, got $actualSha1")
            return false
        }
        return true
    }

    private fun sha1(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isValidZipArchive(file: File): Boolean {
        if (!file.exists() || file.length() < 22) return false
        return runCatching {
            ZipFile(file).use { zf ->
                zf.entries().hasMoreElements()
            }
        }.getOrDefault(false)
    }
}
