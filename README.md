<div align="center">

<img src="docs/readme/icon.svg" alt="Pico Dev app icon" width="112">

# Pico Dev

*A full coding environment, light enough to carry in your pocket.*

**An AI coding workspace for Android: Antigravity, Claude Code, OpenCode, Codex and DeepSeek Harness agents, a real Linux terminal, a code editor and a browser the agent can control, all in one app.**

[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Go](https://img.shields.io/badge/Bridge-Go-00ADD8?style=flat-square&logo=go&logoColor=white)](https://go.dev)
[![License](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)
[![Releases](https://img.shields.io/github/v/release/HassanDevo/Pico-Dev?style=flat-square&label=Download)](https://github.com/HassanDevo/Pico-Dev/releases)
[![Total GitHub release downloads](https://img.shields.io/github/downloads/HassanDevo/Pico-Dev/total?style=flat-square&label=Downloads&color=blue)](#github-downloads)

[Download](https://github.com/HassanDevo/Pico-Dev/releases) · [Website](https://HassanDevo.github.io/Pico-Dev/) · [Docs & guides](https://HassanDevo.github.io/Pico-Dev/docs/) · [Changelog](CHANGELOG.md) · [Pico Dev for PC](https://github.com/HassanDevo/picodev-vscode) · [Plugin SDK](extension_docs/README.md) · [Discord](https://discord.gg/aF5qGWBC) · [WhatsApp community](https://chat.whatsapp.com/IGQX8q9zSVV0RarG70sclV)

<br>

[![Join the Pico Dev Discord](https://img.shields.io/badge/Join%20the%20Pico%20Dev%20Discord-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/aF5qGWBC)

**Get help, share what you build, request features and hear about new releases first.**

<br>

<img src="docs/readme/hero.webp" alt="Pico Dev on a phone: code editor, live browser preview, Claude Code chat, Linux terminal and model picker" width="100%">

</div>

---

> **A small confession about the UI**
>
> Every night I look at Pico Dev and think, “I finally nailed the design.” Every morning I open it and think, “Who made this button so ugly?” I checked `git blame`. It’s me. Again.
>
> Starting with the next release, I’m taking my design cues from [Eta](https://github.com/Mangi-11/Eta). [Mangi-11](https://github.com/Mangi-11) has a much better eye for the little things, right down to how a menu opens. I’m using Eta as the reference for the whole UI, starting with [chat and the sidebar](docs/eta_ui_guide/README.md). Thanks for making such a lovely app and sharing how it works.

AI contributors working on the redesign should update the [progress tracker](docs/eta_ui_guide/PROGRESS.md) after each phase and follow the [phone testing workflow](docs/eta_ui_guide/README.md#ai-workflow-and-phone-testing) before moving on.

## See it in action

<div align="center">

A full tour on a real phone: launch, chats, settings and themes, then Claude Code builds an animated solar system from one prompt, and it runs in the app's own terminal and browser. Real recording, sped up.

<video src="https://github.com/user-attachments/assets/821731b9-9713-4988-b358-09dc62aef006" width="360" controls autoplay loop muted playsinline></video>

</div>

---

## Screenshots

<table>
  <tr>
    <td colspan="4" align="center"><b>🤖 Agents that actually code</b></td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/readme/screens/agent_picker.webp" alt="Pick Antigravity, Claude Code, OpenCode or Codex" width="200"><br><sub>Pick your agent</sub></td>
    <td align="center" width="25%"><img src="docs/readme/screens/chat_agent_working.webp" alt="Claude Code working: thinking, to-do list and file edits" width="200"><br><sub>Thinking, to-dos and live edits</sub></td>
    <td align="center" width="25%"><img src="docs/readme/screens/chat_agent_summary.webp" alt="Claude Code summary with token stats" width="200"><br><sub>Tool cards and token stats</sub></td>
    <td align="center" width="25%"><img src="docs/readme/screens/model_picker_usage.webp" alt="Model picker with 5-hour and weekly plan usage" width="200"><br><sub>Models and plan usage</sub></td>
  </tr>
  <tr>
    <td colspan="4" align="center"><b>🛠️ Build, run and preview on the phone</b></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/readme/screens/code_editor.webp" alt="Code editor with tabs and syntax highlighting" width="200"><br><sub>Code editor</sub></td>
    <td align="center"><img src="docs/readme/screens/terminal_fastfetch.webp" alt="Linux terminal running fastfetch and a web server" width="200"><br><sub>Real Linux terminal</sub></td>
    <td align="center"><img src="docs/readme/screens/browser_live_preview.webp" alt="Built-in browser previewing the app the agent built" width="200"><br><sub>Live preview in the browser</sub></td>
    <td align="center"><img src="docs/readme/screens/solar_system.webp" alt="Animated solar system the agent built from one prompt" width="200"><br><sub>Built from one prompt</sub></td>
  </tr>
  <tr>
    <td colspan="4" align="center"><b>⚙️ Make it yours</b></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/readme/screens/themes_light.webp" alt="Theme gallery with light and dark themes" width="200"><br><sub>Light and dark themes</sub></td>
    <td align="center"><img src="docs/readme/screens/settings.webp" alt="Settings" width="200"><br><sub>Settings</sub></td>
    <td align="center"><img src="docs/readme/screens/mcp_presets.webp" alt="One-tap MCP server presets" width="200"><br><sub>One-tap MCP servers</sub></td>
    <td align="center"><img src="docs/readme/screens/jarvis_settings.webp" alt="Jarvis voice assistant settings" width="200"><br><sub>Jarvis voice assistant</sub></td>
  </tr>
</table>

---

## What you get

A short tour of everything in the app. Every title opens its full guide on the [website](https://HassanDevo.github.io/Pico-Dev/docs/). For AI tools, the whole documentation is also one text file: [llms-full.txt](https://HassanDevo.github.io/Pico-Dev/llms-full.txt) (index: [llms.txt](https://HassanDevo.github.io/Pico-Dev/llms.txt)).

### Five coding agents

Each one is the real CLI of its maker, running in the app's Linux environment. The app reads their structured output, so replies, approvals, questions, subagents and diffs show up as a proper chat, not terminal text. Turn on any of them in **Settings → Agents**.

| Agent | In short |
| :--- | :--- |
| [**Antigravity**](https://HassanDevo.github.io/Pico-Dev/docs/agents/antigravity/) | Google's `agy` CLI on your Google plan: live quota, security presets and cloud agents. |
| [**Claude Code**](https://HassanDevo.github.io/Pico-Dev/docs/agents/claude-code/) | Anthropic's `claude` CLI: your Claude plan or Console account, or OpenRouter, Kimi, DeepSeek and GLM with your own key. |
| [**OpenCode**](https://HassanDevo.github.io/Pico-Dev/docs/agents/opencode/) | The open-source agent: 200+ providers, local models with Ollama or LM Studio, and free models with no account. |
| [**Codex**](https://HassanDevo.github.io/Pico-Dev/docs/agents/codex/) | OpenAI's `codex` CLI with your ChatGPT account: plan mode, `/review` and queued messages. |
| [**DeepSeek Harness**](https://HassanDevo.github.io/Pico-Dev/docs/agents/deepseek-harness/) | DeepSeek's `dsh`: 24 built-in providers or your own OpenAI, Anthropic or Gemini endpoint. In the normal (arm64) app for now. |

- [**Bring your own models**](https://HassanDevo.github.io/Pico-Dev/docs/agents/bring-your-own-models/): use other providers, local models and free models with your own keys.
- [**On-device models**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/on-device-models/): chat offline with a model that runs on the phone's GPU.

### Chat and voice

- [**Chat**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/chat/): streaming replies, tool cards with diffs, approvals, plan mode, subagents, images, costs and slash commands.
- [**Jarvis**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/jarvis/): use the whole app by voice and hand over long tasks, even with the screen off.
- [**Teams**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/teams/): AI members you work with like colleagues, each with a role, a memory and their own agent.
- [**Global context**](https://HassanDevo.github.io/Pico-Dev/docs/tools-and-extensions/global-context/) and [**agent memory**](https://HassanDevo.github.io/Pico-Dev/docs/tools-and-extensions/agent-memory/): standing instructions and memory shared by every agent.

### Build on the phone

- [**Linux terminal**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/terminal/): Termux packages with `pkg`, Python, Node, Git and Go. No root and no proot.
- [**Code editor and Git**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/editor-and-git/): a touch-friendly editor, diffs, commit, pull and push, plus [GitHub](https://HassanDevo.github.io/Pico-Dev/docs/power-features/github/) sign-in.
- [**Browser**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/browser/): preview your site, let the agent click around, or drive it with Playwright and Puppeteer.
- [**Build Android apps**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/android-development/): Kotlin / Compose, Flutter and React Native, built on the phone.
- [**Ubuntu chroot**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/ubuntu-chroot/): on rooted phones, a real Ubuntu with `apt`, `glibc` and `sudo` at full speed.
- [**Linux desktop**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/x11-desktop/): XFCE or LXQt and Linux GUI apps through Termux:X11.
- [**Checkpoints**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/project-checkpoints/): a hidden copy of the project before every message, to undo what an agent did.

### Tools for your agents

- [**Built-in MCP servers**](https://HassanDevo.github.io/Pico-Dev/docs/tools-and-extensions/built-in-mcp-servers/): one tap gives every agent the browser, the terminal, your phone, your notes, themes, pets and more.
- [**Plugins**](https://HassanDevo.github.io/Pico-Dev/docs/tools-and-extensions/custom-plugins/) and [**skills**](https://HassanDevo.github.io/Pico-Dev/docs/tools-and-extensions/skills/): add tools and know-how to the agents, from a ZIP or a GitHub repository ([Plugin SDK](extension_docs/README.md)).
- [**Mini apps**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/mini-apps/): small apps that run like real Android apps, from the store or built by an agent.
- [**Reverse engineering**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/reverse-engineering/): REA lets agents unpack APKs and dig into Flutter, React Native and native code.
- [**Android automation**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/android-automation/): agents tap, type and read the phone, or use apps on a hidden virtual screen (beta).
- [**Network Interceptor**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/network-interceptor/): see, edit and replay what the apps on your phone send, and let agents read the traffic.

### Your phone, your way

- [**Themes**](https://HassanDevo.github.io/Pico-Dev/docs/settings/themes/): light, dark and custom themes, with drawn wallpapers or your own picture.
- [**Pets**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/pets/): Gemmy and friends show which chats need you, even over other apps, with more in the Pet Store.
- [**Floating chat**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/floating-chat-and-gemmy/): chat and keep notes on top of any other app.
- [**Home screen**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/home-screen/): widgets for chats and scripts, any chat as an icon, and your files in other apps.
- [**Private Space**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/private-space/): passwords, API keys and 2FA codes, encrypted and out of reach of the agents.
- [**Your language**](https://HassanDevo.github.io/Pico-Dev/docs/settings/language/): languages made by the community, or let an agent translate the app.
- [**Notes and files**](https://HassanDevo.github.io/Pico-Dev/docs/using-the-app/files-and-notes/): notes, to-dos and a file manager, also open to the agents.
- [**Backups**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/backups/) and [**data protection**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/data-protection/): back up the environment, projects and chats, and guard against an accidental uninstall.

### Run the agents elsewhere

- [**Connect to PC**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/connect-to-pc/): use the agents on your PC from the phone, with [Pico Dev for PC](https://github.com/HassanDevo/picodev-vscode) (a VS Code extension, or in your browser without VS Code). Same chats on both.
- [**Server mode**](https://HassanDevo.github.io/Pico-Dev/docs/power-features/server-mode/): run the agents on your own VPS, so they keep working while the phone sleeps. Full guide: [docs/remote-server.md](docs/remote-server.md).
- **Cloud agents**: run [Antigravity](https://HassanDevo.github.io/Pico-Dev/docs/agents/antigravity/) chats on a Google cloud machine.

> [!CAUTION]
> A server on the internet is a target. Before you put the bridge on one, read the security part of the [server guide](docs/remote-server.md) and test your protections yourself.

---

## Download

Get the latest APK from [Releases](https://github.com/HassanDevo/Pico-Dev/releases). [Which APK to pick](https://HassanDevo.github.io/Pico-Dev/docs/getting-started/downloads/), and [how to install it](https://HassanDevo.github.io/Pico-Dev/docs/getting-started/installation/). Coming from the old `com.termux` build? See [Moving from the old app](https://HassanDevo.github.io/Pico-Dev/docs/getting-started/moving-from-the-old-app/).

**Termux inside, not a Termux fork.** The app is written from scratch and uses Termux's terminal libraries, bootstrap and packages. It installs as `ai.picodev` next to the Termux app, and rewrites each package for its own path instead of using proot, so everything runs at full speed. The common `termux-*` commands are built in; for the rest, install Pico Dev's [Termux:API](https://github.com/HassanDevo/Pico-Dev-RSS/releases) and [Termux:X11](https://github.com/HassanDevo/Pico-Dev-RSS/tree/main/Companions) companions ([details](https://HassanDevo.github.io/Pico-Dev/docs/other-apps/termux-companions/)).

---

## How it works

The app talks to a local Go server, the bridge, which starts the agents and relays their work. More on the website: [How it works](https://HassanDevo.github.io/Pico-Dev/docs/getting-started/how-it-works/).

```
┌──────────────────────────────────────────────────────────────────────────┐
│                           Pico Dev Android app                            │
│         Compose UI · terminal · editor · browser · MCPs · Jarvis         │
└───────────────────────┬─────────────────────────────────┬────────────────┘
                        │ HTTP / WebSocket                │ HTTP / WS
                        │ localhost:1234                  │ localhost:1235
┌───────────────────────┴────────────────────────┐   ┌────┴────────────────┐
│              agy_ide_bridge (Go)               │   │   Antigravity hub   │
│      Git · files · plugins · agent relays      ├──►│      agy --hub      │
│       starts and supervises every agent        ├─┐ │  (Google's agy CLI) │
└───────┬──────────────────┬──────────────────┬──┘ │ └─────────────────────┘
        │ stream-json      │ HTTP + SSE       │    └─ JSON-RPC (stdio) ─┐
        │                  │                  │ JSON-RPC (stdio)        │
┌───────┴────────┐ ┌───────┴────────┐ ┌───────┴────────┐ ┌──────────────┴─┐
│  Claude Code   │ │    OpenCode    │ │     Codex      │ │DeepSeek Harness│
│  one process   │ │   one shared   │ │   one shared   │ │   one shared   │
│    per chat    │ │ opencode serve │ │codex app-server│ │   dsh process  │
└────────────────┘ └────────────────┘ └────────────────┘ └────────────────┘
```

---

## Building from source

**Requirements:** JDK 21, the Android SDK (API 37), Android NDK 27.1.12297006 for the Termux terminal library and Go 1.26.12 or newer for the bridge.

```bash
git clone https://github.com/HassanDevo/Pico-Dev.git
cd Pico-Dev
# The Termux terminal and am sources are vendored here: there are no submodules to initialize.

# Build the debug APK, or build and install it on a connected phone
./gradlew assembleDebug
./gradlew installDebug

# x86_64 instead of arm64
./gradlew assembleDebug -Pabi=x86_64
```

The APK is written to `app/build/outputs/apk/debug/`. The arm64 debug build is **Pico Dev** (`ai.picodev`), signed with the bundled debug key. Debug builds include the Ubuntu chroot's bridge; a release build adds it with `-Pchroot=true`. `./scripts/build_all_apks.sh` builds and copies the APK to `output/` (`--release`, `--x86_64` and `--chroot` choose the build). The project layout and more: [Build from source](https://HassanDevo.github.io/Pico-Dev/docs/developers/build-from-source/).

### Custom package ID and app name

To install a separate debug app called **My Coder**, run either command from the project root. No source edits are needed.

```bash
./gradlew :app:assembleDebug -PappId=io.mycoder -PappName="My Coder"
# Or copy the APK to output/ with the build script
./scripts/build_all_apks.sh --app-id io.mycoder --app-name "My Coder"
```

Both flags are optional. Choose a unique package ID of **exactly 10 ASCII characters**, including dots, so Pico Dev can rewrite Termux paths in place. The display name can contain spaces. See the [custom build guide](docs/change-package-name-and-icon.md) for defaults, GitHub Actions, icons and signing.


---

## Related projects

Pico Dev comes in parts that link to each other:

| Project | What it is | Repository |
|---|---|---|
| **Pico Dev** (Android app) | The coding agents, a Linux terminal, an editor and a browser on your phone. With **Connect to PC** it also uses the agents of a PC that runs Pico Dev for VS Code. | [HassanDevo/Pico-Dev](https://github.com/HassanDevo/Pico-Dev) |
| **Pico Dev for PC** | The same agents and chat on your computer: a VS Code extension, or lightweight in your browser without VS Code. Its **Connect phone** lets the app on your phone use them. | [HassanDevo/picodev-vscode](https://github.com/HassanDevo/picodev-vscode) · install: [VS Code Marketplace](https://marketplace.visualstudio.com/items?itemName=HassanDevo.picodev-vscode), [Open VSX](https://open-vsx.org/extension/HassanDevo/picodev-vscode) |
| **Pico Dev Browser Bridge** (Chrome extension) | Lets agents in Pico Dev for VS Code use your real Chrome. Not needed by the Android app, which has its own browser. | [HassanDevo/picodev-browser-extension](https://github.com/HassanDevo/picodev-browser-extension) · not in the Chrome Web Store yet: installed with *Load unpacked* from Pico Dev for VS Code |
| **Pico Dev Languages** | The app's translations, made by the people who use it and downloaded from **Settings → Language → Get more languages** (the app ships only English). Also the step-by-step guide to adding or improving a language, the file format and the check every translation passes. | [HassanDevo/Pico-Dev-RSS](https://github.com/HassanDevo/Pico-Dev-RSS) |
| **Pico Dev mini apps** | The official mini apps (Habits, Pocket Notes, Sky, Gallery, Focus, Dev Toolbox, Explorer, Showcase), installed from **Mini Apps → Get apps**. Also the guide to building and publishing your own: real app sources using every SDK feature, signed `.agapp` packages, the catalog format and the `agapp.mjs publish` tool. | [HassanDevo/Pico-Dev-RSS](https://github.com/HassanDevo/Pico-Dev-RSS) |

---

## Contributing

Issues, ideas and pull requests are welcome. Before you open an issue, read the [issue guide](ISSUE_GUIDE.md). Before you write code, read [CONTRIBUTING.md](CONTRIBUTING.md): every pull request needs an issue that a maintainer approved first. **Translations** go to [Pico Dev Languages](https://github.com/HassanDevo/Pico-Dev-RSS): its README shows how to add or update a language, with or without git. For help, join the [Discord server](https://discord.gg/aF5qGWBC) or the [WhatsApp community](https://chat.whatsapp.com/IGQX8q9zSVV0RarG70sclV?s=cl&p=a&mlu=4&ilr=4).

**Docs and guides:** the user guide lives on the [website](https://HassanDevo.github.io/Pico-Dev/docs/): how to install and set up Pico Dev, every screen and setting, the agents, MCP, plugins, mini apps, how-to guides and troubleshooting. Its source is a separate repository, [HassanDevo/picodev-website](https://github.com/HassanDevo/picodev-website). The docs are new and need improvement: if you figured something out, found a page that's wrong or unclear, or want to add a guide or screenshots, please contribute there (every docs page has an **Edit this page on GitHub** link).

## Privacy

Pico Dev has no analytics and no tracking: it sends nothing about you or how you use it. Chats, prompts, code, files, account emails and API keys stay on your phone, and only what you connect (your own model provider, a PC you pair, a repository you add) receives anything.

## Support Pico Dev

Pico Dev is free, open-source, has no ads and no tracking. It is built by its maintainer with help from kind [contributors](https://github.com/HassanDevo/Pico-Dev/graphs/contributors) and a lot of late nights.

If Pico Dev has saved you some time or made coding on your phone feel unfairly cool, the best ways to help are free: star the repository, share it with a friend, report a bug, or send a translation or a plugin. Every bit of that keeps the project going.

### GitHub star history

<a href="https://www.star-history.com/#HassanDevo/Pico-Dev&amp;Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=HassanDevo/Pico-Dev&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=HassanDevo/Pico-Dev&amp;type=Date" alt="Pico Dev’s GitHub stars over time" width="100%">
  </picture>
</a>

### GitHub downloads

[![Total GitHub release downloads over time and APK downloads by version](https://raw.githubusercontent.com/HassanDevo/Pico-Dev/download-stats/downloads.svg)](https://github.com/HassanDevo/Pico-Dev/releases)

The total includes all release files. The bars count APK downloads across all builds of each version, including updates and repeat downloads.

## Disclaimer

Pico Dev is an independent project. It is not affiliated with, endorsed by or sponsored by Google, Anthropic, OpenAI, OpenCode, DeepSeek or any other AI provider. Antigravity, Claude, Claude Code, Codex, DeepSeek and other product names are trademarks of their owners and are used here only to say which tools the app works with.

Pico Dev does not include these tools. You install each one from its official source and sign in with that tool's own login, and the app gives you an interface on top of it. Your use of each tool and account is covered by that provider's own terms, the same as when you use the tool from a terminal.

Pico Dev is free software, provided as is, without warranty, as described in the [license](LICENSE).

## License

Copyright (C) 2026 HassanDevo. Licensed under the [GNU General Public License v3.0](LICENSE) or any later version.
