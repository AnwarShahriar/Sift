package io.github.anwarshahriar.sift.engine.bundle

import io.github.optimumcode.json.schema.FormatBehavior
import io.github.optimumcode.json.schema.JsonSchema
import io.github.optimumcode.json.schema.JsonSchemaLoader
import io.github.optimumcode.json.schema.SchemaOption
import io.github.optimumcode.json.schema.SchemaType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** One thing wrong with a bundle file, located by a JSON Pointer such as `/cards/2/passId` ("" is the whole document). */
data class Problem(val path: String, val message: String) {
    override fun toString() = "${path.ifEmpty { "(document)" }}: $message"
}

/** The files Sift validates, each with its schema: a review bundle's (`.sift/<pr>/`) two, and the PR list. */
enum class BundleFile(val fileName: String, val schemaName: String) {
    REVIEW("review.json", "review.schema.json"),
    DECISIONS("decisions.json", "decisions.schema.json"),
    PR_LIST("pr-list.json", "pr-list.schema.json"),
    ;

    companion object {
        fun forFileName(name: String): BundleFile? = entries.firstOrNull { it.fileName == name }
    }
}

/** Problems per file, plus notes on checks that couldn't run (e.g. no review.json to cross-check against). */
data class BundleReport(val problems: Map<BundleFile, List<Problem>>, val notes: List<String>)

/**
 * Checks bundle files: first against their JSON Schema, then, if the shape is right, against the rules
 * a schema can't express. decisions.json is also checked against the review.json beside it.
 */
class BundleValidator {
    // Every schema is registered up front, so cross-schema $refs resolve locally; the loader never fetches.
    private val schemas: Map<BundleFile, JsonSchema> = run {
        val sources = BundleFile.entries.associateWith { readSchema(it.schemaName) }
        val loader = JsonSchemaLoader.create()
            .withSchemaOption(SchemaOption.FORMAT_BEHAVIOR_OPTION, FormatBehavior.ANNOTATION_AND_ASSERTION)
        sources.values.forEach { loader.register(it, SchemaType.DRAFT_2020_12) }
        sources.mapValues { (_, source) -> loader.fromDefinition(source, SchemaType.DRAFT_2020_12) }
    }

    /** Validates one file on its own: schema and the file's own rules, no cross-file rules. */
    fun validate(file: BundleFile, json: String): List<Problem> =
        validateBundle(mapOf(file to json)).problems.getValue(file)

    /** Validates the files of one bundle; pass only those present. decisions.json is cross-checked against a sound review.json. */
    fun validateBundle(files: Map<BundleFile, String>): BundleReport {
        val problems = mutableMapOf<BundleFile, List<Problem>>()
        val notes = mutableListOf<String>()

        var soundReview: JsonElement? = null
        files[BundleFile.REVIEW]?.let { json ->
            val shaped = checkShape(BundleFile.REVIEW, json)
            val found = shaped.validRoot?.let { ReviewRules(it).check() } ?: shaped.problems
            problems[BundleFile.REVIEW] = found
            if (found.isEmpty()) soundReview = shaped.validRoot
        }

        files[BundleFile.DECISIONS]?.let { json ->
            val shaped = checkShape(BundleFile.DECISIONS, json)
            problems[BundleFile.DECISIONS] = shaped.validRoot?.let { DecisionsRules(it, soundReview).check() } ?: shaped.problems
            if (shaped.validRoot != null && soundReview == null) {
                notes += if (BundleFile.REVIEW in files) {
                    "decisions.json not cross-checked: review.json has problems"
                } else {
                    "decisions.json not cross-checked: no review.json beside it"
                }
            }
        }

        files[BundleFile.PR_LIST]?.let { json ->
            val shaped = checkShape(BundleFile.PR_LIST, json)
            problems[BundleFile.PR_LIST] = shaped.validRoot?.let { PrListRules(it).check() } ?: shaped.problems
        }
        return BundleReport(problems, notes)
    }

    private class Shaped(val problems: List<Problem>, val validRoot: JsonElement?)

    private fun checkShape(file: BundleFile, json: String): Shaped {
        val root = try {
            Json.parseToJsonElement(json)
        } catch (e: SerializationException) {
            // The message ends with the whole input; keep only the first line.
            return Shaped(listOf(Problem("", "not valid JSON: ${e.message?.lineSequence()?.first()}")), null)
        }
        val problems = mutableListOf<Problem>()
        schemas.getValue(file).validate(root) { error -> problems += Problem(error.objectPath.toString(), error.message) }
        val distinct = problems.distinct()
        return Shaped(distinct, root.takeIf { distinct.isEmpty() })
    }

    private fun readSchema(name: String): String =
        checkNotNull(javaClass.getResource("/$name")) { "schema $name missing from the classpath" }.readText()
}
