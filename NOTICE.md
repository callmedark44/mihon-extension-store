# Attribution

- `mangadex/` is a locally patched copy of the MangaDex extension from
  [keiyoushi/extensions-source](https://github.com/keiyoushi/extensions-source)
  (`src/all/mangadex`), pinned in the build workflows to commit
  `57de8bdc4ee2cd81717751d6c7cc4b9fa19045e0`. The local change (external
  chapters shown as EXTERNAL links instead of being dropped) is described in
  `.github/workflows/build-mangadex.yml`. Copyright and licensing of that code
  remain with its upstream authors; see the upstream repository for its
  license terms. The upstream license text is not vendored in this repo, so
  no license is granted here for the copied code beyond what upstream grants.
- The NHentai.net extension in `src/` is original work in this repo, built
  against the keiyoushi extension API/tooling from the same upstream project.
- Extension icons under `res/`, `mangadex/res/` and `webtoons/res/` accompany their respective
  extensions.
- `webtoons/` is a locally patched copy of the Webtoons.com extension from
  [keiyoushi/extensions-source](https://github.com/keiyoushi/extensions-source)
  (`src/all/webtoons`, Apache-2.0), pinned in the build workflow to commit
  `de7742e161c23445efffa8891caeefe93f9a9784`. The local changes (image urls
  via `swebtoon-phinf.pstatic.net`, explicit Referer on image requests,
  `all.webtoonsfix` package) are described in
  `.github/workflows/build-webtoons.yml` and `webtoons/build.gradle.kts`.
  Copyright and licensing of that code remain with its upstream authors
  under the Apache License 2.0.
