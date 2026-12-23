# Mihon extension store

Extensions in this store: **NHentai.net** (below) and a locally patched
**MangaDex** build in `mangadex/` (external MANGA Plus chapters shown
instead of "no chapters"; built by `build-mangadex.yml`, APK in
[Releases](https://github.com/callmedark44/mihon-extension-store/releases/tag/mangadex-v1.6.8)
and listed in this store's index — note it shares the package name
`tachiyomi-all.mangadex` with the Keiyoushi extension, so Mihon only
shows one of them; disable/remove the Keiyoushi one to use this build).

## NHentai.net (Mihon extension)

Mihon/Tachiyomi source for **https://nhentai.net**, built on the site's public
JSON API (`/api/v2`, see https://nhentai.net/api/v2/docs) instead of HTML
scraping — the same API `nhentai_downloader.py` uses.

Layout matches `keiyoushi/extensions-source` (`src/all/nhentainet/`), so it can
be dropped into a fork of that repo, or built via GitHub Actions here.

## Add as a Mihon extension store

In Mihon: Settings → Browse → Extension stores → add this URL:

```
https://raw.githubusercontent.com/callmedark44/mihon-extension-store/main/index.pb
```

`index.pb` (gzip'd protobuf, generated from `index.json` — regenerate both
together when bumping) points Mihon at the signed APK in
[Releases](https://github.com/callmedark44/mihon-extension-store/releases/tag/v1.6.5).
`signingKey` in the index is the signer cert's SHA-256 fingerprint; it must
stay the same for every release or existing installs cannot update.

### Signing (one stable key)

GitHub Actions' default debug key is new on every runner, which would change
`signingKey` each release. Instead the build installs one stable debug-style
keystore from the `SIGNING_KEYSTORE_B64` repo secret (base64 of the keystore;
already set for this repo). Its fingerprint is `signingKey` in the index.
To rotate it: generate a new debug-style keystore anywhere private (standard
debug passwords/alias, so the build's debug signing uses it as-is), back it
up outside this repo, replace the secret, rebuild, then update `signingKey`
and regenerate `index.json`/`index.pb`:

```bash
keytool -genkeypair -keystore debug.keystore -storetype JKS \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 36500 \
  -storepass android -keypass android -dname 'CN=Android Debug,O=Android,C=US'
keytool -list -v -keystore debug.keystore -alias androiddebugkey -storepass android  # SHA-256 = signingKey
base64 -w0 debug.keystore   # -> SIGNING_KEYSTORE_B64 secret
```

Keep the keystore file itself out of this public repo. Without the secret the
build still works but warns and falls back to the per-run debug key (and that
release's fingerprint must be put in `signingKey` by hand).

## Build (GitHub Actions, no local Android SDK needed)

Push to `main` (or run the workflow manually) — Actions copies this folder
into a pinned `keiyoushi/extensions-source` checkout, runs the unit tests
(`:src:all:nhentainet:testDebugUnitTest`, sources in `test/`), builds only
`:src:all:nhentainet:assembleDebug`, and uploads the APK as the
`nhentai-net-mihon-apk` artifact. Download it from the run page and sideload,
or open Mihon → Extensions → ⋮ → "Install from file" equivalents per your fork.
A separate workflow (`check-index.yml`) fails any push where `index.json`,
`index.pb` and `build.gradle.kts` disagree on version/signing facts.

Anti-spam: no schedule, paths-filtered push trigger, and `cancel-in-progress`
concurrency — rapid pushes collapse into one run.

## Local build (optional)

```bash
git clone https://github.com/keiyoushi/extensions-source
cp -r . src/all/nhentainet   # this repo's contents
./gradlew :src:all:nhentainet:assembleDebug
```

## Endpoints used

| Feature | Endpoint |
|---|---|
| Latest | `GET /api/v2/galleries?page&per_page` |
| Popular (today) | `GET /api/v2/galleries/popular` |
| Search | `GET /api/v2/search?query&sort&page` — accepts site syntax `tag:"sole female" artist:"..." language:english -tag:"..."` |
| Tag browsing | `GET /api/v2/galleries/tagged?tag_id&sort&page` (one picked tag; several picked tags combine via `/search` site syntax) |
| Top tags (filter list) | `GET /api/v2/tags/tag?sort=popular` — first page only (API ignores `per_page`, returns 120) |
| Languages (filter list) | `GET /api/v2/tags/language?sort=popular` — all 16; tick one language to restrict to it, tick several for the union (merged client-side, the API has no OR) |
| Details + pages | `GET /api/v2/galleries/{id}` → `pages[].path` on `i.nhentai.net` |
| Related | `GET /api/v2/galleries/{id}/related` |
| Random | `GET /api/v2/galleries/random` |
| Image hosts | `GET /api/v2/cdn` (hardcoded `i`/`t1.nhentai.net` from it) |

Sorts: Latest (`date`), Popular, Popular today/week/month — same values on
`/search` and `/tagged`.

Auth: none required. Optional API key (nhentai.net account settings) can be
set in the extension preferences (`Authorization: Key ...` header).

Search box behaviours: searching by a gallery's ID number opens it directly —
type the bare number (e.g. `707846`) or paste a `nhentai.net/g/<id>` URL into
the search box. A number with no such gallery falls back to plain text search
instead of erroring. A `nhentai.net/g/<id>` link also deep-links from a browser
(via the `deeplink` in `build.gradle.kts` and `getMangaByUrl`).

## Notes / limits

- Popular tab is today's list only — that endpoint takes no pagination params.
- Each gallery is a single "Chapter" (nhentai galleries have no chapter split),
  status Completed, refresh = fetch once.
- Thumbnails use `t1.nhentai.net`; full pages use `i.nhentai.net` (both from
  `/api/v2/cdn`, verified live; no Referer/UA tricks needed).
