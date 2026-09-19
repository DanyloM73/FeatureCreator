package com.danylom73

import com.danylom73.analysis.FeatureScanner
import com.danylom73.analysis.StructureReport
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    try {
        val options = parseArguments(args)
        val analysis = FeatureScanner().analyze(options.project, options.features, options.feature)
        println(StructureReport.render(analysis))
    } catch (error: IllegalArgumentException) {
        System.err.println("Error: ${error.message}")
        System.err.println(USAGE)
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("Failed to read project: ${error.message}")
        exitProcess(1)
    }
}

private data class CliOptions(val project: Path, val features: Path, val feature: String)

private const val USAGE = "Usage: analyze --project <project-path> --features <features-path> --feature <reference-feature-name>"

private fun parseArguments(args: Array<String>): CliOptions {
    if (args.firstOrNull() != "analyze") {
        throw IllegalArgumentException("expected 'analyze' as the command")
    }

    val values = mutableMapOf<String, String>()
    var index = 1
    while (index < args.size) {
        val option = args[index]
        if (option !in setOf("--project", "--features", "--feature")) {
            throw IllegalArgumentException("unknown argument: $option")
        }
        if (option in values || index + 1 >= args.size || args[index + 1].startsWith("--")) {
            throw IllegalArgumentException("option $option requires a value")
        }
        values[option] = args[index + 1]
        index += 2
    }

    return try {
        CliOptions(
            project = Path.of(values["--project"] ?: throw IllegalArgumentException("missing --project")),
            features = Path.of(values["--features"] ?: throw IllegalArgumentException("missing --features")),
            feature = values["--feature"] ?: throw IllegalArgumentException("missing --feature"),
        )
    } catch (error: InvalidPathException) {
        throw IllegalArgumentException("invalid path: ${error.input}", error)
    }
}
