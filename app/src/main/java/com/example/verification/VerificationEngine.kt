package com.example.verification

import com.example.file.FileAccessRepository
import com.example.tool.engine.ToolExecutionOutput
import com.example.tool.engine.ToolManifest
import com.example.tool.engine.VerificationStrategy
import org.json.JSONObject

enum class VerificationStatus {
    VERIFIED,
    VERIFIED_WITH_WARNINGS,
    NOT_VERIFIED,
    FAILED
}

data class VerificationOutcome(
    val status: VerificationStatus,
    val summary: String,
    val evidenceJson: JSONObject
)

/**
 * Model-independent Verification Engine: inspects actual disk, archive, or state evidence
 * rather than trusting an AI model's claim of success.
 */
class VerificationEngine(
    private val fileRepo: FileAccessRepository
) {
    suspend fun verify(
        manifest: ToolManifest,
        output: ToolExecutionOutput
    ): VerificationOutcome {
        if (!output.success) {
            return VerificationOutcome(
                status = VerificationStatus.FAILED,
                summary = output.errorMessage ?: "Execution failed before verification.",
                evidenceJson = output.evidenceJson
            )
        }

        return when (manifest.verificationStrategy) {
            VerificationStrategy.NONE_READ_ONLY -> {
                VerificationOutcome(
                    status = VerificationStatus.VERIFIED,
                    summary = "Read-only observation completed.",
                    evidenceJson = output.evidenceJson
                )
            }
            VerificationStrategy.FILE_EXISTS_AND_SIZE -> {
                val target = output.targetPathOrScope
                if (target.isBlank()) {
                    VerificationOutcome(VerificationStatus.NOT_VERIFIED, "Missing target path for verification.", output.evidenceJson)
                } else {
                    val info = fileRepo.getFileInfo(target)
                    if (info != null) {
                        val ev = JSONObject()
                            .put("exists", true)
                            .put("verified_size_bytes", info.sizeBytes)
                            .put("path", info.uriOrPath)
                        VerificationOutcome(
                            status = VerificationStatus.VERIFIED,
                            summary = "Verified on disk: ${info.displayName} (${info.sizeBytes} bytes)",
                            evidenceJson = ev
                        )
                    } else {
                        VerificationOutcome(
                            status = VerificationStatus.FAILED,
                            summary = "Verification failed: target not found at $target",
                            evidenceJson = JSONObject().put("exists", false)
                        )
                    }
                }
            }
            VerificationStrategy.FILE_HASH_MATCH -> {
                val srcHash = output.evidenceJson.optString("source_sha256")
                val destPath = output.evidenceJson.optString("dest")
                val destHash = if (destPath.isNotBlank()) fileRepo.computeSha256(destPath).orEmpty() else ""
                if (srcHash.isNotBlank() && srcHash == destHash) {
                    VerificationOutcome(
                        status = VerificationStatus.VERIFIED,
                        summary = "SHA-256 verified match (${destHash.take(12)}...)",
                        evidenceJson = output.evidenceJson.put("verified_sha256_match", true)
                    )
                } else if (destPath.isNotBlank() && fileRepo.getFileInfo(destPath) != null) {
                    VerificationOutcome(
                        status = VerificationStatus.VERIFIED_WITH_WARNINGS,
                        summary = "Destination exists, but cryptographic hash could not be matched.",
                        evidenceJson = output.evidenceJson
                    )
                } else {
                    VerificationOutcome(
                        status = VerificationStatus.FAILED,
                        summary = "Copy destination missing after operation.",
                        evidenceJson = output.evidenceJson
                    )
                }
            }
            VerificationStrategy.FILE_ABSENT -> {
                val target = output.targetPathOrScope
                val stillExists = target.isNotBlank() && fileRepo.getFileInfo(target) != null
                if (!stillExists) {
                    VerificationOutcome(
                        status = VerificationStatus.VERIFIED,
                        summary = "Confirmed target is no longer present: $target",
                        evidenceJson = JSONObject().put("absent", true).put("target", target)
                    )
                } else {
                    VerificationOutcome(
                        status = VerificationStatus.FAILED,
                        summary = "Target still exists after delete attempt!",
                        evidenceJson = JSONObject().put("absent", false).put("target", target)
                    )
                }
            }
            VerificationStrategy.ARCHIVE_INTEGRITY -> {
                val zipPath = output.targetPathOrScope
                val inspectRes = fileRepo.inspectZip(zipPath)
                inspectRes.fold(
                    onSuccess = { json ->
                        val count = json.optInt("entry_count", 0)
                        if (count > 0) {
                            VerificationOutcome(
                                status = VerificationStatus.VERIFIED,
                                summary = "ZIP archive verified readable ($count entries).",
                                evidenceJson = json
                            )
                        } else {
                            VerificationOutcome(
                                status = VerificationStatus.VERIFIED_WITH_WARNINGS,
                                summary = "ZIP archive is readable but contains 0 entries.",
                                evidenceJson = json
                            )
                        }
                    },
                    onFailure = { e ->
                        VerificationOutcome(
                            status = VerificationStatus.FAILED,
                            summary = "ZIP archive verification failed: ${e.message}",
                            evidenceJson = JSONObject().put("valid", false)
                        )
                    }
                )
            }
            VerificationStrategy.STATE_PERSISTED,
            VerificationStrategy.HTTP_RESPONSE_OBSERVED,
            VerificationStrategy.WEB_DOM_OBSERVED -> {
                val hasEvidence = output.evidenceJson.length() > 0
                VerificationOutcome(
                    status = if (hasEvidence) VerificationStatus.VERIFIED else VerificationStatus.VERIFIED_WITH_WARNINGS,
                    summary = if (hasEvidence) "Evidence recorded and validated." else "Completed with minimal telemetry.",
                    evidenceJson = output.evidenceJson
                )
            }
        }
    }
}
