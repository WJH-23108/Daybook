import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/**
 * 签名口令从 local.properties 读（那个文件不进版本库），所以仓库里没有明文密码。
 */
val signingProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.daybook.journal"
    // 本机 SDK 原本只有 android-34；platform-35 已单独装好，为的是用 Compose 1.7 的共享元素转场
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daybook.journal"
        minSdk = 26
        // targetSdk 35 是当前的上架硬门槛（Android 15 行为变更：强制 edge-to-edge）。
        // 升级后需要真机确认：状态栏/导航栏不再自动避让，Compose 侧靠
        // `enableEdgeToEdge()` + `WindowInsets` 处理，不能再依赖系统自动留边。
        targetSdk = 35
        versionCode = 69
        versionName = "0.19.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        /*
         * 只打 arm64 的 native 库。
         *
         * Vosk 的 libvosk.so 每个 ABI 就有 8–9MB，四套全打进去白白多出 26MB，
         * 而 minSdk 26 之后出厂的机器已经没有 32 位 ARM 了。
         * 如果哪天要照顾老设备，把 "armeabi-v7a" 加回来即可。
         */
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("selfsign") {
            storeFile = rootProject.file("keystore/release.jks")
            storePassword = signingProperties.getProperty("keystore.password")
            keyAlias = signingProperties.getProperty("keystore.alias")
            keyPassword = signingProperties.getProperty("keystore.password")
        }
    }

    buildTypes {
        release {
            // release 不只是「小一点」：R8 优化 + 资源收缩会显著减少冷启动时
            // 首次执行的开销，这正是「刚进入时卡一下」最直接的解药
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("selfsign")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            // 不动签名：让它继续用 Android 默认的 debug 证书。
            // 这样新的 debug 包能直接覆盖安装旧的，不用先卸载丢数据。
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
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true

            /*
             * Robolectric 需要一个可写的 user.home 来放下载锁和 android-all 缓存。
             * 默认的 `C:\Users\<名字>` 在某些环境（受限账户、CI 容器）不可写，
             * 表现为每个测试都报 `Couldn't create lock file ...robolectric-download-lock`。
             *
             * 这里把 user.home 交给环境变量 ROBOLECTRIC_HOME 决定：
             * 不设就走系统默认，行为与原来完全一致；设了就绕开不可写的家目录。
             */
            all {
                it.systemProperty("user.home", System.getenv("ROBOLECTRIC_HOME") ?: System.getProperty("user.home"))
                /*
                 * 测试 JVM 必须有一个可写的临时目录。
                 *
                 * 之前靠命令行 `-Djava.io.tmpdir=...` 传给 Gradle daemon，但那个值会被
                 * 测试 JVM 继承 —— 而命令行传进来的目录在部分环境下测试进程无权写入，
                 * JUnit 平台的 TempDirectory 初始化直接抛 AccessDeniedException，
                 * 表现为**所有** Robolectric 测试报 ExceptionInInitializerError。
                 *
                 * 这里显式钉一个可写目录；环境变量 TEST_TMPDIR 可覆盖，不设则用系统默认。
                 */
                System.getenv("TEST_TMPDIR")?.let { dir ->
                    it.systemProperty("java.io.tmpdir", dir)
                }
            }
        }
    }
}

ksp {
    // 导出 Room schema，作为交付物之一（docs/schema.md 由它生成说明）
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

/**
 * 把仓库根的 CHANGELOG.md 同步进 assets，App 内的「设置 → 更新日志」直接读它。
 *
 * 这样版本历史只有一份数据源（根目录那份），不会出现「仓库里写了、App 里忘了改」的漂移。
 */
val syncChangelog by tasks.registering(Copy::class) {
    from(rootProject.file("CHANGELOG.md"))
    into(layout.projectDirectory.dir("src/main/assets"))
}

tasks.named("preBuild") { dependsOn(syncChangelog) }

dependencies {
    // 设计系统 token 与领域模型（源码在 :core，包名未变，import 无需调整）
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    // Whisper（whisper.cpp）离线识别：AAR 自带 libwhisper.so 与 libc++_shared.so，不依赖系统库
    implementation(files("libs/whisper-android-1.0.0.aar"))
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.androidx.exifinterface)

    implementation(libs.androidx.glance.appwidget)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.junit)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
}
