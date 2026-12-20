import java.util.Properties

// リリース署名の鍵はリポジトリの外（~/.android-keys/utawaku-release.properties）に置く。無ければ release は未署名になる
val keyProps = Properties().apply {
    val f = File(System.getProperty("user.home"), ".android-keys/utawaku-release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// 開発ビルドの版の後ろに付ける識別子: コミットの短いハッシュ（未コミットの変更があれば +）。実機に入ったビルドの見分け用
fun gitId(): String = runCatching {
    fun git(vararg a: String) = ProcessBuilder("git", *a).directory(rootDir).start().inputStream.bufferedReader().readText().trim()
    git("rev-parse", "--short", "HEAD") + if (git("status", "--porcelain").isNotEmpty()) "+" else ""
}.getOrDefault("")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.f2sk.utawaku"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.f2sk.utawaku"
        minSdk = 30
        targetSdk = 35
        versionCode = 4
        versionName = "0.2.1"
    }
    signingConfigs {
        if (keyProps.isNotEmpty()) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            versionNameSuffix = "-" + gitId()
            // リリース版と並べて入れられるよう別アプリにする（試験はこちらだけを入れ替える）
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "歌枠プレイヤー（開発）"
        }
        release {
            manifestPlaceholders["appLabel"] = "歌枠プレイヤー"
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
