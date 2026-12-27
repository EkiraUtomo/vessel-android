package com.vessel.app.model

enum class BootstrapStepId {
    VERIFY_PROOT,
    DOWNLOAD_ROOTFS,
    EXTRACT_ROOTFS,
    VERIFY_ARCH
}

enum class StepStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED
}

data class BootstrapStep(
    val id: BootstrapStepId,
    val label: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = ""
)

data class BootstrapState(
    val isComplete: Boolean = false,
    val running: Boolean = false,
    val steps: List<BootstrapStep> = defaultSteps(),
    val currentMessage: String = "Ready to set up environment",
    val errorMessage: String? = null
) {
    val progress: Float
        get() {
            if (steps.isEmpty()) return 0f
            val score = steps.sumOf {
                when (it.status) {
                    StepStatus.DONE -> 1.0
                    StepStatus.RUNNING -> 0.5
                    else -> 0.0
                }
            }
            return (score / steps.size.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    companion object {
        fun defaultSteps(): List<BootstrapStep> = listOf(
            BootstrapStep(BootstrapStepId.VERIFY_PROOT, "Verify proot runtime"),
            BootstrapStep(BootstrapStepId.DOWNLOAD_ROOTFS, "Download Arch Linux rootfs"),
            BootstrapStep(BootstrapStepId.EXTRACT_ROOTFS, "Extract Arch Linux rootfs"),
            BootstrapStep(BootstrapStepId.VERIFY_ARCH, "Verify Arch Linux bash")
        )
    }
}

data class CoreFileInfo(
    val installed: Boolean = false,
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val updatedAt: String = "",
    val source: String = "",
    val sha256Prefix: String = "",
    val lineCount: Int = 0
)

data class CoreInstallResult(
    val sha256: String,
    val lineCount: Int,
    val corePath: String,
    val wrappedPath: String
) {
    val hashPrefix: String
        get() = sha256.take(12)
}

data class VesselDiagnostics(
    val versionName: String,
    val versionCode: Long,
    val assetHashPrefix: String?,
    val assetLineCount: Int?,
    val installedHashPrefix: String?,
    val installedLineCount: Int?,
    val hashesMatch: Boolean,
    val bootstrapReady: Boolean,
    val prootReady: Boolean,
    val archRootfsReady: Boolean,
    val lastExitCode: Int?,
    val lastError: String?
)
