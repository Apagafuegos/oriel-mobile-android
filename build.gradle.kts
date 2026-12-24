plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

val ktlint: Configuration by configurations.creating
dependencies {
    ktlint("com.pinterest.ktlint:ktlint-cli:1.8.0") {
        attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL)) }
    }
}
val detekt: Configuration by configurations.creating
dependencies { detekt("io.gitlab.arturbosch.detekt:detekt-cli:1.23.8") }
tasks.register<JavaExec>("detekt") {
    group = "verification"
    classpath = detekt
    mainClass = "io.gitlab.arturbosch.detekt.cli.Main"
    args("--input", "app/src,core", "--excludes", "**/build/**", "--config", "detekt.yml")
    args("--build-upon-default-config")
}
for ((name, options) in mapOf("ktlint" to emptyList(), "ktlintFormat" to listOf("--format"))) {
    tasks.register<JavaExec>(name) {
        group = "verification"
        classpath = ktlint
        mainClass = "com.pinterest.ktlint.Main"
        jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
        args(options + listOf("**/src/**/*.kt", "**/*.gradle.kts", "!**/build/**"))
    }
}
