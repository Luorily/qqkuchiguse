import java.util.Properties

// versionCode 取 git 提交数（`git rev-list --count HEAD`），不再手动维护常量。
fun gitCommitCount(): Int {
    return try {
        val proc = ProcessBuilder("git", "rev-list", "--count", "HEAD")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        proc.waitFor()
        out.toIntOrNull()?.coerceAtLeast(1) ?: 1
    } catch (e: Exception) {
        1
    }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.fnyoat.qqkuchiguse"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.fnyoat.qqkuchiguse"
        minSdk = 23
        targetSdk = 35
        // 与上游相同，用主版本占高位，避免仓库历史压缩或本地测试版导致无法升级。
        versionCode = 10_000 + gitCommitCount()
        // versionName 必须保持干净（只含数字和点），不能带空格、括号或分支名。
        // LSPosed 模块索引（Xposed-Modules-Repo）会用清单里的 versionCode-versionName
        // 拼出对外的 release tag，形如 100-1.0；任何额外字符都会让它建不出 tag，
        // 表现为 release 被 bot 反复打成 draft。
        // About 面板会把 versionName 和 versionCode 一起显示出来。
        versionName = "1.3.0"
    }

    // BuildConfig 里要带 versionName：关于页在 QQ 进程里读不到模块的 PackageInfo
    //（QQ 的 PackageManager 查不到本模块，HMA 一类隐藏应用的工具还会主动拦掉），
    // 版本号只能靠构建期写死的常量，见 SettingsActivity.versionLine()。
    buildFeatures {
        buildConfig = true
    }

    // 两个 APK 共用 main。legacy 使用经典 Xposed API 82 入口，modern 使用 libxposed API 101 入口。
    flavorDimensions += "variant"
    productFlavors {
        // 不加 versionNameSuffix：清单里的 versionName 会原样进 LSPosed 索引拼出的
        // release tag（格式 <versionCode>-<versionName>），后缀会让 tag 变成
        // "100-1.0 legacy" 这种带空格的名字。哪个 flavor 看 minSdk 就行。
        create("legacy") {
            dimension = "variant"
        }
        create("modern") {
            dimension = "variant"
            minSdk = 26
        }
    }

    signingConfigs {
        // CI 会生成 signing.properties（不进仓库）；本地未配置则用 debug 签名。
        val sp = rootProject.file("signing.properties")
        if (sp.exists()) {
            val props = Properties().apply {
                sp.inputStream().use { load(it) }
            }
            create("ci") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val sc = signingConfigs.findByName("ci")
            signingConfig = sc ?: signingConfigs.getByName("debug")
            // release 不跑 lintVital：它对两个 flavor 各占 ~15s，而 CI 里
            // 真正会 fatal 的只有 R8/missing class，已经由构建本身兜住。
            lint { checkReleaseBuilds = false }
        }
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging.resources.excludes += setOf("**/*.kotlin_builtins", "kotlin-tooling-metadata.json")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // 共享：单元测试
    testImplementation("junit:junit:4.13.2")
    // Android 的本地单测桩没有 JSON 实现。仅在 JVM 测试中使用，不打入 APK。
    testImplementation("org.json:json:20240303")

    // legacy 风味：经典 Xposed 模块 API（仅编译期，运行时由框架提供）。
    // 官方坐标 de.robv.android.xposed:api:82（JCenter/Bintray 已下线，经官方 gh-pages Maven 布局获取）。
    add("legacyCompileOnly", "de.robv.android.xposed:api:82")

    // modern 风味：官方 libxposed API（仅编译期，运行时由 LSPosed 提供）。
    // compileSdk 36 满足其 aar-metadata 的 minCompileSdk=36；AAR vendored 进
    // app/libs，构建不依赖 Maven Central 可用性，版本也与 module.prop 的
    // targetApiVersion 对齐。
    //
    // 刻意不引入 libxposed:service —— 它只提供 XRemotePreferences/Provider，
    // 本模块的配置走 QQ 目录下的 JSON 文件；而且该 AAR 引用的 AIDL 类
    // IXposedService 并未随包发布，会让 R8 报 Missing class。
    add("modernCompileOnly", files("libs/libxposed-api-101.0.0.aar"))
}
