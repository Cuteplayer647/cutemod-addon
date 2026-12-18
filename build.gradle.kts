plugins {
    alias(libs.plugins.fabric.loom)
}

val modVersion = libs.versions.mod.version.get()
val archivesBaseName = providers.gradleProperty("archives_base_name").get()
val mavenGroup = providers.gradleProperty("maven_group").get()

base {
    archivesName.set(archivesBaseName)
    version = modVersion
    group = mavenGroup
}

// 仓库顺序 = 国内网络下的最优解：阿里云镜像优先，官方仓库兜底。
repositories {
    maven("https://maven.aliyun.com/repository/public") // Maven Central 镜像
    maven("https://maven.aliyun.com/repository/google") // Google 镜像（MC 部分依赖）

    // Meteor Client 仓库：releases 放正式版，snapshots 放 1.21.11-SNAPSHOT 这类开发版
    maven {
        name = "meteor-releases"
        url = uri("https://maven.meteordev.org/releases")
    }
    maven {
        name = "meteor-snapshots"
        url = uri("https://maven.meteordev.org/snapshots")
    }

    // Fabric 官方仓库：fabric-loader / yarn / loom
    maven {
        name = "Fabric"
        url = uri("https://maven.fabricmc.net/")
    }

    mavenCentral()
}

dependencies {
    // 1.21.11 本体 + Yarn 映射（与 Meteor 1.21.11 分支同一个映射版本）
    minecraft(libs.minecraft)
    mappings("net.fabricmc:yarn:${libs.versions.yarn.get()}:v2")

    // Loom 需要把 mod 依赖从 intermediary 重映射成 named，所以必须用 modImplementation。
    // Meteor 发布出来的 jar 是 intermediary 的，用 implementation 会编译不过。
    modImplementation(libs.fabric.loader)
    // Meteor 的 POM 会把 orbit / starscript 等带进来，EventHandler 注解就来自 orbit，
    // 所以保持传递依赖（默认行为）即可。
    modImplementation(libs.meteor.client)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get().toInt()))
    }
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "minecraft_version" to libs.versions.minecraft.get(),
        "jdk_version" to libs.versions.jdk.get(),
    )

    inputs.properties(props)
    filesMatching("fabric.mod.json") {
        expand(props)
    }
}

tasks.jar {
    from("LICENSE") {
        rename("LICENSE", "LICENSE_$archivesBaseName")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}
