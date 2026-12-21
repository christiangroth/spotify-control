pluginManagement {
  repositories {
    maven {
      url = uri("https://maven.pkg.github.com/christiangroth/gradle-release-notes-plugin")
      credentials {
        username = providers.gradleProperty("gpr.user").orNull
          ?: System.getenv("GITHUB_ACTOR")
        password = providers.gradleProperty("gpr.token").orNull
          ?: System.getenv("GHCR_PAT")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositories {
    maven {
      url = uri("https://maven.pkg.github.com/christiangroth/quarkus-outbox")
      credentials {
        username = providers.gradleProperty("gpr.user").orNull
          ?: System.getenv("GITHUB_ACTOR")
        password = providers.gradleProperty("gpr.token").orNull
          ?: System.getenv("GHCR_PAT")
      }
    }
    maven {
      url = uri("https://maven.pkg.github.com/christiangroth/quarkus-starters")
      credentials {
        username = providers.gradleProperty("gpr.user").orNull
          ?: System.getenv("GITHUB_ACTOR")
        password = providers.gradleProperty("gpr.token").orNull
          ?: System.getenv("GHCR_PAT")
      }
    }
    mavenCentral()
  }
}

rootProject.name = "spotify-control"

include("adapter-in-http-frontend")
include("adapter-in-http-metrics")
include("adapter-in-outbox")
include("adapter-in-scheduler")
include("adapter-in-starter")
include("adapter-out-config")
include("adapter-out-mongodb")
include("adapter-out-outbox")
include("adapter-out-scheduler")
include("adapter-out-slack")
include("adapter-out-spotify")
include("adapter-out-webpush")
include("application-quarkus")
include("domain-api")
include("domain-impl")
