package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.FeatureSelection
import com.danylom73.domain.model.FileSupport
import com.danylom73.domain.model.FindingKind
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.model.TemplateExtraction

object ExtractionReport {
    fun render(references: ReferenceSet, result: TemplateExtraction): String = buildString {
        val total = result.references.count { it.included }
        val selection = if (references.selection == FeatureSelection.AUTOMATIC) "found automatically" else "selected"
        appendLine("FEATURE TEMPLATE EXTRACTION")
        appendLine("Project    ${references.projectRoot}")
        appendLine("Features   ${references.projectRoot.relativize(references.featuresRoot)} · ${references.features.size} references $selection")
        appendLine("Threshold  an element is kept when at least ${result.requiredSupport} of $total references contain it")
        appendLine("Names      shown for featureName = Feature")
        appendLine()

        appendLine("REFERENCES")
        val width = references.features.maxOf { it.id.length }
        result.references.forEach { reference ->
            val description = if (reference.included) "stem ${reference.stems.joinToString(", ")}" else "left out: shares no file with the others"
            appendLine("  ${reference.id.padEnd(width)}  ${reference.files.toString().padStart(3)} files  $description")
        }
        appendLine()

        appendLine("FILES")
        result.files.sortedWith(compareByDescending<FileSupport> { it.kept }.thenByDescending { it.support }.thenBy { it.path })
            .forEach { appendLine("  ${if (it.kept) "kept   " else "dropped"}  ${"${it.support}/$total".padStart(5)}  ${it.path}") }
        appendLine()

        val counts = FindingKind.entries.associateWith { kind -> result.findings.count { it.kind == kind } }
        appendLine("RESULT  ${if (result.successful) "template ready for review" else "no template"} · " +
            "${result.spec?.files?.size ?: 0} files · ${counts[FindingKind.SLOT]} slots · ${counts[FindingKind.DROPPED]} dropped · " +
            "${counts[FindingKind.REMOVED_BY_REFERENCE]} removed by references · ${counts[FindingKind.WARNING]} warnings")
        section(FindingKind.ERROR, "ERRORS", result)
        section(FindingKind.SLOT, "SLOTS · implemented differently in the references; fill them in for each new feature", result)
        section(FindingKind.REQUIREMENT, "TO PROVIDE IN THE TARGET PROJECT · the generated code uses these feature-named declarations", result)
        section(FindingKind.REMOVED_BY_REFERENCE, "REMOVED BY REFERENCES · common, but would refer to code the template does not create", result)
        section(FindingKind.WARNING, "WARNINGS", result)
        section(FindingKind.DROPPED, "DROPPED · feature-specific: present in too few references or too different to generalize", result)
        appendLine()
        append("Scope: syntax-level comparison of the references; the result is not compiled against the project.")
    }

    private fun StringBuilder.section(kind: FindingKind, title: String, result: TemplateExtraction) {
        val findings = result.findings.filter { it.kind == kind }
        if (findings.isEmpty()) return
        appendLine()
        appendLine(title)
        findings.forEach { appendLine("  ${it.location}  ·  ${it.message}") }
    }
}
