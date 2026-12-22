pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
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

rootProject.name = "Potsy"

include(":app")
include(":core:model")
include(":core:common")
include(":core:contracts")
include(":core:designsystem")
include(":core:security")
include(":core:database")
include(":core:engine-openai")
include(":core:prod-support")
include(":core:mock")
include(":feature:pulse")
include(":feature:core-agent")
include(":feature:stickers")
include(":feature:vault")
include(":feature:ai-hub")
include(":feature:companion")
include(":feature:telephony")
include(":feature:settings")
