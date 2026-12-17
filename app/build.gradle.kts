import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 签名可选：项目根存在有效的 keystore.properties 时，debug 与 release 共用同一把常驻密钥，
// 任意版本之间都能原地覆盖升级；缺失或不完整时回退默认签名（debug 用系统调试签名，
// release 产未签名 APK），保证新克隆无需密钥也能直接构建。
// 密钥库与口令存于项目根目录的 keystore.properties（已加入 .gitignore，绝不入库），
// 该文件与 keystore/ 目录必须一并备份，丢失后所有已安装的设备都只能卸载重装。
val keystoreProperties = Properties().apply {
    val propertiesFile = rootProject.file("keystore.properties")
    if (propertiesFile.exists()) propertiesFile.inputStream().use { load(it) }
}
val signingStoreFile = (keystoreProperties["storeFile"] as? String)?.let { rootProject.file(it) }
val hasMimottsSigning = signingStoreFile != null && signingStoreFile.exists() &&
    listOf("keyAlias", "storePassword", "keyPassword").all {
        !keystoreProperties.getProperty(it).isNullOrBlank()
    }

// 开源源码不携带任何个人地址：公告、网盘与 QQ 群链接统一从 local.properties（已忽略）
// 或环境变量读取，缺省为空。本地构建时按需补充，详见 README。
val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.exists()) propertiesFile.inputStream().use { load(it) }
}
val localConfig: (String, String) -> String = { key, envKey ->
    localProperties.getProperty(key) ?: System.getenv(envKey) ?: ""
}
val buildConfigString: (String) -> String = { value ->
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
val announcementUrl = localConfig("mimotts.announcementUrl", "MIMOTTS_ANNOUNCEMENT_URL")
val announcementQuarkUrl = localConfig("mimotts.announcementQuarkUrl", "MIMOTTS_ANNOUNCEMENT_QUARK_URL")
val announcementBaiduUrl = localConfig("mimotts.announcementBaiduUrl", "MIMOTTS_ANNOUNCEMENT_BAIDU_URL")
val qqGroupUrl = localConfig("mimotts.qqGroupUrl", "MIMOTTS_QQ_GROUP_URL")

android {
    namespace = "com.mimotts"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mimotts"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "2.3.0"

        buildConfigField("String", "ANNOUNCEMENT_URL", buildConfigString(announcementUrl))
        buildConfigField("String", "ANNOUNCEMENT_QUARK_URL", buildConfigString(announcementQuarkUrl))
        buildConfigField("String", "ANNOUNCEMENT_BAIDU_URL", buildConfigString(announcementBaiduUrl))
        buildConfigField("String", "QQ_GROUP_URL", buildConfigString(qqGroupUrl))

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasMimottsSigning) {
            create("mimotts") {
                storeFile = signingStoreFile
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        } else if (rootProject.file("keystore.properties").exists()) {
            logger.warn("keystore.properties 存在但签名配置不完整或密钥库文件缺失；已回退默认签名（debug 使用调试签名，release 未签名）。")
        } else {
            logger.lifecycle("未找到 keystore.properties，签名可选：debug 使用默认调试签名，release 产物未签名。")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("mimotts")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // 有密钥时与 release 共用同一把密钥：装了 debug 包也能直接覆盖升级到 release 包；
            // 无密钥时回退 AGP 默认调试签名（findByName("debug")）
            signingConfig = signingConfigs.findByName("mimotts") ?: signingConfigs.findByName("debug")
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
        // 开启 Compose 强跳过模式：不稳定参数也可跳过重组 + lambda 自动记忆化
        freeCompilerArgs += listOf(
            "-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:experimentalStrongSkipping=true"
        )
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.5"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.6.2")
    implementation("androidx.activity:activity-compose:1.8.1")

    implementation(platform("androidx.compose:compose-bom:2023.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // HTTP服务器
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // 网络请求
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // JSON
    implementation("com.google.code.gson:gson:2.10.1")

    // 数据存储
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // 加密存储
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // MP3 编码（LAME，解决部分设备无系统 MP3 编码器的问题）
    implementation("com.github.axet:lame:1.0.9")

    // Markdown渲染
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("io.noties.markwon:ext-tasklist:4.6.2")
    implementation("io.noties.markwon:html:4.6.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.9")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    androidTestImplementation(platform("androidx.compose:compose-bom:2023.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
