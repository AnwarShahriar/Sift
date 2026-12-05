package io.github.anwarshahriar.sift.engine.bundle

import kotlinx.serialization.json.JsonElement

/**
 * Rules for decisions.json that JSON Schema can't express. Runs only on a document that already matches
 * the schema. With [review] (a review.json that passed its own checks) it also checks the decisions
 * against it; without one, only the file's own rules run.
 */
internal class DecisionsRules(private val root: JsonElement, private val review: JsonElement?) {
    private val problems = mutableListOf<Problem>()

    private val round = root["round"].orNull()
    private val tracked = root["tracked"].items
    private val trackedById = tracked.associateBy { it.str("id")!! }

    fun check(): List<Problem> {
        trackedRules()
        if (round != null) roundRules(round)
        if (review != null) {
            againstReviewMeta(review)
            if (round != null && sameReview(round, review)) roundAgainstReview(round, review)
        }
        return problems
    }

    private fun problem(path: String, message: String) {
        problems += Problem(path, message)
    }

    private fun trackedRules() {
        uniqueIds("/tracked", tracked, "id")
        tracked.forEachIndexed { i, t -> if (!t["file"].isNull) lineRange("/tracked/$i", t) }
    }

    private fun roundRules(round: JsonElement) {
        val cards = round["cards"].items
        val comments = round["comments"].items
        val followUps = round["followUps"].items
        uniqueIds("/round/cards", cards, "cardId")
        uniqueIds("/round/comments", comments, "id")
        uniqueIds("/round/followUps", followUps, "followUpId")

        comments.forEachIndexed { i, c ->
            lineRange("/round/comments/$i", c)
            val text = c.str("text")!!
            c["mentions"].strings.forEachIndexed { j, mention ->
                // @handle standing on its own: not inside an email address or a longer handle.
                val handle = "@$mention"
                if (!Regex("(^|[^\\w@/-])${Regex.escape(handle)}(?![\\w/-])").containsMatchIn(text)) {
                    problem("/round/comments/$i/mentions/$j", "$handle is not in the comment text")
                }
            }
        }

        followUps.forEachIndexed { i, f ->
            if (f.str("followUpId") !in trackedById) {
                problem("/round/followUps/$i/followUpId", "no tracked follow-up \"${f.str("followUpId")}\"")
            }
        }

        val synced = !round["synced"].isNull
        if (synced && round["submit"].isNull) problem("/round/synced", "synced without a submit choice")
        if (synced) {
            // Sync turns every comment into a tracked follow-up and closes the ones marked sorted.
            comments.forEachIndexed { i, c ->
                if (c.str("id") !in trackedById) problem("/round/comments/$i", "synced, but comment \"${c.str("id")}\" is not tracked")
            }
            followUps.forEachIndexed { i, f ->
                val t = trackedById[f.str("followUpId")]
                if (f.str("resolution") == "sorted" && t != null && t.str("status") != "closed") {
                    problem("/round/followUps/$i", "synced as sorted, but tracked follow-up \"${f.str("followUpId")}\" is still open")
                }
            }
        }
    }

    private fun againstReviewMeta(review: JsonElement) {
        val mine = root["meta"]["pr"]
        val theirs = review["meta"]["pr"]
        if (mine["number"].int != theirs["number"].int || mine.str("repo") != theirs.str("repo")) {
            problem("/meta/pr", "is ${mine.str("repo")}#${mine["number"].int}, review.json is ${theirs.str("repo")}#${theirs["number"].int}")
        }
        // Every follow-up Sift reports on must be one the reviewer is tracking.
        review["followUps"].items.forEach { fu ->
            val id = fu.str("id")!!
            val t = trackedById[id]
            if (t == null) {
                problem("/tracked", "review.json has follow-up \"$id\" that is not tracked")
            } else if (t["thread"].str("id") != fu["comment"]["thread"].str("id")) {
                problem("/tracked/${tracked.indexOf(t)}/thread/id", "thread differs from review.json follow-up \"$id\"")
            }
        }
    }

    private fun sameReview(round: JsonElement, review: JsonElement): Boolean {
        val head = review["meta"].str("headSha")
        if (round.str("reviewSha") == head) return true
        problem("/round/reviewSha", "decisions are for ${round.str("reviewSha")}, review.json is for $head; start a new round")
        return false
    }

    private fun roundAgainstReview(round: JsonElement, review: JsonElement) {
        val cardsById = review["cards"].items.associateBy { it.str("id")!! }
        val decided = round["cards"].items.associateBy { it.str("cardId")!! }

        round["cards"].items.forEachIndexed { i, d ->
            val at = "/round/cards/$i"
            val card = cardsById[d.str("cardId")]
            if (card == null) {
                problem("$at/cardId", "no card \"${d.str("cardId")}\" in review.json")
                return@forEachIndexed
            }
            val fine = d.str("verdict") == "fine"
            val hardGate = card["hardGate"].bool
            val signedOff = !d["signOff"].isNull
            when {
                fine && hardGate && !signedOff -> problem("$at/signOff", "fine on a hard gate needs a named sign-off")
                signedOff && !hardGate -> problem("$at/signOff", "only hard-gate cards are signed off")
            }
            if (fine && card["needsCodeOpened"].bool && !d["codeOpened"].bool) {
                problem("$at/codeOpened", "card \"${card.str("id")}\" needs the code opened before fine counts")
            }
        }

        round["comments"].items.forEachIndexed { i, c ->
            val at = "/round/comments/$i"
            val card = cardsById[c.str("cardId")]
            if (card == null) {
                problem("$at/cardId", "no card \"${c.str("cardId")}\" in review.json")
            } else if (card["evidence"].items.none { ev -> inside(c, ev) }) {
                problem(
                    at,
                    "anchor ${c.str("file")}:${c["startLine"].int}-${c["endLine"].int} (${c.str("side")}) " +
                        "is not inside card \"${card.str("id")}\" evidence",
                )
            }
        }

        val reviewFollowUps = review["followUps"].items.map { it.str("id") }.toSet()
        round["followUps"].items.forEachIndexed { i, f ->
            if (f.str("followUpId") !in reviewFollowUps) {
                problem("/round/followUps/$i/followUpId", "no follow-up \"${f.str("followUpId")}\" in review.json")
            }
        }

        val submit = round["submit"].orNull() ?: return
        if (submit.str("choice") == "approve") {
            if (review["status"].str("review") != "ready") {
                problem("/round/submit/choice", "can't approve while the review is ${review["status"].str("review")}")
            }
            val undecided = cardsById.keys - decided.keys
            if (undecided.isNotEmpty()) problem("/round/submit/choice", "can't approve with undecided cards: ${undecided.joinToString()}")
            cardsById.values.filter { it["hardGate"].bool }.forEach { gate ->
                val d = decided[gate.str("id")]
                if (d != null && (d.str("verdict") != "fine" || d["signOff"].isNull)) {
                    problem("/round/submit/choice", "can't approve: hard gate \"${gate.str("id")}\" is not signed off")
                }
            }
        }
    }

    private fun inside(comment: JsonElement, evidence: JsonElement) =
        comment.str("file") == evidence.str("file") &&
            comment.str("side") == evidence.str("side") &&
            comment["startLine"].int >= evidence["startLine"].int &&
            comment["endLine"].int <= evidence["endLine"].int

    private fun uniqueIds(at: String, items: List<JsonElement>, field: String) {
        val seen = mutableSetOf<String>()
        items.forEachIndexed { i, item ->
            val id = item.str(field)!!
            if (!seen.add(id)) problem("$at/$i/$field", "duplicate \"$id\"")
        }
    }

    private fun lineRange(at: String, node: JsonElement) {
        if (node["endLine"].int < node["startLine"].int) problem("$at/endLine", "endLine is before startLine")
    }
}
