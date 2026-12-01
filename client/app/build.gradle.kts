// Configures Android variants, local connectivity and the release backend URL gate.
import java.net.URI

plugins {
    id("com.google.devtools.ksp")
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val configuredBackendUrl = providers.gradleProperty("BACKEND_BASE_URL")
val backendBaseUrl = configuredBackendUrl.orElse("http://10.0.2.2:8001/").get()
val googleServerClientId = providers.gradleProperty("GOOGLE_SERVER_CLIENT_ID").orElse("").get()

android {
    namespace = "com.hellobutler.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.hellobutler.app.dev"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
        buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"$googleServerClientId\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        // Release APK and bundle tasks share this variant's pre-build dependency.
        val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
        val validateBackendUrl = tasks.register("validate${suffix}BackendUrl") {
            val releaseUrl = configuredBackendUrl.orElse("")
            doLast {
                val raw = releaseUrl.get()
                val url = runCatching { URI(raw) }.getOrNull()
                if (url == null || url.scheme != "https" || url.host.isNullOrBlank() ||
                    url.userInfo != null || url.query != null || url.fragment != null ||
                    (url.port != -1 && url.port !in 1..65535) || !raw.endsWith("/")
                ) {
                    throw GradleException(
                        "Release builds require an explicit HTTPS BACKEND_BASE_URL ending in /",
                    )
                }
            }
        }
        tasks.matching { it.name == "pre${suffix}Build" }.configureEach {
            dependsOn(validateBackendUrl)
        }
    }
}

dependencies {
    implementation("androidx.room:room-runtime:2.7.0")
    implementation("androidx.room:room-ktx:2.7.0")
    ksp("androidx.room:room-compiler:2.7.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
