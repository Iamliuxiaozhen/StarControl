// StarControl builds fine against Google Maven / Maven Central, but those are slow or blocked
// on some networks (notably mainland China), so the Aliyun and Huawei mirrors are listed first.
// If you build inside a network where they are slower than the canonical repositories, delete
// the three maven("https://maven.aliyun.com/…" / "https://repo.huaweicloud.com/…") lines below
// and Gradle will go straight to google() / mavenCentral().
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://repo.huaweicloud.com/repository/maven")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://repo.huaweicloud.com/repository/maven")
        google()
        mavenCentral()
    }
}

rootProject.name = "StarControl"
include(":app")
