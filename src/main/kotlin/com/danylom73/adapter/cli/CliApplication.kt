package com.danylom73.adapter.cli

import com.danylom73.adapter.cli.report.ExtractionReport
import com.danylom73.adapter.cli.report.GenerationReport
import com.danylom73.application.FeatureGenerationUseCase
import com.danylom73.application.TemplateExtractionUseCase
import com.danylom73.domain.model.BASE_PACKAGE_VARIABLE
import com.danylom73.domain.model.ExtractionOptions
import com.danylom73.domain.port.ReferenceRequest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW

class CliApplication(
    private val extraction: TemplateExtractionUseCase,
    private val generation: FeatureGenerationUseCase,
    private val terminal: CliTerminal,
) {
    fun run(args: Array<String>): Int = try {
        execute(CliCommandParser.parse(args))
    } catch (error: IllegalArgumentException) {
        terminal.error("Error: ${error.message}")
        terminal.error(USAGE)
        2
    } catch (error: IOException) {
        terminal.error("I/O error: ${error.message}")
        1
    }

    private fun execute(command: CliCommand): Int = when (command) {
        is CliCommand.Interactive -> InteractiveSession(extraction, generation, terminal, ::execute).run()
        is CliCommand.Extract -> extract(command)
        is CliCommand.Validate -> validate(command)
        is CliCommand.Generate -> generate(command)
    }

    private fun extract(command: CliCommand.Extract): Int {
        val output = command.output.toAbsolutePath().normalize()
        require(Files.notExists(output)) { "output already exists: $output" }
        val report = command.report?.toAbsolutePath()?.normalize()
        report?.let {
            require(it != output) { "report and template must use different paths" }
            require(Files.notExists(it)) { "report already exists: $it" }
        }
        val references = extraction.discover(
            ReferenceRequest(command.project, command.features, command.include, command.exclude, command.depth),
        )
        val result = extraction.extract(references, ExtractionOptions(command.minSupport))
        val text = ExtractionReport.render(references, result)
        terminal.println(text)
        report?.let {
            it.parent?.let(Files::createDirectories)
            Files.writeString(it, text + "\n", CREATE_NEW)
        }
        val spec = result.spec
        if (!result.successful || spec == null) {
            terminal.error("No template written; see the errors in the report.")
            return 2
        }
        output.parent?.let(Files::createDirectories)
        Files.writeString(output, extraction.serialize(spec), CREATE_NEW)
        terminal.println()
        terminal.println("Template written to $output: ${spec.files.size} files from ${references.features.size} reference features.")
        return 0
    }

    private fun validate(command: CliCommand.Validate): Int {
        val spec = generation.parse(Files.readString(command.spec))
        terminal.println("Valid feature template v${spec.version}: ${spec.files.size} files")
        return 0
    }

    private fun generate(command: CliCommand.Generate): Int {
        val spec = generation.parse(Files.readString(command.spec))
        val variables = command.variables.toMutableMap()
        if (BASE_PACKAGE_VARIABLE in spec.variables && BASE_PACKAGE_VARIABLE !in variables) {
            variables[BASE_PACKAGE_VARIABLE] = command.packageName ?: command.output?.let(::packageOf) ?: throw IllegalArgumentException(
                "pass --package <name>: the package that contains feature packages cannot be inferred without --output inside a source root",
            )
        } else {
            require(command.packageName == null || BASE_PACKAGE_VARIABLE in variables) { "this template does not use a package; remove --package" }
        }
        val plan = generation.createPlan(spec, variables)
        terminal.println(GenerationReport.render(plan))
        terminal.println()
        if (command.write) {
            val result = generation.write(plan, requireNotNull(command.output))
            terminal.println("Wrote ${result.filesWritten} files to ${result.rootDirectory}")
        } else {
            terminal.println("Dry run only. Add --write --output <features-directory> to create files.")
        }
        return 0
    }

    companion object {
        private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

        internal fun packageOf(output: Path): String? {
            val segments = output.toAbsolutePath().normalize().map(Path::toString)
            val root = segments.indices.lastOrNull { segments[it] == "src" && segments.getOrNull(it + 2) in setOf("java", "kotlin") } ?: return null
            return segments.drop(root + 3).takeIf { it.isNotEmpty() && it.all { segment -> IDENTIFIER.matches(segment) } }?.joinToString(".")
        }

        val USAGE = """
            Usage:
              interactive  (also when no command is given)
              extract --project <path> --features <directory|package> [--feature <id>]... [--exclude <id>]...
                      [--depth <n>] [--min-support <0..1>] [--out <template.yaml>] [--report <report.txt>]
              validate --spec <template.yaml>
              generate --spec <template.yaml> --name <UpperCamelCase> [--package <name>] [--set <name=value>]...
                       [--write --output <features-directory>]
        """.trimIndent()
    }
}
