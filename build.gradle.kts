plugins {
    alias(libs.plugins.android.application) apply false
    // 必须在这里也声明一次：:core 用的是 android-library，而它和
    // android-application 是同一个 AGP 制品换了插件 id。不预先登记版本的话，
    // Gradle 会报「plugin is already on the classpath with an unknown version」。
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}
