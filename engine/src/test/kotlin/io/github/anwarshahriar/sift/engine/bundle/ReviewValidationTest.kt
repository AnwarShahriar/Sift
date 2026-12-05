package io.github.anwarshahriar.sift.engine.bundle

import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class ReviewValidationTest {
    private val validator = BundleValidator()

    private fun problems(edit: JsonDoc.() -> Unit = {}): List<Problem> =
        validator.validate(BundleFile.REVIEW, JsonDoc.resource("review-valid.json").apply(edit).toString())

    private fun assertProblem(path: String, contains: String, edit: JsonDoc.() -> Unit) {
        val found = problems(edit)
        if (found.none { it.path == path && it.message.contains(contains) }) {
            fail("expected a problem at $path containing \"$contains\", got:\n${found.joinToString("\n")}")
        }
    }

    private fun assertInvalid(edit: JsonDoc.() -> Unit) = assertTrue(problems(edit).isNotEmpty(), "expected the schema to reject it")

    private val greenBuild: JsonDoc.() -> Unit = {
        merge("/status/build", "state" to "passing", "failure" to null)
        set("/status/review", "ready")
    }

    @Test
    fun `sample bundle is valid`() {
        assertEquals(emptyList(), problems())
    }

    @Test
    fun `first review with no follow-ups and a passing build is valid`() {
        val found = problems {
            set("/delta", null)
            set("/followUps", JsonArray(emptyList()))
            greenBuild()
            removeWhere("/passes") { it.str("state") == "awaiting-build" }
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun `malformed JSON is reported, not thrown`() {
        val found = validator.validate(BundleFile.REVIEW, "{ not json")
        assertEquals("", found.single().path)
    }

    // Schema rules

    @Test fun `unknown fields are rejected`() = assertInvalid { set("/extra", 1) }

    @Test fun `score must be 1 to 10`() = assertInvalid { set("/passes/1/score", 11) }

    @Test fun `failing build needs a failure summary`() = assertInvalid { set("/status/build/failure", null) }

    @Test fun `review cannot be ready while the build is red`() = assertInvalid { set("/status/review", "ready") }

    @Test fun `ai card needs evidence`() = assertInvalid { removeWhere("/cards/1/evidence") { true } }

    @Test fun `cards scored 7 or more need the code opened`() = assertInvalid { set("/cards/1/needsCodeOpened", false) }

    @Test fun `hard gate card has no score`() = assertInvalid { set("/cards/0/score", 5) }

    @Test fun `skipped pass has no score`() = assertInvalid { set("/passes/5/score", 3) }

    @Test fun `a question cannot be addressed`() = assertInvalid { set("/followUps/1/verdict", "addressed") }

    @Test fun `a verdict other than open needs evidence`() = assertInvalid { removeWhere("/followUps/0/evidence") { true } }

    @Test fun `reason is one line`() = assertInvalid { set("/passes/0/reason", "two\nlines") }

    @Test fun `sha must be full length`() = assertInvalid { set("/meta/headSha", "2222") }

    @Test fun `dates are checked`() = assertInvalid { set("/meta/preparedAt", "yesterday") }

    // Cross-field rules

    @Test
    fun `duplicate ids`() = assertProblem("/cards/1/id", "duplicate") {
        set("/cards/1/id", "ci-cd-gradle")
    }

    @Test
    fun `card must reference a known pass`() = assertProblem("/cards/1/passId", "no pass") {
        set("/cards/1/passId", "nope")
    }

    @Test
    fun `card cannot belong to a collapsed pass`() = assertProblem("/cards/1/passId", "collapsed") {
        set("/cards/1/passId", "security")
    }

    @Test
    fun `shown pass needs a card`() = assertProblem("/passes/1", "no cards") {
        remove("/cards/1")
        set("/cards/1/order", 1)
    }

    @Test
    fun `card hard gate matches its pass`() = assertProblem("/cards/1/hardGate", "must match") {
        merge("/cards/1", "hardGate" to true, "score" to null)
    }

    @Test
    fun `one spot check at most`() = assertProblem("/passes/3/spotCheck", "at most one") {
        set("/passes/3/spotCheck", true)
    }

    @Test
    fun `no awaiting passes on a green build`() = assertProblem("/passes/4/state", "awaiting-build") {
        greenBuild()
    }

    @Test
    fun `orders have no gaps`() = assertProblem("/cards", "each used once") {
        set("/cards/2/order", 5)
    }

    @Test
    fun `hard gates come first`() = assertProblem("/cards/0/order", "hard gates first") {
        set("/cards/0/order", 1)
        set("/cards/1/order", 0)
    }

    @Test
    fun `higher score comes first`() = assertProblem("/cards/1/order", "highest score") {
        set("/cards/1/order", 2)
        set("/cards/2/order", 1)
    }

    @Test
    fun `line ranges run forward`() = assertProblem("/cards/1/evidence/0/endLine", "before startLine") {
        set("/cards/1/evidence/0/endLine", 9)
    }

    @Test
    fun `re-review evidence stays inside the delta`() = assertProblem("/cards/1/evidence/0/file", "filesChanged") {
        set("/cards/1/evidence/0/file", "app/src/main/kotlin/Other.kt")
    }

    @Test
    fun `authorReplied agrees with the replies`() = assertProblem("/followUps/1/signals/authorReplied", "must be false") {
        set("/followUps/1/signals/authorReplied", true)
    }

    @Test
    fun `reply evidence points at a real reply`() = assertProblem("/followUps/0/evidence/1/replyId", "no reply") {
        set("/followUps/0/evidence/1/replyId", "PRRC_missing")
    }

    @Test
    fun `follow-ups need a delta`() = assertProblem("/delta", "re-review") {
        set("/delta", null)
    }

    @Test
    fun `delta must move the head`() = assertProblem("/delta/previousSha", "same as meta.headSha") {
        set("/delta/previousSha", "2222222222222222222222222222222222222222")
    }
}
