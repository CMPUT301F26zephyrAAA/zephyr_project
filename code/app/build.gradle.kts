plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.google.gms.google-services")
}

android {
    namespace = "com.example.zephyrcampsites"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.zephyrcampsites"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation("androidx.webkit:webkit:1.16.0")
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.16.1")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.firestore)
    implementation("com.google.firebase:firebase-auth") {
        version { strictly("24.2.0") } // Firebase Auth 25 requires newer Kotlin metadata.
    }
    implementation("com.google.firebase:firebase-functions")
    implementation("com.google.firebase:firebase-messaging")
    implementation("io.github.g0dkar:qrcode-kotlin:4.5.0")
    implementation("io.github.kalinjul.easyqrscan:scanner:0.7.2")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.android.gms:play-services-location:21.4.0")
    implementation("com.google.firebase:firebase-storage")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.24.0")
    implementation("org.maplibre.gl:android-sdk:13.5.4")

}

// Compose windows reset LocalDensity. Route app overlays through the wrappers that restore it.
val verifyAccessibilityOverlays by tasks.registering {
    val sources = fileTree("src/main") {
        include("**/*.kt")
    }
    val appDirectory = projectDir
    val wrapper = file("src/main/java/com/example/zephyrcampsites/AppTextOverlays.kt")
    inputs.files(sources)

    doLast {
        val overlayNames = "AlertDialog|DatePickerDialog|Dialog|DropdownMenu|ExposedDropdownMenu"
        val aliasImport = Regex(
            """(?m)^\s*import\s+androidx\.compose\.[\w.]+\.($overlayNames)\s+as\s+(\w+)\s*$"""
        )
        val directCall = Regex("""\b($overlayNames)\s*\(""")
        val violations = sources.files.sortedBy { it.path }.flatMap { source ->
            if (source == wrapper) {
                return@flatMap emptyList()
            }
            val code = source.readText().replace(Regex("""(?m)^\s*//[^\r\n]*""")) { match ->
                match.value.map { if (it == '\r' || it == '\n') it else ' ' }.joinToString("")
            }
            val calls = directCall.findAll(code).toList() + aliasImport.findAll(code).flatMap { alias ->
                val name = Regex.escape(alias.groupValues[2])
                Regex("""\b$name\s*\(""").findAll(code)
            }.toList()
            calls.map { call ->
                val line = code.take(call.range.first).count { it == '\n' } + 1
                "${source.relativeTo(appDirectory)}:$line"
            }
        }
        check(violations.isEmpty()) {
            "Use the App overlay wrappers to keep Accessibility Mode text scaling:\n" +
                violations.joinToString("\n")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(verifyAccessibilityOverlays)
}
