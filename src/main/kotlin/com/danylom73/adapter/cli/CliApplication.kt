package com.danylom73.adapter.cli

import com.danylom73.adapter.cli.report.GenerationReport
import com.danylom73.adapter.cli.report.StructureReport
import com.danylom73.application.FeatureAnalysisUseCase
import com.danylom73.application.FeatureGenerationUseCase
import com.danylom73.domain.port.FeatureDiscoveryRequest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW

class CliApplication(
    private val analysis: FeatureAnalysisUseCase,
    private val generation: FeatureGenerationUseCase,
    private val terminal: CliTerminal,
) {
    fun run(args: Array<String>): Int = try {
        when (val command = CliCommandParser.parse(args)) {
            is CliCommand.Analyze -> analyze(command)
            is CliCommand.Validate -> validate(command)
            is CliCommand.Generate -> generate(command)
        }
        0
    } catch (error: IllegalArgumentException) {
        terminal.error("Error: ${error.message}")
        terminal.error(USAGE)
        2
    } catch (error: IOException) {
        terminal.error("I/O error: ${error.message}")
        1
    }

    private fun analyze(command: CliCommand.Analyze) {
        val structure = analysis.inspect(
            FeatureDiscoveryRequest(command.project, command.features, command.feature),
        )
        terminal.println(StructureReport.render(structure))
        val selection = command.selections.takeIf { it.isNotEmpty() }?.joinToString(",") ?: run {
            terminal.println()
            terminal.println(FileSelection.choices(structure))
            terminal.readLine("Select files by number or relative path (comma-separated; 1-3 for a range): ")
                ?: throw IllegalArgumentException("selection input is unavailable; use --select <files>")
        }
        val spec = analysis.createSpec(structure, FileSelection.resolve(structure, selection))
        val output = command.output.toAbsolutePath().normalize()
        output.parent?.let(Files::createDirectories)
        Files.writeString(output, analysis.serialize(spec), CREATE_NEW)
        terminal.println()
        terminal.println("Legacy v1 spec written to $output (copies source code with name substitution).")
        terminal.println("For a minimal skeleton, use a manually authored v2 structure spec; see examples/minimal.feature.yaml.")
    }

    private fun validate(command: CliCommand.Validate) {
        val spec = generation.parse(Files.readString(command.spec))
        terminal.println("Valid feature spec v${spec.version}: ${spec.files.size} files")
    }

    private fun generate(command: CliCommand.Generate) {
        val spec = generation.parse(Files.readString(command.spec))
        val plan = generation.createPlan(spec, command.variables)
        terminal.println(GenerationReport.render(plan))
        if (command.write) {
            val result = generation.write(plan, requireNotNull(command.output))
            terminal.println()
            terminal.println("Wrote ${result.filesWritten} files to ${result.rootDirectory}")
        } else {
            terminal.println()
            terminal.println("Dry run only. Add --write --output <features-directory> to create files.")
        }
    }

    companion object {
        val USAGE = """
            Usage:
              analyze --project <path> --features <path> --feature <name> [--select <files>] [--out <spec.yaml>]
              validate --spec <spec.yaml>
              generate --spec <spec.yaml> (--name <UpperCamelCase> | --set <name=value>) [--write --output <path>]
        """.trimIndent()
    }
}
