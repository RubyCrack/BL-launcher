package com.ruben.launcherruby.ui.home.memory

internal data class ProcessSnapshot(
    val packageNames: List<String>,
    val importance: Int
)

internal data class ApplicationSnapshot(
    val packageName: String,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val enabled: Boolean,
    val hasDeclaredServices: Boolean
)

internal object HomeMemoryOptimizationPolicy {

    fun selectCandidates(
        processes: List<ProcessSnapshot>,
        applications: Map<String, ApplicationSnapshot>,
        protectedPackages: Set<String>,
        cachedImportanceThreshold: Int
    ): Set<String> {
        val normalizedProtected = protectedPackages
            .mapTo(hashSetOf()) { it.trim() }
        val importanceByPackage = linkedMapOf<String, Int>()
        val packagesInSharedProcesses = hashSetOf<String>()

        processes.forEach { process ->
            val processPackages = process.packageNames
                .mapTo(linkedSetOf()) { it.trim() }
                .filterTo(linkedSetOf()) { it.isNotBlank() }
            if (processPackages.size != 1) {
                packagesInSharedProcesses += processPackages
            }
            processPackages.forEach { packageName ->
                val currentImportance = importanceByPackage[packageName]
                if (currentImportance == null || process.importance < currentImportance) {
                    importanceByPackage[packageName] = process.importance
                }
            }
        }

        return importanceByPackage.mapNotNullTo(linkedSetOf()) { (packageName, importance) ->
            val application = applications[packageName]
            packageName.takeIf {
                importance >= cachedImportanceThreshold &&
                    packageName !in normalizedProtected &&
                    packageName !in packagesInSharedProcesses &&
                    !isVendorPackage(packageName) &&
                    application != null &&
                    application.enabled &&
                    !application.isSystemApp &&
                    !application.isUpdatedSystemApp &&
                    !application.hasDeclaredServices
            }
        }
    }

    private fun isVendorPackage(packageName: String): Boolean =
        packageName == "android" ||
            packageName.startsWith("com.android.") ||
            packageName.startsWith("com.jancar.")
}
