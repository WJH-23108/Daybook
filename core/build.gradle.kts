import org.gradle.api.publish.maven.MavenPublication

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    `maven-publish`
}

/**
 * 可复用的设计系统与领域模型。
 *
 * 拆出来的原则：只放「不依赖 App 内部其他层」的代码，所以这里没有任何 `com.daybook`
 * 以外的反向依赖。包名保持原样（`com.daybook.journal.core.designsystem` /
 * `com.daybook.journal.domain.model`），因此 App 里一行 import 都不用改 ——
 * Gradle 模块和 Java 包是两个维度，不必对齐。
 */
group = "com.daybook.journal"
// 默认与 app 的 versionName 一致；CI 里由 RELEASE_VERSION（来自 tag）覆盖，避免两处漂移
version = providers.environmentVariable("RELEASE_VERSION").orNull
    ?.removePrefix("v")
    ?.takeIf { it.isNotBlank() }
    ?: "0.17.0"

android {
    namespace = "com.daybook.journal.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
}

dependencies {
    // 用 api 而不是 implementation：这些类型出现在本库的公开签名里
    // （Theme / Typography / ColorScheme），消费者不该被迫再声明一遍。
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.ui)
    api(libs.androidx.ui.graphics)
    api(libs.androidx.foundation)
    api(libs.androidx.animation.core)
    api(libs.androidx.material3)
}

/**
 * 发布到 GitHub Packages 的 Maven 仓库。
 *
 * 凭据走环境变量，绝不写进仓库：
 *   GITHUB_ACTOR  —— 你的 GitHub 用户名
 *   GITHUB_TOKEN  —— 带 write:packages 权限的 token
 * 本地手动发布：见 README「发布到 GitHub Packages」一节。
 */
publishing {
    publications {
        create<MavenPublication>("release") {
            artifactId = "core"
            afterEvaluate { from(components["release"]) }

            pom {
                name.set("Daybook Core")
                description.set("Daybook 的设计系统 token 与领域模型（Compose）")
                url.set("https://github.com/WJH-23108/Daybook")
                scm {
                    url.set("https://github.com/WJH-23108/Daybook")
                    connection.set("scm:git:https://github.com/WJH-23108/Daybook.git")
                }
            }
        }
    }

    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/WJH-23108/Daybook")
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull ?: "WJH-23108"
                password = providers.environmentVariable("GITHUB_TOKEN").orNull
            }
        }
    }
}
