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

rootProject.name = "CatChessCoach"

include(":app")
include(":core:chess")
include(":core:analytics")
include(":core:analysis")
include(":core:engine")
include(":core:skins")
include(":core:ai")
include(":core:data")
include(":core:designsystem")
include(":feature:play")
include(":feature:review")
include(":feature:journal")
include(":feature:settings")
