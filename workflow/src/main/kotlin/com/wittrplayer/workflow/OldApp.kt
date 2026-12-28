package com.wittrplayer.workflow

import java.io.File

/**
 * The version of the app that a user updates from. It is built on this PC, once, from the history of the repository, as a workflow build
 * with the same hook: a copy of the repository in the output folder goes back to [COMMIT], and the build type and the hook of today are put
 * into it. Nothing in the repository itself changes.
 */
class OldApp(private val root: File, private val out: File) {

    @Synchronized
    fun apk(): File {
        val apk = out.resolve("old-app-$COMMIT.apk")
        if (apk.isFile) return apk
        println("Building the older version of the app, once. That takes a few minutes")
        val copy = out.resolve("old-app")
        val isWindows = System.getProperty("os.name").startsWith("Windows")
        if (!copy.resolve(".git").isDirectory) exec(listOf("git", "clone", "--quiet", root.path, copy.path), 600)
        exec(listOf("git", "-C", copy.path, "checkout", "--quiet", "--force", COMMIT), 300)
        val time = exec(listOf("git", "-C", copy.path, "log", "-1", "--format=%ct")).trim()
        if (time.toLongOrNull() == null) throw RigProblem("The history of the repository has no commit $COMMIT. Get all of it: git fetch --unshallow")
        val script = copy.resolve("app/build.gradle.kts")
        script.writeText(script.readText().replaceFirst("    buildTypes {", "    buildTypes {\n" + BUILD_TYPE))
        root.resolve("app/src/workflow").copyRecursively(copy.resolve("app/src/workflow"), overwrite = true)
        root.resolve("local.properties").takeIf { it.isFile }?.copyTo(copy.resolve("local.properties"), overwrite = true)
        val gradle = listOf("--project-dir", copy.path, "--no-daemon", "-q", ":app:assemblePlayWorkflow", "-PbuildSeconds=$time")
        val start = if (isWindows) listOf("cmd", "/c", copy.resolve("gradlew.bat").path) else listOf("sh", copy.resolve("gradlew").path)
        val said = exec(start + gradle, 1800, mapOf("JAVA_HOME" to System.getProperty("java.home")))
        val made = copy.resolve("app/build/outputs/apk/play/workflow/app-play-workflow.apk")
        if (!made.isFile) throw RigProblem("The older version of the app could not be built: ${said.takeLast(400)}")
        made.copyTo(apk, overwrite = true)
        return apk
    }

    companion object {
        /** 2026-12-26, with database version 24: the update to the version of today changes the database. */
        const val COMMIT = "0fa1353160b33a2d11545ffd6633ce5f4bd5fcfb"
        private const val BUILD_TYPE = """        create("workflow") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".workflow"
            matchingFallbacks += "debug"
        }
"""
    }
}
