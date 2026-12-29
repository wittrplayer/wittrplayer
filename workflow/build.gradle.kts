// The rig of the workflow tests (docs/WORKFLOW_TESTS.md). A program for the PC: it is no part of the app and of nothing users install.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

dependencies {
    implementation(libs.gson)
    testImplementation(libs.junit)
}

application {
    mainClass = "com.wittrplayer.workflow.MainKt"
}

tasks.named<JavaExec>("run") {
    // The rig installs the workflow build of the app, so that is built first. `-Pworkflow.flavour=foss` tests the build without Google
    val flavour = (findProperty("workflow.flavour") as String?) ?: "play"
    dependsOn(":app:assemble${flavour.replaceFirstChar { it.uppercase() }}Workflow")
    workingDir = rootDir
    systemProperty("workflow.apk", rootDir.resolve("app/build/outputs/apk/$flavour/workflow/app-$flavour-workflow.apk").path)
    systemProperty("workflow.root", rootDir.path)
}
