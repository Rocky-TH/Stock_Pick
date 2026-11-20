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
    ":core:designsystem",
    ":core:ui",
    ":core:testing",
    ":domain:market",
    ":domain:score",
    ":algo:api",
    ":engine:factor",
    ":engine:score",
    ":feature:score",
)
