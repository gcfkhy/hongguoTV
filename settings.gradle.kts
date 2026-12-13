pluginManagement {
    repositories {
        if (providers.gradleProperty("mobileMirror").orNull == "true") {
            maven("https://maven.aliyun.com/repository/google") {
                content { includeGroupByRegex("com[.]android.*"); includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]google[.](android|testing|firebase).*") }
            }
            maven("https://maven.aliyun.com/repository/central")
            maven("https://maven.aliyun.com/repository/gradle-plugin")
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (providers.gradleProperty("mobileMirror").orNull == "true") {
            maven("https://maven.aliyun.com/repository/google") {
                content { includeGroupByRegex("com[.]android.*"); includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]google[.](android|testing|firebase).*") }
            }
            maven("https://maven.aliyun.com/repository/central")
            maven("https://maven.aliyun.com/repository/gradle-plugin")
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "DuanjuMobile"
include(":app")
