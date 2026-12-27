plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

tasks.register<Exec>("checkNoEmoji") {
    group = "verification"
    description = "Fails the build if any disallowed Unicode emoji appears in code, resources, or docs."
    commandLine("python3", "${rootDir}/scripts/check_no_emoji.py")
}
