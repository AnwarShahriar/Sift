package io.github.anwarshahriar.sift.engine.bundle

import java.io.File
import kotlin.system.exitProcess

private val USAGE = """usage: scripts/validate <bundle-dir | file>...
  A bundle dir (e.g. .sift/482 or fixtures/pr-482) is checked as a whole.
  pr-list.json, the PR list, is checked on its own.
  A decisions.json given on its own is still cross-checked against the review.json beside it.
  Known files: ${BundleFile.entries.joinToString { it.fileName }}"""

/** Entry point for scripts/validate. Exit 0: all valid. 1: problems found. 2: bad usage. */
fun main(args: Array<String>) {
    if (args.isEmpty() || args.any { it == "-h" || it == "--help" }) {
        System.err.println(USAGE)
        exitProcess(2)
    }
    val validator = BundleValidator()
    var failed = false
    for (arg in args) {
        val target = File(arg)
        val (dir, reported) = when {
            target.isDirectory -> target to BundleFile.entries.filter { File(target, it.fileName).isFile }
            target.isFile -> target.absoluteFile.parentFile to listOfNotNull(BundleFile.forFileName(target.name))
            else -> null to emptyList()
        }
        if (dir == null || reported.isEmpty()) {
            System.err.println("$arg: no bundle files found (known: ${BundleFile.entries.joinToString { it.fileName }})")
            failed = true
            continue
        }
        // decisions.json is only meaningful next to its review.json, so read that too even if not reported.
        val context = if (BundleFile.DECISIONS in reported) listOf(BundleFile.REVIEW) else emptyList()
        val files = (reported + context).distinct()
            .mapNotNull { file -> File(dir, file.fileName).takeIf { it.isFile }?.let { file to it.readText() } }
            .toMap()
        val report = validator.validateBundle(files)
        for (file in reported) {
            val shown = if (target.isDirectory) File(target, file.fileName).path else target.path
            val problems = report.problems.getValue(file)
            if (problems.isEmpty()) {
                println("ok    $shown")
            } else {
                failed = true
                println("FAIL  $shown")
                problems.forEach { println("      $it") }
            }
        }
        report.notes.forEach { println("note  $it") }
    }
    exitProcess(if (failed) 1 else 0)
}
