package com.danylom73.cli

import com.danylom73.analysis.FeaturePatternBuilder
import com.danylom73.discovery.FeatureScanner
import com.danylom73.generation.FeaturePreviewBuilder
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    try {
        val options = parseArguments(args)
        val analysis = FeatureScanner().analyze(options.project, options.features, options.feature)
        println(StructureReport.render(analysis))
        val selection = options.selections.takeIf { it.isNotEmpty() }?.joinToString(",") ?: run {
            println()
            println(FileSelection.choices(analysis))
            print("Select files by number or relative path (comma-separated; 1-3 for a range): ")
            System.out.flush()
            readlnOrNull() ?: throw IllegalArgumentException(
                "selection input is unavailable; use --select <files>",
            )
        }
        val paths = FileSelection.resolve(analysis, selection)
        val pattern = FeaturePatternBuilder().build(analysis, paths)
        val proposedName = options.newFeatureName ?: run {
            print("New feature name (UpperCamelCase): ")
            System.out.flush()
            readlnOrNull() ?: throw IllegalArgumentException(
                "new feature name input is unavailable; use --name <new-feature-name>",
            )
        }
        val preview = FeaturePreviewBuilder().build(pattern, proposedName)
        println()
        println(PatternReport.render(pattern, preview))
    } catch (error: IllegalArgumentException) {
        System.err.println("Error: ${error.message}")
        System.err.println(USAGE)
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("Failed to read project: ${error.message}")
        exitProcess(1)
    }
}

private data class CliOptions(
    val project: Path,
    val features: Path,
    val feature: String,
    val selections: List<String>,
    val newFeatureName: String?,
)

private const val USAGE = "Usage: --project <project-path> --features <features-path> " +
    "--feature <reference-feature-name> [--select <file-numbers-or-paths>] [--name <new-feature-name>]"

private fun parseArguments(args: Array<String>): CliOptions {
    val values = mutableMapOf<String, String>()
    val selections = mutableListOf<String>()
    var index = 0
    while (index < args.size) {
        val option = args[index]
        if (option !in setOf("--project", "--features", "--feature", "--select", "--name")) {
            throw IllegalArgumentException("unknown argument: $option")
        }
        if ((option != "--select" && option in values) || index + 1 >= args.size || args[index + 1].startsWith("--")) {
            throw IllegalArgumentException("option $option requires a value")
        }
        if (option == "--select") selections += args[index + 1] else values[option] = args[index + 1]
        index += 2
    }
    return try {
        CliOptions(
            project = Path.of(values["--project"] ?: throw IllegalArgumentException("missing --project")),
            features = Path.of(values["--features"] ?: throw IllegalArgumentException("missing --features")),
            feature = values["--feature"] ?: throw IllegalArgumentException("missing --feature"),
            selections = selections,
            newFeatureName = values["--name"],
        )
    } catch (error: InvalidPathException) {
        throw IllegalArgumentException("invalid path: ${error.input}", error)
    }
}
