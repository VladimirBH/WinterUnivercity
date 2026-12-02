import java.net.URI

plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.3.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.0"
}

val catalogAssets = layout.buildDirectory.dir("generated/catalogAssets")
val bundledCatalog = rootProject.file("../backend/catalog.json")
fun catalogMedia(value: Any?): Sequence<String> = when (value) {
    is Map<*, *> -> value.values.asSequence().flatMap(::catalogMedia)
    is List<*> -> value.asSequence().flatMap(::catalogMedia)
    is String -> sequenceOf(value).filter {
        it.startsWith("/media/") && it.substringAfterLast('.').lowercase() in setOf("glb", "jpg", "jpeg", "png", "webp")
    }
    else -> emptySequence()
}
val bundleCatalog by tasks.registering(Sync::class) {
    from(bundledCatalog, rootProject.file("../backend/ar-sites.json"), rootProject.file("../backend/marker-anchors.json"))
    from(rootProject.file("..")) {
        val paths = catalogMedia(groovy.json.JsonSlurper().parse(bundledCatalog)).map {
            val relative = URI(it).path.removePrefix("/media/")
            if ('/' in relative) relative else "backend/media/$relative"
        }.toSet()
        include(paths)
        into("guide-media")
    }
    into(catalogAssets)
}
val mapKitApiKey = providers.environmentVariable("MAPKIT_API_KEY")
    .filter { it.isNotBlank() }
    .orElse(providers.gradleProperty("MAPKIT_API_KEY"))
    .map { it.trim() }
    .getOrElse("")
val mapKitEnabled = mapKitApiKey.isNotBlank()
val backendUrl = providers.environmentVariable("SKVOZ_BACKEND_URL")
    .filter { it.isNotBlank() }
    .orElse(providers.gradleProperty("SKVOZ_BACKEND_URL"))
    .map { it.trim().trimEnd('/') }
    .getOrElse("")
if (backendUrl.isNotEmpty()) {
    val uri = URI(backendUrl)
    require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null &&
        uri.rawQuery == null && uri.rawFragment == null && uri.path.isEmpty()) {
        "SKVOZ_BACKEND_URL must be an HTTPS origin, for example https://guide.example.org"
    }
}

android {
    namespace = "ru.winterunivercity.throughtheages"
    compileSdk = 36

    defaultConfig {
        buildConfigField("String", "BACKEND_URL", "\"$backendUrl\"")
        val arcoreKey = providers.environmentVariable("ARCORE_API_KEY").orElse(providers.gradleProperty("ARCORE_API_KEY")).getOrElse("")
        manifestPlaceholders["arcoreKey"] = arcoreKey
        buildConfigField("boolean", "GEOSPATIAL_CONFIGURED", arcoreKey.isNotBlank().toString())
        applicationId = "ru.winterunivercity.throughtheages"
        minSdk = if (mapKitEnabled) 26 else 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        if (mapKitEnabled) {
            val escapedKey = mapKitApiKey.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n")
            buildConfigField("String", "MAPKIT_API_KEY", "\"$escapedKey\"")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets.getByName("main") {
        assets.srcDir(catalogAssets)
        if (mapKitEnabled) {
            java.srcDir("src/mapkit/java")
            res.srcDir("src/mapkit/res")
        } else {
            java.srcDir("src/keyless/java")
        }
    }
}

tasks.named("preBuild") { dependsOn(bundleCatalog) }

android.compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("com.google.android.gms:play-services-location:21.0.1")
    implementation("org.opencv:opencv:4.12.0")
    implementation("io.github.sceneview:arsceneview:4.18.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    if (mapKitEnabled) implementation("com.yandex.android:maps.mobile:4.45.0-lite")
}
