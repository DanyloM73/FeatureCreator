package com.danylom73.adapter.cli

import com.danylom73.adapter.cli.report.GenerationReport
import com.danylom73.application.FeatureGenerationUseCase
import com.danylom73.application.TemplateExtractionUseCase
import com.danylom73.domain.model.BASE_PACKAGE_VARIABLE
import com.danylom73.domain.model.DEFAULT_MIN_SUPPORT
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.port.ReferenceRequest
import com.danylom73.domain.service.FeatureTemplateEngine
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

class InteractiveSession(
    private val extraction: TemplateExtractionUseCase,
    private val generation: FeatureGenerationUseCase,
    private val terminal: CliTerminal,
    private val execute: (CliCommand) -> Int,
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
) {
    private var project = "."
    private var features: String? = null
    private var template: Path = Path.of(CliCommandParser.DEFAULT_TEMPLATE)
    private var output: Path? = null

    fun run(): Int {
        terminal.println("FeatureCreator interactive mode. Press Enter to accept a [default]; type $CANCEL at any prompt to return to the menu.")
        try {
            while (true) {
                terminal.println()
                terminal.println(MENU)
                val choice = terminal.readLine("> ")?.trim()?.lowercase() ?: throw InputClosed()
                when (choice) {
                    "1", "extract" -> flow(::extract)
                    "2", "validate" -> flow(::validate)
                    "3", "generate" -> flow(::generate)
                    "q", "quit", "exit", CANCEL -> return 0
                    "" -> Unit
                    else -> terminal.error("Unknown choice: $choice")
                }
            }
        } catch (_: InputClosed) {
            terminal.println()
            return 0
        }
    }

    private fun flow(action: () -> Unit) {
        try {
            action()
        } catch (_: Cancelled) {
            terminal.println("Cancelled.")
        }
    }

    private fun extract() {
        val projectPath = ask("Project directory", project) { value ->
            cleanPath(value).also { require(Files.isDirectory(Path.of(it))) { "directory not found: $it" } }
        }
        project = projectPath
        val (location, depth, references) = askReferences(Path.of(projectPath))
        terminal.println("Found ${references.features.size} references: ${references.features.joinToString { it.id }}")
        val exclude = askOptional("Features to leave out, comma-separated", "none") { value ->
            value.split(',').map(String::trim).filter(String::isNotEmpty).also { ids ->
                extraction.discover(ReferenceRequest(Path.of(projectPath), location, exclude = ids, depth = depth))
            }
        }.orEmpty()
        val minSupport = ask("Minimum support, a share of references in (0, 1]", DEFAULT_MIN_SUPPORT.toString(), CliCommandParser::minSupport)
        val templatePath = ask("Template file to create", template.takeIf(Files::notExists)?.toString()) { newFile(it, "template") }
        val report = askOptional("Report file to create", "none") { value ->
            newFile(value, "report").also { require(sameFile(it) != sameFile(templatePath)) { "report and template must use different paths" } }
        }

        terminal.println("Analyzing references…")
        terminal.println()
        val exit = attempt { execute(CliCommand.Extract(Path.of(projectPath), location, emptyList(), exclude, depth, minSupport, templatePath, report)) }
        if (exit != 0) return
        template = templatePath
        output = references.featuresRoot
        terminal.println()
        if (confirm("Generate a feature from this template now?")) generate()
    }

    private fun askReferences(projectPath: Path): Triple<String, Int?, ReferenceSet> {
        while (true) {
            val location = ask("Features directory or package", features, ::cleanPath)
            features = location
            val depth = askOptional("Feature depth below that directory", "automatic", CliCommandParser::depth)
            attempt { extraction.discover(ReferenceRequest(projectPath, location, depth = depth)) }?.let { return Triple(location, depth, it) }
        }
    }

    private fun validate() {
        val path = ask("Template file", template.toString(), ::existingFile)
        if (attempt { execute(CliCommand.Validate(path)) } == 0) template = path
    }

    private fun generate() {
        val (path, spec) = ask("Template file", template.toString()) { value ->
            existingFile(value).let { it to generation.parse(Files.readString(it)) }
        }
        template = path
        val sources = spec.source?.features?.joinToString()?.let { " learned from $it" }.orEmpty()
        terminal.println("Template with ${spec.files.size} files$sources")
        val target = ask("Features directory to create the feature in", output?.toString()) { Path.of(cleanPath(it)) }
        output = target
        val plan = askPlan(spec, target)
        terminal.println()
        terminal.println(GenerationReport.summary(plan))
        while (true) {
            terminal.println()
            when (read("[w]rite files, [p]review content, [c]ancel: ").lowercase()) {
                "w", "write" -> {
                    val result = attempt { generation.write(plan, target) } ?: continue
                    terminal.println("Wrote ${result.filesWritten} files to ${result.rootDirectory}")
                    return
                }
                "p", "preview" -> terminal.println(GenerationReport.render(plan))
                "c", "cancel" -> throw Cancelled()
                else -> terminal.error("Choose w, p or c")
            }
        }
    }

    private fun askPlan(spec: FeatureSpec, target: Path): GenerationPlan {
        val values = linkedMapOf<String, String>()
        while (true) {
            spec.variables.forEach { (name, variable) ->
                val label = when (name) {
                    FEATURE_NAME_VARIABLE -> "Feature name, UpperCamelCase"
                    BASE_PACKAGE_VARIABLE -> "Package that contains features"
                    else -> name
                }
                val default = values[name] ?: if (name == BASE_PACKAGE_VARIABLE) CliApplication.packageOf(target) else null
                val check = { value: String -> value.also { templates.validateValues(mapOf(name to variable), mapOf(name to it)) } }
                val value = if (variable.required || default != null) ask(label, default, check) else askOptional(label, "none", check)
                if (value == null) values.remove(name) else values[name] = value
            }
            attempt {
                generation.createPlan(spec, values).also { plan ->
                    val directory = target.resolve(plan.rootDirectory)
                    require(Files.notExists(directory)) { "target feature directory already exists: $directory" }
                }
            }?.let { return it }
        }
    }

    private fun <T : Any> ask(label: String, default: String? = null, convert: (String) -> T): T {
        while (true) {
            val answer = read("$label${default?.let { " [$it]" }.orEmpty()}: ").ifEmpty { default }
            if (answer == null) {
                terminal.error("A value is required.")
                continue
            }
            attempt { convert(answer) }?.let { return it }
        }
    }

    private fun <T : Any> askOptional(label: String, none: String, convert: (String) -> T): T? {
        while (true) {
            val answer = read("$label [$none]: ")
            if (answer.isEmpty()) return null
            attempt { convert(answer) }?.let { return it }
        }
    }

    private fun confirm(question: String): Boolean {
        while (true) {
            when (read("$question [Y/n]: ").lowercase()) {
                "", "y", "yes" -> return true
                "n", "no" -> return false
                else -> terminal.error("Answer y or n")
            }
        }
    }

    private fun read(prompt: String): String {
        val line = terminal.readLine(prompt)?.trim() ?: throw InputClosed()
        if (line == CANCEL) throw Cancelled()
        return line
    }

    private fun <T : Any> attempt(action: () -> T): T? = try {
        action()
    } catch (error: IllegalArgumentException) {
        terminal.error("Error: ${error.message}")
        null
    } catch (error: IOException) {
        terminal.error("I/O error: ${error.message}")
        null
    } catch (error: UncheckedIOException) {
        terminal.error("I/O error: ${error.message}")
        null
    }

    private fun newFile(value: String, description: String): Path = Path.of(cleanPath(value)).also {
        require(Files.notExists(it)) { "$description already exists: $it" }
    }

    private fun existingFile(value: String): Path = Path.of(cleanPath(value)).also {
        require(Files.isRegularFile(it)) { "file not found: $it" }
    }

    private fun sameFile(path: Path): Path = path.toAbsolutePath().normalize()

    /** No shell reads these answers, so quotes, escaped spaces (terminal drag and drop) and `~` are handled here. */
    private fun cleanPath(value: String): String {
        val unquoted = value.removeSurrounding("\"").removeSurrounding("'")
        val unescaped = if (File.separatorChar == '/' && unquoted == value) value.replace("\\ ", " ") else unquoted
        return if (unescaped == "~" || unescaped.startsWith("~/")) System.getProperty("user.home") + unescaped.drop(1) else unescaped
    }

    private class Cancelled : RuntimeException()

    private class InputClosed : RuntimeException()

    private companion object {
        const val CANCEL = ":q"

        val MENU = """
            1. extract   learn a template from existing features
            2. validate  check a template
            3. generate  create a new feature from a template
            q. quit
        """.trimIndent()
    }
}
