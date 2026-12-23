package ai.picodev.ui.settings

import ai.picodev.i18n.L

/**
 * A GitHub repository of agent skills that [AgentSkillsPanel] suggests. [labelKey] and [hintKey] are en.json keys;
 * [recommendedText] turns them into text.
 */
data class RecommendedSkillRepo(
    val id: String,
    val repo: String,
    val labelKey: String,
    val hintKey: String
)

/**
 * An MCP server that the MCP pages suggest. [transport] is "http" (the server lives at [url]) or "stdio"
 * (the agent starts [command] with [args]). [headers] (http) and [env] (stdio) carry API key placeholders.
 */
data class RecommendedMcp(
    val id: String,
    val nameKey: String,
    val subtitleKey: String,
    val transport: String,
    val url: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val env: Map<String, String> = emptyMap()
)

/** Curated skill repositories, offered as chips in the skills importer (no subpath: the whole repository). */
val SKILL_REPOS = listOf(
    RecommendedSkillRepo("superpowers", "obra/superpowers", "settings.recommended.skill.superpowers", "settings.recommended.skill.superpowersHint"),
    RecommendedSkillRepo("agentSkills", "addyosmani/agent-skills", "settings.recommended.skill.agentSkills", "settings.recommended.skill.agentSkillsHint"),
    RecommendedSkillRepo("anthropicSkills", "anthropics/skills", "settings.recommended.skill.anthropicSkills", "settings.recommended.skill.anthropicSkillsHint"),
    RecommendedSkillRepo("androidSkills", "android/skills", "settings.recommended.skill.androidSkills", "settings.recommended.skill.androidSkillsHint"),
    RecommendedSkillRepo("expoSkills", "expo/skills", "settings.recommended.skill.expoSkills", "settings.recommended.skill.expoSkillsHint"),
    RecommendedSkillRepo("mattPocockSkills", "mattpocock/skills", "settings.recommended.skill.mattPocockSkills", "settings.recommended.skill.mattPocockSkillsHint"),
    RecommendedSkillRepo("vercelSkills", "vercel-labs/agent-skills", "settings.recommended.skill.vercelSkills", "settings.recommended.skill.vercelSkillsHint"),
    RecommendedSkillRepo("trailOfBitsSkills", "trailofbits/skills", "settings.recommended.skill.trailOfBitsSkills", "settings.recommended.skill.trailOfBitsSkillsHint"),
    RecommendedSkillRepo("semgrepSkills", "semgrep/skills", "settings.recommended.skill.semgrepSkills", "settings.recommended.skill.semgrepSkillsHint")
)

/** Curated MCP servers, offered as presets on every agent's MCP page. */
val MCP_SERVERS = listOf(
    RecommendedMcp("context7", "settings.recommended.mcp.context7", "settings.recommended.mcp.context7Hint", "http", url = "https://mcp.context7.com/mcp"),
    RecommendedMcp("deepwiki", "settings.recommended.mcp.deepwiki", "settings.recommended.mcp.deepwikiHint", "http", url = "https://mcp.deepwiki.com/mcp"),
    RecommendedMcp("memory", "settings.recommended.mcp.memory", "settings.recommended.mcp.memoryHint", "stdio",
        command = "npx", args = listOf("-y", "@modelcontextprotocol/server-memory")),
    RecommendedMcp("sequential-thinking", "settings.recommended.mcp.sequentialThinking", "settings.recommended.mcp.sequentialThinkingHint", "stdio",
        command = "npx", args = listOf("-y", "@modelcontextprotocol/server-sequential-thinking")),
    RecommendedMcp("repomix", "settings.recommended.mcp.repomix", "settings.recommended.mcp.repomixHint", "stdio",
        command = "npx", args = listOf("-y", "repomix", "--mcp")),
    // second batch
    RecommendedMcp("github", "settings.recommended.mcp.github", "settings.recommended.mcp.githubHint", "http",
        url = "https://api.githubcopilot.com/mcp/", headers = mapOf("Authorization" to "Bearer ")),
    RecommendedMcp("sentry", "settings.recommended.mcp.sentry", "settings.recommended.mcp.sentryHint", "http",
        url = "https://mcp.sentry.dev/mcp"),
    RecommendedMcp("tavily", "settings.recommended.mcp.tavily", "settings.recommended.mcp.tavilyHint", "stdio",
        command = "npx", args = listOf("-y", "tavily-mcp"), env = mapOf("TAVILY_API_KEY" to "")),
    RecommendedMcp("firecrawl", "settings.recommended.mcp.firecrawl", "settings.recommended.mcp.firecrawlHint", "stdio",
        command = "npx", args = listOf("-y", "firecrawl-mcp"), env = mapOf("FIRECRAWL_API_KEY" to "")),
    RecommendedMcp("exa", "settings.recommended.mcp.exa", "settings.recommended.mcp.exaHint", "stdio",
        command = "npx", args = listOf("-y", "exa-mcp-server"), env = mapOf("EXA_API_KEY" to "")),
    RecommendedMcp("brave-search", "settings.recommended.mcp.braveSearch", "settings.recommended.mcp.braveSearchHint", "stdio",
        command = "npx", args = listOf("-y", "@brave/brave-search-mcp-server", "--transport", "stdio"), env = mapOf("BRAVE_API_KEY" to ""))
)

/**
 * The text behind a catalog key. [L] has one accessor per en.json key and nothing to look a key up with, so every
 * key the catalog uses is listed here once; an unknown key shows itself (it should never happen).
 */
fun recommendedText(key: String): String = when (key) {
    "settings.recommended.title" -> L.settings.recommended.title
    "settings.recommended.skill.superpowers" -> L.settings.recommended.skill.superpowers
    "settings.recommended.skill.superpowersHint" -> L.settings.recommended.skill.superpowersHint
    "settings.recommended.skill.agentSkills" -> L.settings.recommended.skill.agentSkills
    "settings.recommended.skill.agentSkillsHint" -> L.settings.recommended.skill.agentSkillsHint
    "settings.recommended.skill.anthropicSkills" -> L.settings.recommended.skill.anthropicSkills
    "settings.recommended.skill.anthropicSkillsHint" -> L.settings.recommended.skill.anthropicSkillsHint
    "settings.recommended.skill.androidSkills" -> L.settings.recommended.skill.androidSkills
    "settings.recommended.skill.androidSkillsHint" -> L.settings.recommended.skill.androidSkillsHint
    "settings.recommended.skill.expoSkills" -> L.settings.recommended.skill.expoSkills
    "settings.recommended.skill.expoSkillsHint" -> L.settings.recommended.skill.expoSkillsHint
    "settings.recommended.skill.mattPocockSkills" -> L.settings.recommended.skill.mattPocockSkills
    "settings.recommended.skill.mattPocockSkillsHint" -> L.settings.recommended.skill.mattPocockSkillsHint
    "settings.recommended.skill.vercelSkills" -> L.settings.recommended.skill.vercelSkills
    "settings.recommended.skill.vercelSkillsHint" -> L.settings.recommended.skill.vercelSkillsHint
    "settings.recommended.skill.trailOfBitsSkills" -> L.settings.recommended.skill.trailOfBitsSkills
    "settings.recommended.skill.trailOfBitsSkillsHint" -> L.settings.recommended.skill.trailOfBitsSkillsHint
    "settings.recommended.skill.semgrepSkills" -> L.settings.recommended.skill.semgrepSkills
    "settings.recommended.skill.semgrepSkillsHint" -> L.settings.recommended.skill.semgrepSkillsHint
    "settings.recommended.mcp.context7" -> L.settings.recommended.mcp.context7
    "settings.recommended.mcp.context7Hint" -> L.settings.recommended.mcp.context7Hint
    "settings.recommended.mcp.deepwiki" -> L.settings.recommended.mcp.deepwiki
    "settings.recommended.mcp.deepwikiHint" -> L.settings.recommended.mcp.deepwikiHint
    "settings.recommended.mcp.memory" -> L.settings.recommended.mcp.memory
    "settings.recommended.mcp.memoryHint" -> L.settings.recommended.mcp.memoryHint
    "settings.recommended.mcp.sequentialThinking" -> L.settings.recommended.mcp.sequentialThinking
    "settings.recommended.mcp.sequentialThinkingHint" -> L.settings.recommended.mcp.sequentialThinkingHint
    "settings.recommended.mcp.repomix" -> L.settings.recommended.mcp.repomix
    "settings.recommended.mcp.repomixHint" -> L.settings.recommended.mcp.repomixHint
    "settings.recommended.mcp.github" -> L.settings.recommended.mcp.github
    "settings.recommended.mcp.githubHint" -> L.settings.recommended.mcp.githubHint
    "settings.recommended.mcp.sentry" -> L.settings.recommended.mcp.sentry
    "settings.recommended.mcp.sentryHint" -> L.settings.recommended.mcp.sentryHint
    "settings.recommended.mcp.tavily" -> L.settings.recommended.mcp.tavily
    "settings.recommended.mcp.tavilyHint" -> L.settings.recommended.mcp.tavilyHint
    "settings.recommended.mcp.firecrawl" -> L.settings.recommended.mcp.firecrawl
    "settings.recommended.mcp.firecrawlHint" -> L.settings.recommended.mcp.firecrawlHint
    "settings.recommended.mcp.exa" -> L.settings.recommended.mcp.exa
    "settings.recommended.mcp.exaHint" -> L.settings.recommended.mcp.exaHint
    "settings.recommended.mcp.braveSearch" -> L.settings.recommended.mcp.braveSearch
    "settings.recommended.mcp.braveSearchHint" -> L.settings.recommended.mcp.braveSearchHint
    else -> key
}
