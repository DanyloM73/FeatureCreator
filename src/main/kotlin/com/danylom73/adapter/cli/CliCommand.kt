package com.danylom73.adapter.cli

import com.danylom73.domain.model.DEFAULT_MIN_SUPPORT
import java.nio.file.InvalidPathException
import java.nio.file.Path

sealed interface CliCommand {
    data object Interactive : CliCommand

    data class Extract(
        val project: Path,
        val features: String,
        val include: List<String>,
        val exclude: List<String>,
        val depth: Int?,
        val minSupport: Double,
        val output: Path,
        val report: Path?,
    ) : CliCommand

    data class Validate(val spec: Path) : CliCommand

    data class Generate(
        val spec: Path,
        val variables: Map<String, String>,
        val packageName: String?,
        val output: Path?,
        val write: Boolean,
    ) : CliCommand
}

object CliCommandParser {
    const val DEFAULT_TEMPLATE = "feature.template.yaml"

    fun parse(args: Array<String>): CliCommand {
        if (args.isEmpty()) return CliCommand.Interactive
        return try {
            when (args.first()) {
                "interactive" -> CliCommand.Interactive.also { require(args.size == 1) { "interactive takes no options" } }
                "extract" -> parseExtract(args.drop(1))
                "validate" -> parseValidate(args.drop(1))
                "generate" -> parseGenerate(args.drop(1))
                else -> throw IllegalArgumentException("unknown command: ${args.first()}")
            }
        } catch (error: InvalidPathException) {
            throw IllegalArgumentException("invalid path: ${error.input}", error)
        }
    }

    fun depth(value: String): Int =
        value.toIntOrNull()?.takeIf { it >= 1 } ?: throw IllegalArgumentException("--depth must be a positive number")

    fun minSupport(value: String): Double =
        value.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 1.0 } ?: throw IllegalArgumentException("--min-support must be a number in (0, 1]")

    private fun parseExtract(args: List<String>): CliCommand.Extract {
        val options = Options.read(args, values = setOf("--project", "--features", "--feature", "--exclude", "--depth", "--min-support", "--out", "--report"),
            repeatable = setOf("--feature", "--exclude"))
        return CliCommand.Extract(
            project = Path.of(options.required("--project")),
            features = options.required("--features"),
            include = options.list("--feature"),
            exclude = options.list("--exclude"),
            depth = options.single("--depth")?.let(::depth),
            minSupport = options.single("--min-support")?.let(::minSupport) ?: DEFAULT_MIN_SUPPORT,
            output = Path.of(options.single("--out") ?: DEFAULT_TEMPLATE),
            report = options.single("--report")?.let(Path::of),
        )
    }

    private fun parseValidate(args: List<String>): CliCommand.Validate {
        val options = Options.read(args, values = setOf("--spec"))
        return CliCommand.Validate(Path.of(options.required("--spec")))
    }

    private fun parseGenerate(args: List<String>): CliCommand.Generate {
        val options = Options.read(args, values = setOf("--spec", "--set", "--name", "--package", "--output"), repeatable = setOf("--set"), flags = setOf("--write"))
        val variables = linkedMapOf<String, String>()
        options.repeated("--set").forEach { value ->
            val separator = value.indexOf('=')
            require(separator > 0) { "--set value must have the form name=value" }
            require(variables.put(value.substring(0, separator), value.substring(separator + 1)) == null) { "duplicate variable: ${value.substring(0, separator)}" }
        }
        options.single("--name")?.let { name ->
            require(variables.put("featureName", name) == null) { "duplicate variable: featureName" }
        }
        val output = options.single("--output")?.let(Path::of)
        val write = "--write" in options.flags
        require(!write || output != null) { "--output is required with --write" }
        return CliCommand.Generate(Path.of(options.required("--spec")), variables, options.single("--package"), output, write)
    }

    private class Options(private val values: Map<String, List<String>>, val flags: Set<String>) {
        fun single(name: String): String? = values[name]?.single()
        fun required(name: String): String = single(name) ?: throw IllegalArgumentException("missing $name")
        fun repeated(name: String): List<String> = values[name].orEmpty()
        fun list(name: String): List<String> = repeated(name).flatMap { it.split(',') }.map(String::trim).filter(String::isNotEmpty)

        companion object {
            fun read(args: List<String>, values: Set<String>, repeatable: Set<String> = emptySet(), flags: Set<String> = emptySet()): Options {
                val result = mutableMapOf<String, MutableList<String>>()
                val seenFlags = mutableSetOf<String>()
                var index = 0
                while (index < args.size) {
                    val option = args[index]
                    if (option in flags) {
                        require(seenFlags.add(option)) { "duplicate option: $option" }
                        index++
                        continue
                    }
                    require(option in values) { "unknown option: $option" }
                    require(index + 1 < args.size && !args[index + 1].startsWith("--")) { "option $option requires a value" }
                    val list = result.getOrPut(option) { mutableListOf() }
                    require(list.isEmpty() || option in repeatable) { "duplicate option: $option" }
                    list += args[index + 1]
                    index += 2
                }
                return Options(result, seenFlags)
            }
        }
    }
}
