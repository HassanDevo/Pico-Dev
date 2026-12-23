# Pico Dev — change log (1.5.0 port)

## 1.5.0: the feature port

- Rebuilt from the newer source line and rebranded to Pico Dev: the redesigned UI, Teams, pets, mini apps, Network
  Interceptor, virtual screen, desktop app, DeepSeek Harness and the rest of the feature set.
- Self-contained: the Termux terminal and am sources are vendored; there are no Git submodules.
- Resources come from Pico-Dev-RSS; updates come from `Updates/version.json`.

Current release: **1.5.0** (version code 175). Visible license: **© 2026 HassanDevo • Licensed under the GNU General Public License v3.0**. Logo: `docs/readme/icon.png` / `docs/readme/icon.svg`.

## Key changes in this port

- App IDs and package namespace: `ai.picodev` (plus `ai.picoalp` for the alpha variant).
- Branding: all user-visible text, icons, splash screens, docs, workflows and scripts use Pico Dev naming.
- Build: Pico Dev release/update configuration, debug signing via the tracked `app/debug.keystore`, release
  signing via environment variables, and debug minification kept consistent with Pico Dev 1.x.
- Update feed: `https://raw.githubusercontent.com/HassanDevo/Pico-Dev/main/Updates/version.json`;
  release APKs are published as `PicoDev-v<version>.apk`.
- Resource feeds on `HassanDevo/Pico-Dev-RSS`: mini apps, plugins, render bundle, language packs, pets,
  rootfs/bootstrap assets and Termux:X11 companion APK.
- Local environment: the official bootstrap uses the Pico Dev rootfs assets with pinned sizes and SHA-256 hashes.
- Donation page: replaced the previous support/donation wording with GitHub star, share and support links.
- Docs: README, feature inventory, privacy/support pages, website, issue templates and workflows updated for
  Pico Dev 1.5.0 (code 175).

## Verification

- JSON/XML/YAML validation passed for `en.json`, `version.json`, `Updates/version.json`, manifests, resources,
  themes and GitHub workflows.
- `scripts/release_version.py` reports `1.5.0` / `175` / `stable`.
- No residual legacy brand tokens remain in source, resource, documentation or binary file names.
