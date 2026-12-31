import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

keiyoushi {
    name = "Webtoons.com"
    // Distinct package from Keiyoushi's tachiyomi-all.webtoons, otherwise
    // Mihon dedupes the two stores' entries by package name and installing
    // one triggers the other. Source ids derive from name+lang (the two
    // explicit ids below are upstream's), so they stay identical to
    // upstream's and existing library entries keep working.
    pkgName = "all.webtoonsfix"
    versionCode = 11
    contentWarning = ContentWarning.SAFE

    listOf("en", "id", "th", "es", "fr", "zh-Hant", "de").forEach { langCode ->
        source {
            lang = langCode
            baseUrl = "https://www.webtoons.com"
            when (langCode) {
                // ID was removed as part of the name to be more consistent with other entries
                "id" -> id = 8749627068478740298

                // ID kept due to lang code getting more specific
                "zh-Hant" -> id = 2959982438613576472
            }
        }
    }

    deeplink {
        host("webtoons.com")
        host("www.webtoons.com")
        host("m.webtoons.com")
        path("/.*/.*/.*/..*")
        path("/.*/.*/.*/.*/..*")
    }
}

dependencies {
    implementation(project(":lib:textinterceptor"))
}
