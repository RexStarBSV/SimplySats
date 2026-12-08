// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core"))
}
