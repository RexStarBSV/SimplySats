// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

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

rootProject.name = "simplysats"
include(":inkan", ":core", ":fixtures", ":app")
