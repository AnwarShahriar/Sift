package io.github.anwarshahriar.sift.engine.bundle

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json

/** The design fixtures in fixtures/ stay valid, and pr-list.json's own rules hold. */
class FixturesTest {
    private val validator = BundleValidator()
    private val root = File(checkNotNull(System.getProperty("sift.fixtures")) { "sift.fixtures not set" })

    private fun fixture(path: String) = File(root, path).readText()

    @Test
    fun `every bundle validates and cross-checks`() {
        val dirs = root.listFiles { f -> f.isDirectory }!!.sortedBy { it.name }
        assertEquals(listOf("pr-476", "pr-482"), dirs.map { it.name })
        for (dir in dirs) {
            val files = BundleFile.entries.mapNotNull { f -> File(dir, f.fileName).takeIf { it.isFile }?.let { f to it.readText() } }.toMap()
            val report = validator.validateBundle(files)
            assertEquals(files.keys.associateWith { emptyList<Problem>() }, report.problems, dir.name)
            assertEquals(emptyList(), report.notes, dir.name)
        }
    }

    private fun reviewProblems(edit: JsonDoc.() -> Unit): List<Problem> =
        validator.validate(BundleFile.REVIEW, JsonDoc(Json.parseToJsonElement(fixture("pr-482/review.json"))).apply(edit).toString())

    @Test
    fun `data flow sits only on a hard-gate card`() {
        val found = reviewProblems { set("/cards/2/dataFlow", get("/cards/1/dataFlow")) }
        assertTrue(found.any { it.path == "/cards/2/dataFlow" && it.message.contains("only hard-gate") }, found.joinToString("\n"))
    }

    @Test
    fun `data flow names at least one field`() =
        assertTrue(reviewProblems { set("/cards/1/dataFlow/fields", kotlinx.serialization.json.JsonArray(emptyList())) }.isNotEmpty())

    @Test
    fun `pr list validates`() = assertEquals(emptyList(), prListProblems {})

    // pr-list.json: schema

    private fun prListProblems(edit: JsonDoc.() -> Unit): List<Problem> =
        validator.validate(BundleFile.PR_LIST, JsonDoc(Json.parseToJsonElement(fixture("pr-list.json"))).apply(edit).toString())

    private fun assertInvalid(edit: JsonDoc.() -> Unit) = assertTrue(prListProblems(edit).isNotEmpty(), "expected the schema to reject it")

    private fun assertProblem(path: String, contains: String, edit: JsonDoc.() -> Unit) {
        val found = prListProblems(edit)
        if (found.none { it.path == path && it.message.contains(contains) }) {
            fail("expected a problem at $path containing \"$contains\", got:\n${found.joinToString("\n")}")
        }
    }

    @Test fun `each state carries only its own fields`() = assertInvalid { set("/prs/5/review/position", 1) }

    @Test fun `a state's fields are required`() = assertInvalid { remove("/prs/3/review/passesTotal") }

    @Test fun `unknown state`() = assertInvalid { set("/prs/5/review/state", "done") }

    @Test fun `no expected branch means check unknown`() = assertInvalid { set("/prs/0/facts/targetBranch/check", "matches") }

    @Test fun `viewer is a login`() = assertInvalid { set("/meta/viewer", "not a login") }

    // pr-list.json: its own rules

    @Test
    fun `a PR is listed once`() = assertProblem("/prs/1", "listed twice") { set("/prs/1/number", 482) }

    @Test
    fun `one PR prepares at a time`() = assertProblem("/prs/4/review/state", "one PR prepares at a time") {
        set("/prs/4/review", get("/prs/3/review"))
    }

    @Test
    fun `queue positions run from 1`() = assertProblem("/prs", "queue positions") { set("/prs/4/review/position", 2) }

    @Test
    fun `progress within total`() = assertProblem("/prs/3/review/passesDone", "more than passesTotal") {
        set("/prs/3/review/passesDone", 12)
    }

    @Test
    fun `cards needing you are among the cards`() = assertProblem("/prs/0/review/needYou", "more than cards") {
        set("/prs/0/review/needYou", 5)
    }

    @Test
    fun `open hard gates are among undecided or red cards`() = assertProblem("/prs/2/review/openHardGates", "more open hard gates") {
        set("/prs/2/review/openHardGates", 5)
    }

    @Test
    fun `author replied needs a reply`() = assertProblem("/prs/1/review/followUps/replied", "at least one reply") {
        set("/prs/1/review/followUps/replied", 0)
    }

    @Test
    fun `untouched follow-ups have no reply or change`() = assertProblem("/prs/1/review/followUps/untouched", "can't also have") {
        set("/prs/1/review/followUps/untouched", 2)
    }
}
