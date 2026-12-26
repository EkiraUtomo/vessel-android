package com.vessel.app.model

enum class BootstrapStepId {
    BOOTSTRAP,
    PROOT_DISTRO,
    ARCH_LINUX,
    VERIFY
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
            BootstrapStep(BootstrapStepId.BOOTSTRAP, "Bootstrap runtime"),
            BootstrapStep(BootstrapStepId.PROOT_DISTRO, "Install proot-distro"),
            BootstrapStep(BootstrapStepId.ARCH_LINUX, "Install Arch Linux"),
            BootstrapStep(BootstrapStepId.VERIFY, "Verify login and bash")
        )
    }
}

data class CoreFileInfo(
    val installed: Boolean = false,
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val updatedAt: String = "",
    val source: String = ""
)
