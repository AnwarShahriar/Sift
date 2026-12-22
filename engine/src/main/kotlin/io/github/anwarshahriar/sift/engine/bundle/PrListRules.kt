package io.github.anwarshahriar.sift.engine.bundle

import kotlinx.serialization.json.JsonElement

/** Rules for pr-list.json that JSON Schema can't express. Runs only on a document that already matches the schema. */
internal class PrListRules(private val root: JsonElement) {
    private val problems = mutableListOf<Problem>()
    private val prs = root["prs"].items

    fun check(): List<Problem> {
        uniquePrs()
        queue()
        prs.forEachIndexed { i, pr -> reviewRules("/prs/$i/review", pr["review"]) }
        return problems
    }

    private fun problem(path: String, message: String) {
        problems += Problem(path, message)
    }

    private fun uniquePrs() {
        val seen = mutableSetOf<String>()
        prs.forEachIndexed { i, pr ->
            val key = "${pr.str("repo")}#${pr["number"].int}"
            if (!seen.add(key)) problem("/prs/$i", "$key is listed twice")
        }
    }

    // One job at a time: at most one preparing, and queued positions run 1..n.
    private fun queue() {
        val preparing = prs.withIndex().filter { (_, pr) -> pr["review"].str("state") == "preparing" }
        if (preparing.size > 1) problem("/prs/${preparing[1].index}/review/state", "only one PR prepares at a time")
        val positions = prs.map { it["review"] }.filter { it.str("state") == "queued" }.map { it["position"].int }
        if (positions.sorted() != (1..positions.size).toList()) {
            problem("/prs", "queue positions must be 1..${positions.size}, each used once; got ${positions.sorted()}")
        }
    }

    private fun reviewRules(at: String, review: JsonElement) {
        when (review.str("state")) {
            "preparing", "failed" -> if (review["passesDone"].int > review["passesTotal"].int) {
                problem("$at/passesDone", "more than passesTotal")
            }
            "ready" -> if (review["needYou"].int > review["cards"].int) problem("$at/needYou", "more than cards")
            "in-review" -> {
                val progress = review["progress"].strings
                if (review["openHardGates"].int > progress.count { it != "fine" }) {
                    problem("$at/openHardGates", "more open hard gates than cards not marked fine")
                }
            }
            "author-replied" -> {
                val f = review["followUps"]
                val open = f["open"].int
                listOf("replied", "linesTouched", "untouched").forEach { key ->
                    if (f[key].int > open) problem("$at/followUps/$key", "more than open")
                }
                if (f["replied"].int == 0) problem("$at/followUps/replied", "author-replied needs at least one reply")
                if (f["untouched"].int + maxOf(f["replied"].int, f["linesTouched"].int) > open) {
                    problem("$at/followUps/untouched", "untouched ones can't also have a reply or a change")
                }
            }
        }
    }
}
