package com.victorious.comms

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Character Card V2 and V3 (and the older flat V1 card) read as plain persona data. V3 cards are read for the same
 * style and example fields as V2; anything V3 adds (assets, lorebook, extensions) is left out.
 * Only style and example fields are kept. Instructions, extensions, links and anything that looks like a tool,
 * grant, send rule or provider setting are left out. Pure Kotlin; nothing is saved here.
 */
object CharacterCard {
    data class Preview(
        val name: String,
        val personaText: String,
        val keptFields: List<String>,
        val ignoredFields: List<String>,
        val linksRemoved: Int,
    )

    private val kept = listOf("name", "description", "personality", "scenario", "first_mes", "mes_example")
    private val url = Regex("(?i)\\b(?:https?://|www\\.)\\S+")
    private const val NL = "\n"

    /** Returns a preview when [raw] is a character card, or null when it is some other JSON or not JSON. */
    fun preview(raw: String): Preview? {
        val root = runCatching { Json.parseToJsonElement(raw.trim()) as? JsonObject }.getOrNull() ?: return null
        val spec = str(root, "spec").orEmpty()
        val data = root["data"] as? JsonObject
        val card: JsonObject
        val prefix: String
        if ((spec == "chara_card_v2" || spec == "chara_card_v3") && data != null) {
            card = data
            prefix = "data."
        } else if (spec.isBlank() && data == null && (root.containsKey("personality") || root.containsKey("mes_example")) && root.containsKey("name")) {
            card = root
            prefix = ""
        } else {
            return null
        }
        val keptFields = ArrayList<String>()
        val ignored = ArrayList<String>()
        var links = 0
        val out = StringBuilder()
        val name = clean(str(card, "name").orEmpty()).first.take(80)
        for (key in kept) {
            val text = str(card, key) ?: continue
            if (text.isBlank()) continue
            val (c, n) = clean(text)
            links += n
            if (c.isBlank()) continue
            keptFields += prefix + key
            if (key == "name") continue
            out.append(key.replace('_', ' ')).append(":").append(NL).append(c.trim()).append(NL).append(NL)
        }
        for (k in card.keys) if (k !in kept) ignored += prefix + k
        if (prefix.isNotEmpty()) {
            for (k in root.keys) if (k != "data" && k != "spec" && k != "spec_version") ignored += k
        }
        val header = if (name.isBlank()) "Character card" else "Character card: " + name
        val body = (header + NL + NL + out.toString()).trim() + NL
        return Preview(name, body, keptFields, ignored.sorted(), links)
    }

    private fun str(o: JsonObject, key: String): String? {
        val p = o[key] as? JsonPrimitive ?: return null
        if (!p.isString) return null
        return p.contentOrNull
    }

    private fun clean(text: String): Pair<String, Int> {
        var n = 0
        val c = url.replace(text) { n++; "[link removed]" }
        return c to n
    }
}
