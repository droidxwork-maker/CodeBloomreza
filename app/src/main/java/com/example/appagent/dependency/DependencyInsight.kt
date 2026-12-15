package com.example.appagent.dependency

/**
 * Dependency introspection utility matching CodeBloom's DependencyInsight:
 * traces shortest dependency paths, version conflicts, and full tree output.
 */
object DependencyInsight {
    data class InsightResult(
        val groupId: String,
        val artifactId: String,
        val isResolved: Boolean,
        val resolvedArtifact: ResolvedArtifact? = null,
        val paths: List<List<String>> = emptyList(),
        val conflict: VersionConflict? = null
    ) {
        fun formatReport(): String = buildString {
            appendLine("=== Dependency Insight: $groupId:$artifactId ===")
            if (!isResolved || resolvedArtifact == null) {
                appendLine("Status: NOT IN GRAPH")
                return@buildString
            }
            appendLine("Selected: ${resolvedArtifact.coordinate} [${resolvedArtifact.type.name}, ${resolvedArtifact.scope.name}]")
            if (resolvedArtifact.repositoryUrl.isNotBlank()) {
                appendLine("Repository: ${resolvedArtifact.repositoryUrl}")
            }
            if (resolvedArtifact.isProvidedOnly) {
                appendLine("Packaging: compileOnly / provided (excluded from APK)")
            }
            conflict?.let { c ->
                appendLine("Conflict Strategy: ${c.strategy}")
                appendLine("Requested Versions: ${c.requestedVersions.joinToString(", ")} -> Winner: ${c.selectedVersion}")
            }
            if (paths.isNotEmpty()) {
                appendLine("Requested via:")
                paths.take(8).forEach { path ->
                    appendLine("  • ${path.joinToString(" -> ")}")
                }
                if (paths.size > 8) {
                    appendLine("  ... and ${paths.size - 8} more path(s)")
                }
            }
        }.trimEnd()
    }

    fun inspect(graph: ResolutionGraph, groupId: String, artifactId: String): InsightResult {
        val targetG = groupId.trim()
        val targetA = artifactId.trim()
        val artifact = graph.resolvedArtifacts.firstOrNull {
            it.groupId.equals(targetG, ignoreCase = true) && it.artifactId.equals(targetA, ignoreCase = true)
        }
        val conflict = graph.conflicts.firstOrNull {
            it.groupId.equals(targetG, ignoreCase = true) && it.artifactId.equals(targetA, ignoreCase = true)
        }
        if (artifact == null) {
            return InsightResult(targetG, targetA, isResolved = false, conflict = conflict)
        }

        // Build reverse adjacency parent map: childKey -> set of parent descriptors
        val parentsOf = LinkedHashMap<String, MutableSet<String>>()
        val artByKey = graph.resolvedArtifacts.associateBy { it.groupArtifactKey }

        graph.rootRequests.forEach { r ->
            parentsOf.getOrPut(r.groupArtifactKey) { linkedSetOf() }.add("root (${r.versionConstraint})")
        }
        graph.resolvedArtifacts.forEach { parent ->
            parent.transitiveDeps.forEach { child ->
                parentsOf.getOrPut(child.groupArtifactKey) { linkedSetOf() }.add(parent.coordinate)
            }
        }

        // BFS backwards from target artifact to "root (...)" up to depth 8
        val paths = mutableListOf<List<String>>()
        val targetKey = artifact.groupArtifactKey
        val queue = ArrayDeque<List<String>>()
        queue.addLast(listOf(artifact.coordinate))
        var expansions = 0
        while (queue.isNotEmpty() && paths.size < 12 && expansions < 250) {
            val curPath = queue.removeFirst()
            expansions++
            val headCoord = curPath.first()
            val headKey = headCoord.split(":").let { if (it.size >= 2) "${it[0]}:${it[1]}" else headCoord }
            val directParents = parentsOf[headKey].orEmpty()
            if (directParents.isEmpty()) {
                paths.add(curPath)
                continue
            }
            for (p in directParents) {
                if (p.startsWith("root (")) {
                    paths.add(listOf(p) + curPath)
                } else {
                    val pParts = p.split(":")
                    val pKey = if (pParts.size >= 2) "${pParts[0]}:${pParts[1]}" else p
                    val canonicalCoord = artByKey[pKey]?.coordinate ?: p
                    if (canonicalCoord !in curPath && curPath.size < 8) {
                        queue.addLast(listOf(canonicalCoord) + curPath)
                    }
                }
            }
        }

        return InsightResult(
            groupId = artifact.groupId,
            artifactId = artifact.artifactId,
            isResolved = true,
            resolvedArtifact = artifact,
            paths = paths.distinct(),
            conflict = conflict
        )
    }

    fun formatTree(graph: ResolutionGraph, maxDepth: Int = 5): String = buildString {
        if (graph.resolvedArtifacts.isEmpty()) {
            append("(Empty dependency graph)")
            return@buildString
        }
        val byKey = graph.resolvedArtifacts.associateBy { it.groupArtifactKey }
        fun appendNode(coordOrReq: DependencyRequest, prefix: String, isLast: Boolean, depth: Int, trail: Set<String>) {
            val resolved = byKey[coordOrReq.groupArtifactKey]
            val connector = if (isLast) "└── " else "├── "
            val label = if (resolved != null) {
                val badge = buildString {
                    append(resolved.type.name)
                    if (resolved.isProvidedOnly) append(", provided")
                    if (resolved.version != coordOrReq.versionConstraint && coordOrReq.versionConstraint.isNotBlank()) {
                        append(", requested=${coordOrReq.versionConstraint}")
                    }
                }
                "${resolved.coordinate} [$badge]"
            } else {
                "${coordOrReq.coordinate} [unresolved]"
            }
            appendLine("$prefix$connector$label")
            if (resolved == null || depth >= maxDepth || resolved.groupArtifactKey in trail) return
            val nextPrefix = prefix + if (isLast) "    " else "│   "
            val children = resolved.transitiveDeps
            children.forEachIndexed { idx, child ->
                appendNode(child, nextPrefix, idx == children.lastIndex, depth + 1, trail + resolved.groupArtifactKey)
            }
        }

        appendLine("Root Dependencies (${graph.rootRequests.size}, total resolved=${graph.resolvedArtifacts.size}):")
        graph.rootRequests.forEachIndexed { idx, root ->
            appendNode(root, "", idx == graph.rootRequests.lastIndex, 0, emptySet())
        }
    }.trimEnd()
}
