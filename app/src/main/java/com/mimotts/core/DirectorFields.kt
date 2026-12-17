package com.mimotts.core

data class DirectorFields(
    val character: String = "",
    val scene: String = "",
    val direction: String = ""
) {
    fun isAnyBlank(): Boolean = character.isBlank() || scene.isBlank() || direction.isBlank()

    fun buildInstruction(): String {
        if (character.isBlank() && scene.isBlank() && direction.isBlank()) return ""
        val parts = mutableListOf<String>()
        if (character.isNotBlank()) parts.add("【角色】$character")
        if (scene.isNotBlank()) parts.add("【场景】$scene")
        if (direction.isNotBlank()) parts.add("【指导】$direction")
        return parts.joinToString("\n\n")
    }
}

object DirectorFieldsParser {

    fun parse(raw: String): DirectorFields? {
        if (!raw.contains("【角色】") && !raw.contains("【场景】") && !raw.contains("【指导】")) {
            return null
        }
        val character = extractField(raw, "【角色】")
        val scene = extractField(raw, "【场景】")
        val direction = extractField(raw, "【指导】")
        return DirectorFields(character, scene, direction)
    }

    private fun extractField(raw: String, tag: String): String {
        val start = raw.indexOf(tag)
        if (start == -1) return ""
        val valueStart = start + tag.length
        val nextTag = listOf("【角色】", "【场景】", "【指导】")
            .map { raw.indexOf(it, valueStart) }
            .filter { it != -1 }
            .minOrNull()
        return raw.substring(valueStart, nextTag ?: raw.length).trim()
    }
}
