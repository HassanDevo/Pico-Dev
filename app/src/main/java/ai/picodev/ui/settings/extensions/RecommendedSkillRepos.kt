package ai.picodev.ui.settings.extensions

import ai.picodev.ui.settings.RecommendedSkillRepo

val MORE_SKILL_REPOS = listOf(
    RecommendedSkillRepo("callstackSkills", "callstackincubator/agent-skills", "settings.recommended.skill.callstackSkills", "settings.recommended.skill.callstackSkillsHint"),
    RecommendedSkillRepo("softwareMansionSkills", "software-mansion-labs/skills", "settings.recommended.skill.softwareMansionSkills", "settings.recommended.skill.softwareMansionSkillsHint"),
    RecommendedSkillRepo("androidDeviceSkills", "GuillemRoca/agent-skills-android", "settings.recommended.skill.androidDeviceSkills", "settings.recommended.skill.androidDeviceSkillsHint"),
    RecommendedSkillRepo("reactNativeSkills", "zakariaf/ReactNative-Skills", "settings.recommended.skill.reactNativeSkills", "settings.recommended.skill.reactNativeSkillsHint"),
    RecommendedSkillRepo("gameDevSkills", "gamedev-skills/awesome-gamedev-agent-skills", "settings.recommended.skill.gameDevSkills", "settings.recommended.skill.gameDevSkillsHint")
)
