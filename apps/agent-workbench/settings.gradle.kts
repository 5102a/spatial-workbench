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
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}

rootProject.name = "AgentWorkbench"

include(":app")
include(":spatial-core")
project(":spatial-core").projectDir = file("../../packages/spatial-core")
include(":spatial-agent-core")
project(":spatial-agent-core").projectDir = file("../../packages/spatial-agent-core")
include(":spatial-acp")
project(":spatial-acp").projectDir = file("../../packages/spatial-acp")
