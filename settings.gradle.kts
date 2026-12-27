pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "vita-code"
include(":protocol", ":core", ":app")
include(":feature:composer", ":feature:connect", ":feature:home", ":feature:thread", ":feature:review", ":feature:settings", ":feature:live")
include(":benchmark")
