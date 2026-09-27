package com.danylom73.adapter.cli

import java.nio.file.InvalidPathException
import java.nio.file.Path

sealed interface CliCommand {
    data class Analyze(
        val project: Path,
        val features: Path,
        val feature: String,
        val selections: List<String>,
        val output: Path,
    ) : CliCommand

    data class Extract(val source: Analyze, val report: Path?) : CliCommand

    data class Validate(val spec: Path) : CliCommand

    data class Generate(
        val spec: Path,
        val variables: Map<String, String>,
        val output: Path?,
        val write: Boolean,
    ) : CliCommand
}

object CliCommandParser {
    fun parse(args: Array<String>): CliCommand {
        require(args.isNotEmpty()) { "missing command" }
        return try {
            when (args.first()) {
                "analyze" -> parseAnalyze(args.drop(1))
                "extract" -> parseExtract(args.drop(1))
                "validate" -> parseValidate(args.drop(1))
                "generate" -> parseGenerate(args.drop(1))
                else -> throw IllegalArgumentException("unknown command: ${args.first()}")
            }
        } catch (error: InvalidPathException) {
            throw IllegalArgumentException("invalid path: ${error.input}", error)
        }
    }

    private fun parseAnalyze(args: List<String>): CliCommand.Analyze {
        val values = mutableMapOf<String, String>()
        val selections = mutableListOf<String>()
        readOptions(args, setOf("--project", "--features", "--feature", "--select", "--out")) { option, value ->
            if (option == "--select") selections += value else putOnce(values, option, value)
        }
        val feature = values.required("--feature")
        return CliCommand.Analyze(
            project = Path.of(values.required("--project")),
            features = Path.of(values.required("--features")),
            feature = feature,
            selections = selections,
            output = Path.of(values["--out"] ?: "$feature.feature.yaml"),
        )
    }

    private fun parseValidate(args: List<String>): CliCommand.Validate {
        val values = mutableMapOf<String, String>()
        readOptions(args, setOf("--spec")) { option, value -> putOnce(values, option, value) }
        return CliCommand.Validate(Path.of(values.required("--spec")))
    }

    private fun parseExtract(args: List<String>): CliCommand.Extract {
        var report: Path? = null
        val common = mutableListOf<String>()
        readOptions(args, setOf("--project", "--features", "--feature", "--select", "--out", "--report")) { option, value ->
            if (option == "--report") {
                require(report == null) { "duplicate option: --report" }
                report = Path.of(value)
            } else common.addAll(listOf(option, value))
        }
        val source = parseAnalyze(common).let { command ->
            if ("--out" in common) command else command.copy(output = Path.of("${command.feature}.pattern.yaml"))
        }
        return CliCommand.Extract(source, report)
    }

    private fun parseGenerate(args: List<String>): CliCommand.Generate {
        val values = mutableMapOf<String, String>()
        val variableValues = linkedMapOf<String, String>()
        var write = false
        var index = 0
        while (index < args.size) {
            val option = args[index]
            if (option == "--write") {
                require(!write) { "duplicate option: --write" }
                write = true
                index++
                continue
            }
            require(option in setOf("--spec", "--set", "--name", "--output")) { "unknown option: $option" }
            require(index + 1 < args.size && !args[index + 1].startsWith("--")) { "option $option requires a value" }
            val value = args[index + 1]
            when (option) {
                "--set" -> {
                    val separator = value.indexOf('=')
                    require(separator > 0) { "--set value must have the form name=value" }
                    putOnce(variableValues, value.substring(0, separator), value.substring(separator + 1))
                }
                "--name" -> putOnce(variableValues, "featureName", value)
                else -> putOnce(values, option, value)
            }
            index += 2
        }
        val output = values["--output"]?.let(Path::of)
        require(!write || output != null) { "--output is required with --write" }
        return CliCommand.Generate(
            spec = Path.of(values.required("--spec")),
            variables = variableValues,
            output = output,
            write = write,
        )
    }

    private inline fun readOptions(
        args: List<String>,
        allowed: Set<String>,
        consume: (String, String) -> Unit,
    ) {
        var index = 0
        while (index < args.size) {
            val option = args[index]
            require(option in allowed) { "unknown option: $option" }
            require(index + 1 < args.size && !args[index + 1].startsWith("--")) { "option $option requires a value" }
            consume(option, args[index + 1])
            index += 2
        }
    }

    private fun putOnce(values: MutableMap<String, String>, key: String, value: String) {
        require(key !in values) { "duplicate option or variable: $key" }
        values[key] = value
    }

    private fun Map<String, String>.required(key: String): String =
        this[key] ?: throw IllegalArgumentException("missing $key")
}
