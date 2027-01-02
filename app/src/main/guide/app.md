# Using Pico Dev for Android

## Getting around
Open the sidebar from chat to see conversation history. The gear opens Settings. Use search there to find a page or jump to a particular control. Search follows the app language. The reference uses English. A result may point to a prerequisite when a feature is off.
Use the navigation pills, bottom bar or page overview to switch between chat and tools. Back follows the pages you actually visited. In a floating chat, a shortcut opens in that window.

## Bottom navigation
Open Settings → Chat & navigation → Bottom navigation. Set Navigation style to Bottom bar or Both. Choose Floating pills to turn the bar off and return to your saved pills. Bar size, Hide with keyboard and Haptic feedback adjust the bar itself. This setting controls the main Android window.
Under Pinned pages and chats, keep at least three pages. You can pin every available page. Drag the handles to change their order. Try the bottom bar is a local preview.
Tap an icon to open a page. Swipe sideways to see more icons. To select by dragging, hold an icon first, slide across the row and release on the page you want.
In chat, the icons share the message box. The sidebar slides over them. Tap outside the three-dot menu to dismiss it before switching pages.
In Browser, use the upper row for browser controls and the lower row to switch app pages. Tap the tab count to see open web pages. The app icons stay below the tab overview controls.
Settings uses the full screen and hides both the bar and floating pills. Use Back to return.
To reach unpinned tools, tap with two fingers to open Pages. With TalkBack, focus a tab and choose Pages from its actions. To enable the gesture, open Settings → Chat & navigation → Navigation pills → Tap action & overview → Two-finger tap. Drag a page in the overview to change its order independently of the bar.
Turn off Hide with keyboard to keep the bar above the keyboard when space permits. Glass effects and Liquid glass follow Settings → Appearance → Glass & motion. The bar stays solid over private content and native editors, terminals and browser pages.

## Pin a chat to the bottom bar
With Bottom bar or Both enabled, long-press a conversation in the sidebar or open its three-dot menu. Tap **Pin to bottom navigation bar**, select an icon or **Choose picture**, then tap **Save**. Pictures are cropped to a square. Tap the new icon to open that conversation. Switch between pinned chats, then tap **Chat** to return to your last regular conversation or unsent draft. If there’s no regular conversation to return to, Chat opens a new draft. **Pin to top** only changes the sidebar order.

To remove a shortcut, long-press the chat in the sidebar or open its three-dot menu and tap **Unpin from bottom navigation bar**. The conversation and its sidebar pin stay in place.

Open Settings → Chat & navigation → Bottom navigation → Pinned pages and chats. Drag a handle to move a shortcut among the pages. Tap its icon to change it. Uncheck the chat to remove just the shortcut. Chats do not count toward the three required pages.

## Chat wallpaper
Chat starts with no wallpaper. Open Settings → Appearance → Chat wallpaper and scroll below Fade. Tap a scene to apply it immediately. The selected scene has a checkmark. Choose None for a plain chat or Follow light and dark mode for Mountain Mist in light mode and Nebula in dark mode.
Use Choose picture to pick a photo. Pico Dev keeps a local copy that you can select again with My picture. Adjust Fade below the preview to make text easier to read. Photos and built-in scenes have separate fade settings. Soften the picture blurs the whole photo. For blur behind the chat controls, use Settings → Appearance → Glass & motion → Glass effects on a supported device.

## Theme card power buttons
On the Settings home page, the Theme card has three power buttons on the right. Green restarts Pico Dev, amber runs Deep Reset, and red exits the app.
Deep Reset starts over as a new guest: it stops agents, SSH and the local bridge, rotates anonymous device, installation and machine IDs, clears temporary caches and browser data, and restarts the local bridge on fresh ports with a new session token. Projects, chats, memory, uploads, installed Linux packages and agent binaries stay untouched. When it finishes, Pico Dev shows "Fresh guest identity & quotas initialized".

## Battery and background work
Open Settings → Battery & background. Check Battery optimization at the top. If it says On (Android may stop Pico Dev in the background), tap Manage battery optimization and allow Pico Dev. Also check the phone maker's battery settings in Pico Dev's app info.
Turn on Keep working with the screen off to hold a CPU wake lock during agent replies, Teams work or Read Aloud. Automatic timeout sets its limit. Keep the screen on during work only keeps the display on while Pico Dev is visible. For terminal jobs use Hold a manual CPU wake lock with Manual wake lock timeout. Wi-Fi performance lock is only for streams that need low latency.
If Android kills terminal or agent processes, open Child process restrictions. In Developer options turn on Disable child process restrictions when it is offered. With ADB connected you can also use Turn off the limit. This affects every app on the phone.

## New chat, agent and project
Start a new chat with the new conversation button or the sidebar. Choose the agent before sending the first message. A conversation keeps its agent. To enable a missing one, open Settings → Agents → Manage agents. The agent picker layout is under Settings → Chat & navigation → Agent picker.
Choose the project from the header before starting. In an existing chat the project row can show status instead. Changing a folder in the editor does not move a running conversation. Check the project and execution host before suggesting file paths.

## Model, thinking, permissions and context
Tap the model name in the composer to search models, filter providers and see usage when the provider reports it. A missing model can mean the wrong agent, provider, account or an unfinished download. If an agent is busy, it may require waiting for the reply to finish before switching.
Tap the sliders beside the model name for thinking, effort, mode, permissions, context or prompts. Available controls depend on the agent and model. A two-way choice may be a switch. For agent setup use Settings at the bottom of this menu, equivalent to Settings → Agents → the current agent. Back returns to chat.
Approvals apply to the requested operation. Read the target and scope before allowing anything. A model's context window is the amount of conversation it can use. A provider's usage quota is a separate limit. Compact summarizes earlier messages and can lose detail. Preserve important instructions before compacting.

## Which agent to configure
Antigravity uses the agy hub. Check the account, CLI and connection. Its cloud chats run on a separate machine. A phone file path alone cannot give that machine a file.
Claude Code uses the Claude CLI. Check sign-in or provider credentials, chat defaults, permission rules and memory in its own settings.
Codex has account, usage, providers and permission settings. Plan mode and reasoning effort, when offered, are in the sliders menu.
OpenCode uses its own server and providers. Build and Plan are modes inside OpenCode. They do not switch the chat to a different coding agent.
Kilo CLI uses its own server and providers. Install or update it from Settings → Kilo CLI → Server (Node.js is needed); its settings and chats are separate from OpenCode.
Freebuff uses a free Freebuff account, not an API key. Install its runtime on demand from Settings → Freebuff → Server (Node.js is needed), then open Settings → Freebuff → Authorization, tap Sign in with Freebuff and finish signing in on the browser page that opens. Chats stay unavailable until you are signed in.
DeepSeek Harness uses dsh and its own installation, providers and permissions. It is unavailable on x86_64 builds.
On-device runs downloaded models locally. Check the runtime and installed model first. Chat settings in the sliders menu opens generation controls. Settings opens the full On-device page. On-device lacks coding-agent tools, shell access and live account information.

## Sending and revisiting work
Use + for attachments or type @ to find a project file. Check that uploads finish. A file reference requires access from the agent's machine. A copied attachment and a link to a project file have different lifetimes.
While an answer is running, queue controls can hold a follow-up. Sending now can interrupt the current turn depending on the agent. Stop affects the running work. Review the queue separately. Use the prompt list to revisit earlier questions.
Conversation history, model context, agent memory and project files are separate. For persistent instructions look under Settings → Agents → Global context. Agent memory and Teams member knowledge have their own scopes. Project checkpoints concern files. Before restoring one, review the affected files and preserve later work.

## Skills, slash commands, plugins and MCP
A skill supplies instructions. An MCP server exposes tools. A plugin can bundle capabilities. Installing a skill alone cannot grant camera, filesystem, browser or shell access.
Type / at the start of a message. For help with the app, tap /picodev at the top of the list and enter your question. Browse the sections below for the active agent's commands, skills and app shortcuts, or continue typing a name to search across sections. Exact names appear first. Use /plu: to browse enabled Pico Dev plugins and their skills. Manage text expansions under Settings → Extensions → Custom commands.
If a tool is missing, check the active agent's MCP page, whether the server is enabled and connected, and any required Android permission. Refresh tools or start a fresh chat after setup if needed. A browser tool controls the supported browser. Android Automation controls the phone through separate permissions.
Settings → Extensions → Agent tools groups shortcuts by enabled agent. Use it to compare MCP servers, skills and supported plugins across agents. Configuring one agent does not automatically configure the rest.

## Recommended skills and MCP servers
Each agent has its own Skills and MCP servers pages under Settings → Agents → the agent. On Skills, the Recommended row sits above the URL field in Add skills from GitHub. Tap a chip such as Superpowers or Android Skills, tap Find, tick the skills you want and tap the Add button. Start a new chat so the agent loads them.
On MCP servers, recommended third-party servers are part of the Quick presets grid, from Context7 and DeepWiki to GitHub, Playwright and Unity. Tap a tile, review the fields and save. Some presets ask for a key or token, and stdio presets need Node.js or Python in the terminal environment. A server already configured shows Added.
Add a skill or server separately for each agent. One agent's page does not change the others.

## Chat notification sound
Open **Settings → Notifications & alerts** and turn on **Chat notifications**. Under **Presentation**, **Notification sound** is on by default. Turn it off to keep chat alerts quiet. The vibration switches are independent.

An approval, question, completed reply or error in another chat can play a short chime. With **Banner while Pico Dev is open** enabled, you hear it with the banner. In the background, Android handles the notification. Opening that chat or moving an existing request to the notification shade does not play it again.

If alerts stay silent, check notification volume, silent mode and Do Not Disturb. Tap **Android notification settings** on the same page to check the sound assigned to each channel. Pico Dev keeps your existing channel choices.

## Check for agent updates
Open Settings → Agents → Agent updates or Settings → About & help → Updates. Automatic checks are on by default and repeat every 30 days. Select which agents to check, change the interval from 1 to 365 days, or turn off automatic checks. Tap **Check agents now** for a manual check. Each phone environment and server keeps its own settings. Manage a connected computer’s agents on that computer.

Automatic checks start no earlier than two minutes after launch while Pico Dev is open, connected and idle. Checks read versions only. When updates are available, review the device and versions, select agents and tap **Update selected**. **Later** waits until the next scheduled check. **Skip these versions** hides those releases from automatic reminders. Finish active work first. Updating Antigravity restarts its server.

For one agent, open its CLI settings and tap **Check for updates**. If a newer compatible release is available, tap **Update**, then **Update selected**. DeepSeek Harness uses the supported pinned version. Termux checks the local Codex package list, which can be out of date. If Codex reports a missing OpenSSL library, open Settings → Agents → Codex → Account & CLI and tap **Refresh and update Codex and OpenSSL**. If checks report an old bridge, update the bridge first.

## Examples of common requests
“Where can I change Codex approvals?” For the current chat use the sliders menu and look for Permissions. For new chats open Settings → Agents → Codex → Permissions → Approvals.
“How can I get a different default answer style?” For shared instructions see Settings → Agents → Global context. For one tool or agent, check its own instructions and defaults first. For a reusable prompt you choose when to run, create a custom command.
“Where do I change the icons above chat?” Open Settings → Chat & navigation → Header shortcuts. To change the floating handles instead, open Navigation pills in that same category.
“Why is Thinking missing?” Check the model and agent first. Compatible controls can be called Thinking or Effort. Check the sliders menu, then look for a model that supports the desired option.

## Files, IDE, terminal and Run
Use Files to browse folders and the IDE to edit a project, search files and review Git changes. Save editor buffers before comparing them with on-disk results. Run keeps a folder's commands and output together. For an interactive shell use Terminal.
Check where agents run under Settings → Connections → Where agents run. The phone's Termux environment, an Ubuntu chroot, a connected PC and a remote server can have different home directories, packages and file paths. The terminal connection can also differ from the chat host. Installing a tool on one machine does not install it on another.
To work with an existing PC session, use Settings → Connections → Connect to PC. For terminal-only access, look for Terminal connection. For keyboard layout, extra keys and shortcuts use Settings → Terminal → Keyboard & shortcuts.
Check Git identity and account sign-in separately. A successful sign-in does not select a repository, branch or commit author. Review the diff before committing, especially when the agent and editor have both modified a file.

## Storage Analyzer and Recycle bin
In Files, tap Places at the start of the path bar, then Storage Analyzer. Pick a location chip and let the scan open Overview. Chips switch between Overview, Folder contents, Largest files, Largest folders, Cleanup suggestions, What grew and Storage map. In a folder, the top-right More menu also has Analyze this folder.
Long-press an item, or tap its icon, to select it, then tap Delete. In Review selection choose Move to Recycle bin or Delete permanently. Moved items still use space until you empty the bin or they expire.
Open Places → Recycle bin to Restore items, use Restore to… for another folder, or Delete permanently. Choose 7 days, 15 days, 30 days or Never for automatic deletion, or tap Empty Recycle bin.
If Storage Analyzer could not reach this machine, reconnect it or update its Pico Dev bridge. Reconnect a missing SD card before restoring its files.

## Android device tools
Open Settings → Device tools for ADB Connect, Android Automation, Android Development, Sculta · 3D Modeling, Network Interceptor and REA. Availability depends on the build and device. ADB Connect concerns shell access. Android Automation has its own permission and setup steps. Prefer the least access required for the task.
Android Development concerns building apps. Sculta · 3D Modeling installs sculta and sculta-mcp, a lightweight native Rust 3D modeling engine and stdio MCP server (no container or background server). Connect an agent to it with the Sculta MCP preset (sculta-mcp --root <project folder>); Sculta lives next to the other Device Tools in the terminal environment, or in the Ubuntu chroot on rooted phones when that is the runtime. REA handles inspection of app packages. Network Interceptor concerns traffic inspection. Captures can contain private data. Avoid asking for unredacted captures, tokens or logs.

## Browser, notes, private data and mini apps
Use Browser for websites and previews. For a quick interactive result in a chat, use a playground. For a reusable installable experience, open Mini Apps from the chat drawer. A mini app, an app plugin and a web page in a chat have different permissions.
Notes and to-dos are for everyday material. Private Space has separate protection. Never request passwords, API keys, recovery phrases or one-time codes in a chat. Direct the user to the relevant credential field.

## Voice, Jarvis and Teams
Read aloud plays an answer. Dictation turns speech into a draft. Live calls depend on agent and account support. Jarvis has separate voice, listening, wake and task preferences. When audio is missing check the relevant voice profile, quiet mode, microphone permission and playback route.
Teams groups AI members with roles, tasks and their own conversations. Member preferences and knowledge can differ from an ordinary chat. Jarvis can coordinate tasks when its tools are configured. Never assume a task finished without a result.

## Teams live work and member sessions
Open Teams Hub from the chat drawer. While a member answers in a Teams chat, a strip under the header shows its face, a pulsing dot and the current step, such as Thinking, Writing a reply, Waiting for approval or a tool name. Tap the strip to open its work sheet.
The sheet opens on Live and follows the turn. Open full chat gives it more room. Close it with the X, Close activity. For finished work, tap the work row under a reply; its chevron is labeled View work. The header then shows Read-only or Reply details, with Earlier steps and Next steps.
In the chat drawer, expand a Teams chat with the Member chats arrow to list each member's session. Tap one to review it, and use Earlier sessions, Newer sessions and Older sessions to page. No member sessions yet means no member has answered there.
If a member shows Can't work, open its page and check its agent, sign-in, model and permissions.

## Missing options, errors and recovery
First identify the agent, model, connection and exact message. Check whether the relevant agent or feature is enabled. Some controls depend on installed components, the CPU architecture, release channel, account, permissions or server mode.
For display issues check Appearance for themes, fonts, text size and glass effects. Chat & navigation controls message details, shortcuts and layout. A solid menu can be a device fallback.
For recovery, open Settings → Data & recovery. Project checkpoints help restore project files. Backups concern the supported environment. Protection contains safeguards against accidental data loss. Confirm which data and which host are involved before choosing a recovery method.
For connection problems distinguish the IDE bridge, the agent process and the provider. A working terminal does not establish that the model is authenticated. Check About & help for app information, updates and troubleshooting. Avoid recommending a reset or reinstall as a first step. Check what a backup includes before removing any data.
