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
- Extension icons under `res/` and `mangadex/res/` accompany their respective
  extensions.
