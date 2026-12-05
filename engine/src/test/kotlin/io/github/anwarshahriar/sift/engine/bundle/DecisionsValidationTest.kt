package io.github.anwarshahriar.sift.engine.bundle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class DecisionsValidationTest {
    private val validator = BundleValidator()

    private fun report(review: JsonDoc.() -> Unit = {}, decisions: JsonDoc.() -> Unit = {}): BundleReport =
        validator.validateBundle(
            mapOf(
                BundleFile.REVIEW to JsonDoc.resource("review-valid.json").apply(review).toString(),
                BundleFile.DECISIONS to JsonDoc.resource("decisions-valid.json").apply(decisions).toString(),
            ),
        )

    private fun problems(review: JsonDoc.() -> Unit = {}, decisions: JsonDoc.() -> Unit): List<Problem> =
        report(review, decisions).problems.getValue(BundleFile.DECISIONS)

    private fun assertProblem(path: String, contains: String, review: JsonDoc.() -> Unit = {}, decisions: JsonDoc.() -> Unit) {
        val found = problems(review, decisions)
        if (found.none { it.path == path && it.message.contains(contains) }) {
            fail("expected a problem at $path containing \"$contains\", got:\n${found.joinToString("\n")}")
        }
    }

    private fun assertInvalid(edit: JsonDoc.() -> Unit) = assertTrue(problems(decisions = edit).isNotEmpty(), "expected the schema to reject it")

    private fun JsonDoc.copySignOffTo(card: Int) = set("/round/cards/$card/signOff", get("/round/cards/0/signOff"))

    @Test
    fun `sample bundle is valid`() {
        val r = report()
        assertEquals(mapOf(BundleFile.REVIEW to emptyList(), BundleFile.DECISIONS to emptyList()), r.problems)
        assertEquals(emptyList(), r.notes)
    }

    @Test
    fun `fresh file with no round is valid`() {
        assertEquals(emptyList(), problems { set("/round", null) })
    }

    @Test
    fun `alone, only the file's own rules run, with a note`() {
        val r = validator.validateBundle(mapOf(BundleFile.DECISIONS to JsonDoc.resource("decisions-valid.json").toString()))
        assertEquals(emptyList(), r.problems.getValue(BundleFile.DECISIONS))
        assertTrue(r.notes.single().contains("no review.json"))
    }

    @Test
    fun `an unsound review json skips cross-checks`() {
        val r = report(review = { set("/cards/1/passId", "nope") })
        assertTrue(r.problems.getValue(BundleFile.REVIEW).isNotEmpty())
        assertEquals(emptyList(), r.problems.getValue(BundleFile.DECISIONS))
        assertTrue(r.notes.single().contains("review.json has problems"))
    }

    // Schema rules

    @Test fun `shared definitions resolve from the review schema`() = assertInvalid { set("/round/reviewSha", "abc") }

    @Test fun `dig-in has no sign-off`() = assertInvalid { copySignOffTo(1) }

    @Test fun `not-yet needs a reply`() = assertInvalid { set("/round/followUps/1/reply", null) }

    @Test fun `closed follow-up has a close time`() = assertInvalid { set("/tracked/0/closedAt", null) }

    @Test fun `PR-wide follow-up has no lines`() = assertInvalid { set("/tracked/1/startLine", 3) }

    // The file's own rules

    @Test
    fun `duplicate card decisions`() = assertProblem("/round/cards/1/cardId", "duplicate") {
        set("/round/cards/1/cardId", "ci-cd-gradle")
    }

    @Test
    fun `mentions appear in the text`() = assertProblem("/round/comments/0/mentions/0", "not in the comment text") {
        set("/round/comments/0/text", "No mention here, design-lead.")
    }

    @Test
    fun `an email is not a mention`() = assertProblem("/round/comments/0/mentions/0", "not in the comment text") {
        set("/round/comments/0/text", "Mail me@design-lead.example")
    }

    @Test
    fun `resolution refers to a tracked follow-up`() = assertProblem("/round/followUps/0/followUpId", "no tracked") {
        set("/round/followUps/0/followUpId", "fu-9")
    }

    @Test
    fun `synced needs a submit`() = assertProblem("/round/synced", "without a submit") {
        set("/round/submit", null)
    }

    @Test
    fun `synced comments are tracked`() = assertProblem("/round/comments/0", "not tracked") {
        remove("/tracked/2")
    }

    @Test
    fun `synced sorted closes the follow-up`() = assertProblem("/round/followUps/0", "still open") {
        merge("/tracked/0", "status" to "open", "closedAt" to null)
    }

    // Against review.json

    @Test
    fun `same PR`() = assertProblem("/meta/pr", "review.json is") {
        set("/meta/pr/number", 13)
    }

    @Test
    fun `round is for this review`() = assertProblem("/round/reviewSha", "start a new round") {
        set("/round/reviewSha", "3333333333333333333333333333333333333333")
    }

    @Test
    fun `decision on an unknown card`() = assertProblem("/round/cards/2/cardId", "no card") {
        set("/round/cards/2/cardId", "gone")
    }

    @Test
    fun `fine on a hard gate needs a sign-off`() = assertProblem("/round/cards/0/signOff", "named sign-off") {
        set("/round/cards/0/signOff", null)
    }

    @Test
    fun `only hard gates are signed off`() = assertProblem("/round/cards/2/signOff", "only hard-gate") {
        copySignOffTo(2)
    }

    @Test
    fun `fine on a 7+ card needs the code opened`() = assertProblem("/round/cards/1/codeOpened", "code opened") {
        merge("/round/cards/1", "verdict" to "fine", "codeOpened" to false)
    }

    @Test
    fun `comment sits inside the card's evidence`() = assertProblem("/round/comments/0", "not inside") {
        merge("/round/comments/0", "startLine" to 14, "endLine" to 14)
    }

    @Test
    fun `resolution refers to a follow-up in the review`() =
        assertProblem("/round/followUps/0/followUpId", "no follow-up \"c-promo-card\" in review.json") {
            set("/round/followUps/0/followUpId", "c-promo-card")
        }

    @Test
    fun `review follow-ups are tracked`() = assertProblem("/tracked", "not tracked") {
        remove("/tracked/1")
        remove("/round/followUps/1")
    }

    @Test
    fun `tracked thread matches the review`() = assertProblem("/tracked/1/thread/id", "thread differs") {
        set("/tracked/1/thread/id", "PRRT_other")
    }

    @Test
    fun `no approve on a red build`() = assertProblem("/round/submit/choice", "pending-build") {
        set("/round/submit/choice", "approve")
    }

    @Test
    fun `approve needs every card decided and gates signed off`() {
        val greenBuild: JsonDoc.() -> Unit = {
            merge("/status/build", "state" to "passing", "failure" to null)
            set("/status/review", "ready")
            removeWhere("/passes") { it.str("state") == "awaiting-build" }
        }
        val approve: JsonDoc.() -> Unit = { set("/round/submit/choice", "approve") }
        assertEquals(emptyList(), problems(greenBuild, approve))
        assertProblem("/round/submit/choice", "undecided cards: naming-spot-check", greenBuild) {
            approve()
            remove("/round/cards/2")
        }
        assertProblem("/round/submit/choice", "hard gate \"ci-cd-gradle\"", greenBuild) {
            approve()
            merge("/round/cards/0", "verdict" to "dig-in", "signOff" to null)
        }
    }
}
