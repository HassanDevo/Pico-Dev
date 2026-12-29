# PicoDev changelog

Every change in every PicoDev release, newest first. Prereleases are marked *alpha* or *beta*.
This file is made from the history of `version.json` by `scripts/changelog_history.py` after each release: don't
edit it by hand.

For what the app can do today, see the [README](README.md) and the [docs](https://HassanDevo.github.io/Pico-Dev/docs/). The whole
documentation as one text file, for AI tools: [llms-full.txt](https://HassanDevo.github.io/Pico-Dev/llms-full.txt).

## 1.7.5 · 2026-12-29

1. Debug testing build v1.7.5

## 1.7.4 · 2026-12-29

1. Debug testing build v1.7.4

## 1.7.3 · 2026-12-29

1. Green quick-action button: clean minimal 2-second app restart (AlarmManager relaunch + exit); projects, chats and Linux rootfs stay untouched
2. Red quick-action button: OpenCode quota reset & failover - stops OpenCode, clears only auth/state/cache (keeps opencode.db chat history, projects and binaries), and rotates a fresh public proxy with a 3-second health check (direct connection fallback)
3. Red quick-action button: merges a GitHub Models backup provider (DeepSeek-R1, DeepSeek-V3, gpt-4o, Llama-3.3-70B-Instruct; GITHUB_TOKEN) into ~/.config/opencode/opencode.json and cleanly stops bridge, SSH and agent processes
4. OpenCode launcher and local bridge apply the rotated proxy environment from ~/.config/picodev/active_proxy.env on next launch

## 1.7.2 · 2026-12-29

1. Deep Reset: rotate guest identity, local bridge/session tokens and local ports, clear caches/temp data, and reinitialize a fresh guest session
2. Blender · 3D Modeling device tool: set up Blender 4.0 + Xvfb, uv/uvx and the Blender MCP Addon in Ubuntu (Termux proot or rooted chroot)
3. Start/stop a background Blender MCP server on localhost:9876 and connect it to Antigravity, Claude Code, Codex, OpenCode or DeepSeek Harness with the Blender MCP preset
4. Deep Reset now also clears OpenCode auth/state/cache leftovers

## 1.7.1 · 2026-12-29

1. Deep Reset: rotate guest identity, local bridge/session tokens and local ports, clear caches/temp data, and reinitialize a fresh guest session
2. Blender · 3D Modeling device tool: set up Blender 4.0 + Xvfb, uv/uvx and the Blender MCP Addon in Ubuntu (Termux proot or rooted chroot)
3. Start/stop a background Blender MCP server on localhost:9876 and connect it to Antigravity, Claude Code, Codex, OpenCode or DeepSeek Harness with the Blender MCP preset
4. Deep Reset now also clears OpenCode auth/state/cache leftovers

## 1.7.2 · 2026-12-29

1. Deep Reset: rotate guest identity, local bridge/session tokens and local ports, and clear caches/temp data
2. Deep Reset now rotates a fresh User-Agent and X-Client-ID / X-Device-Fingerprint headers across agent and bridge HTTP requests, evicts connection pools, and clears OpenCode auth/state/cache leftovers
3. Blender · 3D Modeling device tool with uv/uvx, Blender + Xvfb, MCP add-on and background server on port 9876

## 1.7.1 · 2026-12-29

1. Deep Reset: rotate guest identity, local bridge/session tokens and local ports, clear caches/temp data, and reinitialize a fresh guest session
2. Blender · 3D Modeling device tool: set up Blender 4.0 + Xvfb, uv/uvx and the Blender MCP Addon in Ubuntu (Termux proot or rooted chroot)
3. Start/stop a background Blender MCP server on localhost:9876 and connect it to Antigravity, Claude Code, Codex, OpenCode or DeepSeek Harness with the Blender MCP preset
4. Deep Reset now also clears OpenCode auth/state/cache leftovers

## 1.7.0 · 2026-12-27

1. Deep Reset: rotate guest identity, local bridge/session tokens and local ports, clear caches/temp data, and reinitialize a fresh guest session
2. Blender · 3D Modeling device tool: set up Blender 4.0 + Xvfb, uv/uvx and the Blender MCP Addon in Ubuntu (Termux proot or rooted chroot)
3. Start/stop a background Blender MCP server on localhost:9876 and connect it to Antigravity, Claude Code, Codex, OpenCode or DeepSeek Harness with the Blender MCP preset

## 1.6.0 · 2026-12-24

1. Pico Dev 1.6.0 brings the newer feature set to Pico Dev, with Pico Dev's own package, resources and update system
2. A redesigned UI across the app, with opt-in Liquid Glass, custom fonts and refreshed navigation pills
3. Chat wallpaper: 18 built-in scenes, light and dark variants, or your own photo
4. Read aloud with voices from Fish Audio, ElevenLabs or a custom API; chat and Jarvis can use different voices
5. Message queue: queue follow-ups while an agent replies, then edit, reorder, pause or send them
6. Teams and group chats, with Teams Hub, routines, task trees and shared memory
7. Pets: the in-app and floating pet, the Pet Store and a pet MCP; mini apps get a new signed SDK and catalog
8. Network Interceptor with its own capture engine, virtual screen preview, and a desktop companion app
9. DeepSeek Harness joins Antigravity, Claude Code, Codex and OpenCode as a built-in agent
10. Pico Dev now installs its own full Linux environment from Pico-Dev-RSS and checks updates from Updates/version.json
11. Pico Dev's own Termux:X11, Termux:API, chroot and render bundle come from Pico-Dev-RSS
12. Self-contained source tree: the Termux terminal and am sources are vendored, with no Git submodules

## 1.5.0 · 2026-12-23

1. Pico Dev 1.5.0 brings the full feature set to Pico Dev, with Pico Dev's own package, resources and update system
2. A redesigned UI across the app, with opt-in Liquid Glass, custom fonts and refreshed navigation pills
3. Chat wallpaper: 18 built-in scenes, light and dark variants, or your own photo
4. Read aloud with voices from Fish Audio, ElevenLabs or a custom API; chat and Jarvis can use different voices
5. Message queue: queue follow-ups while an agent replies, then edit, reorder, pause or send them
6. Teams and group chats, with Teams Hub, routines, task trees and shared memory
7. Pets: the in-app and floating pet, the Pet Store and a pet MCP; mini apps get a new signed SDK and catalog
8. Network Interceptor with its own capture engine, virtual screen preview, and a desktop companion app
9. DeepSeek Harness joins Antigravity, Claude Code, Codex and OpenCode as a built-in agent
10. Pico Dev now installs its own full Linux environment from Pico-Dev-RSS and checks updates from Updates/version.json
11. Pico Dev's own Termux:X11, Termux:API, chroot and render bundle come from Pico-Dev-RSS
12. Self-contained source tree: the Termux terminal and am sources are vendored, with no Git submodules

## 3.0.0 · 2026-12-23

1. Pico Dev 3.0.0 brings the full v3 feature set to Pico Dev, with Pico Dev's own package, resources and update system
2. A redesigned UI across the app, with opt-in Liquid Glass, custom fonts and refreshed navigation pills
3. Chat wallpaper: 18 built-in scenes, light and dark variants, or your own photo
4. Read aloud with voices from Fish Audio, ElevenLabs or a custom API; chat and Jarvis can use different voices
5. Message queue: queue follow-ups while an agent replies, then edit, reorder, pause or send them
6. Teams and group chats, with Teams Hub, routines, task trees and shared memory
7. Pets: the in-app and floating pet, the Pet Store and a pet MCP; mini apps get a new signed SDK and catalog
8. Network Interceptor with its own capture engine, virtual screen preview, and a desktop companion app
9. DeepSeek Harness joins Antigravity, Claude Code, Codex and OpenCode as a built-in agent
10. Pico Dev now installs its own full Linux environment from Pico-Dev-RSS and checks updates from Updates/version.json
11. Pico Dev's own Termux:X11, Termux:API, chroot and render bundle come from Pico-Dev-RSS
12. Self-contained source tree: the Termux terminal and am sources are vendored, with no Git submodules

## 1.0.0 · 2026-11-28

1. Pico Dev now downloads its resources from its own Pico-Dev-RSS repository and checks updates from Pico-Dev.
2. Added Shizuku and root next to ADB: choose how agents reach your phone in Settings → ADB Connect. Agents use adb, Shizuku (rish) or root only when you ask
3. ADB Connect now reconnects a paired phone by itself when you open it or tap refresh
4. Fixed Antigravity sign-in: when your Google account isn't allowed, the app now shows why instead of waiting forever
5. Fixed OpenCode custom providers whose models didn't show up in the model list or in chat (newer OpenCode versions)
6. Redesigned OpenCode's custom provider editor: full screen, fast with hundreds of models, with search, filters and select all
7. Added Images, Reasoning and Tools switches for each model of an OpenCode custom provider; "Fetch from endpoint" fills them in from the endpoint, Ollama or models.dev
8. Added Effort and Thinking controls to OpenCode chats for models that support them, and a warning when you attach an image to a model that can't read images
9. Added a "Fold after" option for grouped agent steps: how many steps fold into one pill (2 by default)
10. Agent memory is now on by default; saving chats for agents to look up is now off by default
11. Added Settings → Updates: get beta updates, and choose how often PicoDev checks for updates in the background
12. Fixed the app not starting on Android 7 and 8
13. Back on the main chat screen now moves PicoDev to the background instead of closing it
14. Fixed a crash on the Claude Code and Codex Plugins pages when the same plugin was installed more than once
15. Added a Discord community link in Settings → About
