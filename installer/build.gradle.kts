import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val hasReleaseKey = keystorePropsFile.exists() && !keystoreProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.lushu.q07installer"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.lushu.q07installer"
        minSdk = 24
        targetSdk = 30
        versionCode = 4
        versionName = "1.3"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            } else if (providers.gradleProperty("testSigning").orNull == "true") {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    androidResources {
        noCompress += "apk"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

val bundledAssets = layout.buildDirectory.dir("generated/carAssets")
val carApk = rootProject.layout.projectDirectory.file("carapp/build/outputs/apk/release/carapp-release.apk")
val helper = layout.projectDirectory.file("src/main/assets/nethelper.apk")
val canSign = hasReleaseKey || providers.gradleProperty("testSigning").orNull == "true"
val copyCarAppApk = tasks.register<Sync>("copyCarAppApk") {
    dependsOn(":carapp:assembleRelease")
    from(carApk)
    rename { "carapp.apk" }
    into(bundledAssets)
}
android.sourceSets.getByName("release").assets.srcDir(bundledAssets.get().asFile)
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(copyCarAppApk)
    doFirst {
        check(canSign && carApk.asFile.isFile) { "Configure keystore.properties or use -PtestSigning=true" }
        check(helper.asFile.isFile) { "Missing installer/src/main/assets/nethelper.apk" }
    }
}

