package ai.picodev.domain.model

/** Which coding agent owns a conversation. Fixed when the conversation is created. */
enum class AgentKind {
    AGY,
    CLAUDE,
    OPENCODE,
    CODEX,
    /** DeepSeek Harness (npm @deepseek-ai/dsh), run by the bridge: any provider, custom ones included (data/agent/dsh). */
    DSH,
    /** On-device models run by the app itself (LiteRT-LM): plain chat, no tools (data/agent/local). Last in every list. */
    LOCAL,
    /** Kilo CLI (npm @kilocode/cli): OpenCode-fork agent, reuses the OpenCode bridge. */
    KILO_CLI,
    /** Freebuff (npm freebuff): zero-config CLI agent. */
    FREEBUFF
}
