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

rootProject.name = "StockPick"

include(
    ":app",
    ":core:common",
    ":core:model",
    ":core:network",
    ":core:designsystem",
    ":core:ui",
    ":core:testing",
    ":domain:market",
    ":domain:manage",
    ":domain:strategy",
    ":domain:score",
    ":domain:update",
    ":algo:api",
    ":engine:factor",
    ":engine:score",
    ":data:market",
    ":data:manage",
    ":feature:score",
)


