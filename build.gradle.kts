import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "NHentai.net"
    versionCode = 4
    contentWarning = ContentWarning.NSFW

    source {
        lang = "all"
        baseUrl = "https://nhentai.net"
    }

    deeplink {
        path("/g/..*")
    }
}

// Unit tests live in test/ (not src/test): ./gradlew :src:all:nhentainet:testDebugUnitTest
android {
    sourceSets.named("test") {
        kotlin.directories.add("test")
    }
}

// The @Source processor only applies to the main source set.
tasks.matching { it.name.startsWith("ksp") && it.name.contains("UnitTest") }.configureEach {
    enabled = false
}
