// ---------------------------------------------------------------------------
// Gradle 设置。这里的仓库顺序针对国内网络做了优化：
// 阿里云镜像优先 -> 官方仓库兜底。某个仓库 404/超时，Gradle 会自动试下一个。
// ---------------------------------------------------------------------------
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin") // Gradle 插件门户的阿里云镜像
        maven("https://maven.aliyun.com/repository/public")
        maven {
            name = "Fabric" // fabric-loom 只发布在这里
            url = uri("https://maven.fabricmc.net/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "cutemod"
