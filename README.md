# NHentai.net (Mihon extension)

Mihon/Tachiyomi source for **https://nhentai.net**, built on the site's public
JSON API (`/api/v2`, see https://nhentai.net/api/v2/docs) instead of HTML
scraping — the same API `nhentai_downloader.py` uses.

Layout matches `keiyoushi/extensions-source` (`src/all/nhentainet/`), so it can
be dropped into a fork of that repo, or built via GitHub Actions here.

## Add as a Mihon extension store

In Mihon: Settings → Browse → Extension stores → add this URL:

```
https://raw.githubusercontent.com/callmedark44/nhentai-net-mihon/main/index.pb
```

`index.pb` (gzip'd protobuf, generated from `index.json` — regenerate both
together when bumping) points Mihon at the signed APK in
[Releases](https://github.com/callmedark44/nhentai-net-mihon/releases/tag/v1.6.1).
The APK was built by GitHub Actions (debug-signed); `signingKey` in the index
is that APK signer cert's SHA-256 fingerprint, so a future rebuild with a new
debug key requires updating `signingKey` + the release asset + this index.

## Build (GitHub Actions, no local Android SDK needed)

Push to `main` (or run the workflow manually) — Actions copies this folder
into a fresh `keiyoushi/extensions-source` checkout, builds only
`:src:all:nhentainet:assembleDebug`, and uploads the APK as the
`nhentai-net-mihon-apk` artifact. Download it from the run page and sideload,
or open Mihon → Extensions → ⋮ → "Install from file" equivalents per your fork.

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
| Tag browsing | `GET /api/v2/galleries/tagged?tag_id&sort&page` |
| Search recommendations / autocomplete | `POST /api/v2/tags/search {type?,query,limit}` — exact-match resolution so tapping a genre/tag in Mihon browses by tag id |
| Top tags (filter list) | `GET /api/v2/tags/tag?sort=popular&per_page=100` |
| Details + pages | `GET /api/v2/galleries/{id}` → `pages[].path` on `i.nhentai.net` |
| Related | `GET /api/v2/galleries/{id}/related` |
| Random | `GET /api/v2/galleries/random` |
| Image hosts | `GET /api/v2/cdn` (hardcoded `i`/`t1.nhentai.net` from it) |

Sorts: Latest (`date`), Popular, Popular today/week/month — same values on
`/search` and `/tagged`.

Auth: none required. Optional API key (nhentai.net account settings) can be
set in the extension preferences (`Authorization: Key ...` header).

Search box behaviours: a bare number opens that gallery ID; a
`nhentai.net/g/<id>` URL deep-links (via the `deeplink` in `build.gradle.kts`
and `getMangaByUrl`).

## Notes / limits

- Popular tab is today's list only — that endpoint takes no pagination params.
- Each gallery is a single "Chapter" (nhentai galleries have no chapter split),
  status Completed, refresh = fetch once.
- Thumbnails use `t1.nhentai.net`; full pages use `i.nhentai.net` (both from
  `/api/v2/cdn`, verified live; no Referer/UA tricks needed).
