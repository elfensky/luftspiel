plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

import java.util.Properties

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

val allAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

android {
    namespace = "io.github.jqssun.airplay"
    compileSdk = 37
    ndkVersion = "27.0.12077973"

    if (localProps.containsKey("storeFile")) {
        signingConfigs {
            create("release") {
                storeFile = file(localProps.getProperty("storeFile"))
                storePassword = localProps.getProperty("storePassword")
                keyAlias = localProps.getProperty("keyAlias")
                keyPassword = localProps.getProperty("keyPassword")
            }
        }
    }

    defaultConfig {
        applicationId = "ren.lav.luftspiel"
        minSdk = 23
        targetSdk = 37
        versionCode = 10500
        versionName = "1.5.0"

        // -Pplay: the build for Google Play, without the video download and the donation link (docs/publishing.md)
        buildConfigField("boolean", "PLAY", "${providers.gradleProperty("play").isPresent}")

        // Addresses, not secrets. A debug build has none and writes the statistics to the log instead;
        // for a test, give -PumamiUrl, -PumamiWebsite and -PglitchtipDsn.
        fun address(name: String, value: String) = buildConfigField("String", name, "\"$value\"")
        address("UMAMI_URL", providers.gradleProperty("umamiUrl").getOrElse("https://umami.lav.ren/api/send"))
        address("UMAMI_WEBSITE", providers.gradleProperty("umamiWebsite").getOrElse(""))
        address("GLITCHTIP_DSN", providers.gradleProperty("glitchtipDsn").getOrElse(""))

        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildTypes {
        debug {
            // installs beside the release; stop the release app during a test, both use port 7000
            applicationIdSuffix = ".dev"
            ndk { abiFilters += allAbis }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            ndk { abiFilters += allAbis }
            buildConfigField("String", "UMAMI_WEBSITE", "\"3c00c1f9-5baa-4840-8e0d-3fcda1167334\"")
            buildConfigField("String", "GLITCHTIP_DSN", "\"https://ca1d12ab0acb4d2d8383c61ca042cb25@glitchtip.lav.ren/8\"")
        }
        // debuggable build with HWASan (arm64) + UBSan in native code
        create("sanitize") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
            externalNativeBuild {
                cmake { arguments += "-DSANITIZE=ON" }
            }
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
        prefab = true
    }

    // Android 13 and later: a language for this app only. A new values-* folder is in the list by itself.
    androidResources.generateLocaleConfig = true

    lint {
        // lintVitalRelease in CI stops at these: a wrong or missing placeholder, a list that is too short, a text that English
        // does not have. A text without a translation is allowed and shows in English.
        fatal += listOf("StringFormatCount", "StringFormatInvalid", "StringFormatMatches", "InconsistentArrays", "ExtraTranslation")
        disable += "MissingTranslation"
    }

    // TvMusicScreenTest renders a screen with the app's strings
    testOptions.unitTests.isIncludeAndroidResources = true
}

tasks.register("applyUxplayPatches") {
    doLast {
        fun git(vararg args: String): String {
            val proc = ProcessBuilder("git", "-C", "$projectDir/src/main/cpp/third_party/UxPlay", *args)
                .redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "git ${args.joinToString(" ")} failed:\n$out" }
            return out
        }
        val patches = file("src/main/cpp/patches/UxPlay").listFiles { f -> f.extension == "patch" }!!.sorted()
        val touched = patches.flatMap { git("apply", "--numstat", it.path).trim().lines() }
            .map { it.substringAfterLast("\t") }.distinct()
        git("checkout", "--", *touched.toTypedArray())
        patches.forEach { git("apply", "--unidiff-zero", it.path) }
    }
}

tasks.configureEach {
    if (name.startsWith("configureCMake")) dependsOn("applyUxplayPatches")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.datastore.prefs)
    implementation(libs.androidx.media)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui.compose.material3)
    implementation(libs.media3.transformer)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.oboe)
    implementation(libs.sentry.android.core)
    implementation(libs.sentry.android.ndk)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    testImplementation(libs.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.media3.test.utils.robolectric)
}
