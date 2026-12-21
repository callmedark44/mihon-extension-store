import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "NHentai.net"
    versionCode = 1
    contentWarning = ContentWarning.NSFW

    source {
        lang = "all"
        baseUrl = "https://nhentai.net"
    }

    deeplink {
        path("/g/..*")
    }
}
