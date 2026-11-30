import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode

plugins {
    id("java")
    alias(libs.plugins.kotlin)
    alias(libs.plugins.intelliJPlatform)
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Let each IDE supply its own default methods for platform interfaces.
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

val localIdePath = providers.gradleProperty("localIdePath")
val jetBrainsPhpIdePath = providers.gradleProperty("jetBrainsPhpIdePath").orNull

dependencies {
    testImplementation(libs.junit)

    intellijPlatform {
        local(localIdePath)
        if (jetBrainsPhpIdePath == null) bundledPlugin("com.jetbrains.php")
    }
    if (jetBrainsPhpIdePath != null) {
        // The optional PhpStorm launcher still needs its SDK when the platform is Raketa.
        compileOnly(fileTree("$jetBrainsPhpIdePath/plugins") {
            include("php/lib/**/*.jar", "php-impl/lib/**/*.jar")
            exclude("**/*-src.jar")
        })
    }
}

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false

    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = providers.gradleProperty("pluginUntilBuild")
        }
    }
}

tasks {
    wrapper {
        gradleVersion = providers.gradleProperty("gradleVersion").get()
    }
    test {
        useJUnit()
        // ./gradlew test -PraketaRoutes=../raketa/.idea/raketa-routes.json — smoke test on a real dump
        providers.gradleProperty("raketaRoutes").orNull?.let { systemProperty("raketa.routes", file(it).absolutePath) }
        providers.gradleProperty("raketaSpxPlugin").orNull?.let { systemProperty("raketa.spxPlugin", file(it).absolutePath) }
        providers.gradleProperty("raketaPhpPlugin").orNull?.let { systemProperty("raketa.phpPlugin", file(it).absolutePath) }
    }
}
