import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要 org.jetbrains.kotlin.android
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * 版本号。
 *
 * 本地构建固定为 1.0.0 / 1；CI 通过环境变量注入：
 * - 打 tag（v1.2.3）时 versionName 取 tag 去掉 v
 * - versionCode 取 CI 运行序号，保证每次产出的包都能覆盖安装
 */
val appVersionName: String =
    System.getenv("ST_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.0"
val appVersionCode: Int =
    System.getenv("ST_VERSION_CODE")?.toIntOrNull() ?: 1

/**
 * release 签名来源。
 *
 * 四个环境变量齐全且密钥文件存在 → 用真实 release 密钥（CI 推荐，签名稳定、可覆盖安装）；
 * 否则回退到 debug 密钥 —— 自用侧载不追求密钥保密，但由此产生的包与本机 debug 包可覆盖。
 */
fun envOrNull(key: String): String? = System.getenv(key)?.takeIf { it.isNotBlank() }

val releaseKeystorePath = envOrNull("ST_RELEASE_KEYSTORE")
val releaseKeystorePass = envOrNull("ST_RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = envOrNull("ST_RELEASE_KEY_ALIAS")
val releaseKeyPass = envOrNull("ST_RELEASE_KEY_PASSWORD")
val useReleaseSigning = releaseKeystorePath != null &&
    File(releaseKeystorePath).exists() &&
    releaseKeystorePass != null &&
    releaseKeyAlias != null &&
    releaseKeyPass != null

/**
 * 可选测试后缀：`-PstAppIdSuffix=.test`（或任意以点开头的串）。
 *
 * 只改 applicationId（数据目录、权限授予、FileProvider authority 都跟着走），
 * namespace 与源码包名不变；不传时与正式包完全一致。
 * 用途：打一个和正式版并存的测试包，装上去不覆盖、不碰正式版的数据。
 */
val appIdSuffix: String = (project.findProperty("stAppIdSuffix") as String?)?.trim().orEmpty()

/** 可选桌面名覆盖：`-PstAppLabel=屏迹-Codex`；不传时保持 debug / 屏迹测试的原有行为。 */
val appLabelOverride: String? =
    (project.findProperty("stAppLabel") as String?)?.trim()?.takeIf { it.isNotEmpty() }

android {
    namespace = "com.screentrace"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.yue.screentrace$appIdSuffix"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        // 测试包换个名字，桌面上能和正式版区分开
        manifestPlaceholders["appLabel"] = appLabelOverride
            ?: if (appIdSuffix.isEmpty()) "@string/app_name" else "屏迹测试"
    }

    signingConfigs {
        if (useReleaseSigning) {
            create("release") {
                storeFile = File(releaseKeystorePath!!)
                storePassword = releaseKeystorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 有 release 密钥就用它，否则复用 debug 密钥（自用侧载）
            signingConfig = if (useReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    // 构建产物按「包名-版本」另存一份，方便并存包与正式包区分；原 app-release.apk 保留给 CI
    afterEvaluate {
        tasks.named("assembleRelease").configure {
            doLast {
                val releaseDir = File(layout.buildDirectory.get().asFile, "outputs/apk/release")
                val src = File(releaseDir, "app-release.apk")
                val named = File(releaseDir, "${android.defaultConfig.applicationId}-${android.defaultConfig.versionName}.apk")
                if (src.exists()) src.copyTo(named, overwrite = true)
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")

    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // 图标库已不再随 BOM 升级，固定最后一个发布版本
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // 合成器是纯 Kotlin（只依赖 Model.kt 的 data class），能直接在 JVM 上跑，
    // 不需要 Robolectric，也不需要 instrumented test。
    testImplementation("junit:junit:4.13.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
