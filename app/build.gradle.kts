import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.detekt)
}

// 发布签名：口令放 signing.properties（不入库），keystore 放 keystore/（不入库）。
// 两个文件缺任何一个都只是不出签名包，debug 构建不受影响。
val releaseSigning = Properties().apply {
    val file = rootProject.file("signing.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasReleaseSigning = releaseSigning.getProperty("storeFile")?.let {
    rootProject.file(it).exists()
} == true

android {
    namespace = "com.stockpick.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.stockpick.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "1.0.1-Beta"
        // 升级清单的内置默认地址：自建分发时用 -Pstockpick.updateManifestUrl=... 传，缺省留空，
        // 这样发布包里不写死任何内网/临时地址，用户仍可在「软件升级」页自己填。
        val defaultManifestUrl = (project.findProperty("stockpick.updateManifestUrl") as String?)
            .orEmpty()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "DEFAULT_MANIFEST_URL", "\"$defaultManifestUrl\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
                // v1 给老安装器/第三方市场兜底，v2 是 Android 7 起的主方案，v3 支持密钥轮换。
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":feature:score"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:network"))
    implementation(project(":domain:market"))
    implementation(project(":domain:manage"))
    implementation(project(":domain:strategy"))
    implementation(project(":domain:update"))
    implementation(project(":data:market"))
    implementation(project(":data:manage"))
    implementation(libs.kotlinx.coroutines.core)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.work.runtime.ktx)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}



