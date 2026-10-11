package com.danylom73.adapter.analysis.extraction

import com.danylom73.domain.model.ExtractionFinding
import com.danylom73.domain.model.FindingKind
import com.danylom73.domain.service.FeatureNameForms

internal class Findings {
    val items = mutableListOf<ExtractionFinding>()

    fun add(kind: FindingKind, location: String, message: String) {
        items += ExtractionFinding(kind, display(location), display(message))
    }

    companion object {
        const val EXAMPLE_NAME = "Feature"
        private val PLACEHOLDER = Regex("\\{\\{\\s*([A-Za-z][A-Za-z0-9]*)(?:\\.([A-Za-z][A-Za-z0-9]*))?\\s*}}")
        private val FORMS = FeatureNameForms.of(EXAMPLE_NAME)

        fun display(text: String): String = PLACEHOLDER.replace(text) { match ->
            match.groupValues[2].takeIf(String::isNotEmpty)?.let { FORMS[it] } ?: "<${match.groupValues[1]}>"
        }
    }
}
