# FeatureCreator

**A command-line tool that derives feature conventions from existing Kotlin code and generates new features that conform
to them.**

![Kotlin](https://img.shields.io/badge/Kotlin-2.4.10-7F52FF?logo=kotlin&logoColor=white)
![JDK](https://img.shields.io/badge/JDK-23%2B-007396?logo=openjdk&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.6-02303A?logo=gradle&logoColor=white)
![Platform](https://img.shields.io/badge/platform-macOS%20%7C%20Linux%20%7C%20Windows-lightgrey)
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)

🇺🇦 [Українська версія](README.uk.md)

FeatureCreator is a command-line tool for Kotlin projects, including Android projects. It takes at least two existing
features of a project, that is, functional modules of the application, as input. The tool parses them with the PSI
(Program Structure Interface) of the Kotlin compiler and determines which elements the features share (file layout,
declaration structure, annotations, base classes and common code) and which elements are specific to individual
features. The shared elements are stored as a YAML template that is intended for review. The template is then used to
generate the skeleton of a new feature in which all names, packages and string literals follow the naming conventions
of the project. The template is derived from the existing code, and every decision made during extraction is documented
in the extraction report.

---

## Contents

- [Purpose](#purpose)
- [Key features](#key-features)
- [Overview](#overview)
- [Requirements](#requirements)
- [Installation](#installation)
- [Usage](#usage)
  - [Interactive mode](#interactive-mode)
  - [Command mode](#command-mode)
  - [Exit codes](#exit-codes)
- [Extraction report](#extraction-report)
- [Template format (spec v3)](#template-format-spec-v3)
- [Architecture](#architecture)
- [Technology stack](#technology-stack)
- [Limitations](#limitations)
- [License](#license)

---

## Purpose

In a project with a long development history, a new feature is commonly created by copying an existing one: its
declarations are renamed, its business logic is removed and its packages are adjusted. This procedure is repetitive and
error-prone, because conventions that the compiler does not enforce (for example, a mandatory annotation) are easily
omitted. Manually maintained templates reduce the amount of work, but over time they may no longer match the actual code
if the conventions of the team change.

FeatureCreator follows a different approach: **the existing features serve as the specification.** Elements shared by
the majority of the features form the template. Elements that differ are reported rather than inferred. When the
conventions change, the template can be extracted again.

## Key features

- **Learning from multiple references.** An element is included in the template only if a sufficient number of
  reference features contain it. Elements below the threshold are reported as feature-specific.
- **Recognition of feature names.** The feature name (the "stem") is recognised in all of its spellings. Each occurrence
  is replaced with a placeholder. Both single-word and multi-word names are supported.
- **Structural merging instead of textual comparison.** Declarations, constructor parameters, supertypes, annotations,
  `when` branches and statements are aligned and merged by majority vote. Code that differs between the features
  becomes a **slot**: an empty body that is completed manually after generation.
- **Self-verification.** Before a template is saved, it is generated once with sample values, and the result is parsed
  by the Kotlin compiler. A template that would produce invalid Kotlin code is not written.
- **Documented decisions.** A detailed report lists the retained and discarded files, the slots, the removed code, the
  warnings and the declarations that the target project must provide (for example, a string resource).
- **Safe generation.** By default, only a dry run is performed, templates are validated strictly, and existing files and
  features are never overwritten. Files are written atomically through a staging directory.
- **Two operating modes:** a guided interactive mode and a command mode suitable for scripting.

## Overview

![FeatureCreator workflow: extract, validate, generate](img/eng/app-flow.png)

| Command    | Purpose                                                                                                  |
|------------|----------------------------------------------------------------------------------------------------------|
| `extract`  | Discovers the reference features, derives their shared structure, writes a template and prints a report. |
| `validate` | Verifies that a template, including a manually edited one, is well formed.                               |
| `generate` | Applies a feature name and a package to the template. Displays a preview, and with `--write` writes the files. |

## Requirements

| Requirement      | Details                                                                                                 |
|------------------|---------------------------------------------------------------------------------------------------------|
| **Java 23+**     | A JDK or JRE of version 23 or later. The launch script uses `JAVA_HOME` if it is set and `java` from `PATH` otherwise. |
| Operating system | macOS, Linux or Windows.                                                                                |
| Disk space       | Approximately 70 MB after extraction. Most of it is occupied by the embedded Kotlin compiler.           |
| Target project   | Kotlin sources (`.kt`) containing at least **two** features that follow the same conventions. The project is not required to build. |

The installed Java version can be determined with the following command:

```bash
java -version
```

## Installation

### From a GitHub release

Each release on the [Releases page](https://github.com/DanyloM73/FeatureCreator/releases) provides a ready-to-run
archive, `FeatureCreator-<version>.zip`. The archive contains launch scripts for all supported platforms and all
libraries required by the tool.

```
FeatureCreator-<version>/
├── bin/
│   ├── FeatureCreator        # launch script for macOS and Linux
│   └── FeatureCreator.bat    # launch script for Windows
└── lib/                      # JAR files of the application and its dependencies
```

#### macOS and Linux

1. Download `FeatureCreator-<version>.zip` from the
   [latest release](https://github.com/DanyloM73/FeatureCreator/releases/latest), either in a browser or from a
   terminal:

   ```bash
   curl -LO https://github.com/DanyloM73/FeatureCreator/releases/download/v<version>/FeatureCreator-<version>.zip
   ```

   The archive can also be downloaded with the GitHub CLI:

   ```bash
   gh release download --repo DanyloM73/FeatureCreator --pattern 'FeatureCreator-*.zip'
   ```

2. Extract the archive to a permanent location:

   ```bash
   mkdir -p ~/tools && unzip FeatureCreator-<version>.zip -d ~/tools
   ```

3. Add the `bin` directory to `PATH`. To make the change permanent, add the following line to `~/.zshrc` or
   `~/.bashrc`:

   ```bash
   export PATH="$HOME/tools/FeatureCreator-<version>/bin:$PATH"
   ```

4. Verify the installation. The menu of the interactive mode is displayed:

   ```bash
   FeatureCreator
   ```

#### Windows

1. Download `FeatureCreator-<version>.zip` from the
   [latest release](https://github.com/DanyloM73/FeatureCreator/releases/latest).
2. Extract the archive, for example with *Extract All…* in File Explorer or with PowerShell:

   ```powershell
   Expand-Archive FeatureCreator-<version>.zip -DestinationPath C:\tools
   ```

3. Add the `bin` directory to the `Path` environment variable (*Settings → System → About → Advanced system settings →
   Environment Variables*) or, for the current PowerShell session only:

   ```powershell
   $env:Path += ";C:\tools\FeatureCreator-<version>\bin"
   ```

4. Open a new terminal and run `FeatureCreator.bat` or `FeatureCreator`.

## Usage

FeatureCreator operates in one of two modes:

- **Interactive mode** requests each value in turn, offers default values and allows generation to follow extraction
  directly. It is intended for initial use and for occasional runs.
- **Command mode** accepts all values as options. It is intended for scripts, CI pipelines and repeated runs.

Both modes rely on the same use cases, validation rules and output format.

### Interactive mode

The interactive mode is started without arguments or with the `interactive` command:

```bash
FeatureCreator
FeatureCreator interactive
```

```
FeatureCreator interactive mode. Press Enter to accept a [default]; type :q at any prompt to return to the menu.

1. extract   learn a template from existing features
2. validate  check a template
3. generate  create a new feature from a template
q. quit
>
```

| Input                                  | Action                                                    |
|----------------------------------------|-----------------------------------------------------------|
| `1` / `extract`                        | Starts the extraction dialog.                             |
| `2` / `validate`                       | Validates a template file.                                |
| `3` / `generate`                       | Generates a feature from a template.                      |
| `q` / `quit` / `exit`                  | Terminates the program.                                   |
| **Enter**                              | Accepts the value shown in `[brackets]`.                  |
| `:q`                                   | Cancels the current dialog and returns to the menu.       |
| **Ctrl+D** (on Windows, Ctrl+Z, Enter) | Closes the session.                                       |

**Extraction dialog.** The following values are requested:

1. The project directory (default: `.`).
2. The features directory or package, for example `app/src/main/kotlin/com/example/features` or
   `com.example.features`.
3. The depth of the features below that directory (default: determined automatically). The discovered reference
   features are listed immediately.
4. The features to be excluded, separated by commas.
5. The minimum support (default: `0.5`).
6. The template file to be created and, optionally, a report file.

The report is then displayed, the template is written, and the dialog offers to generate a feature from the template
immediately.

**Generation dialog.** The following values are requested:

1. The template file (default: the template extracted most recently).
2. The features directory in which the feature is created. After an extraction, the default is the directory of the
   reference features.
3. The feature name in UpperCamelCase.
4. The package that contains the features. It is filled in automatically if the directory is located inside
   `src/<set>/kotlin` or `src/<set>/java`.

The list of files is then displayed, and one of the following actions is selected: **[w]rite** (write the files),
**[p]review** (display the full contents of the files) or **[c]ancel**.

Invalid input does not terminate the session: an error message is displayed and the question is repeated. Paths may be
enclosed in quotation marks, contain spaces escaped with a backslash or begin with `~`.

### Command mode

```
FeatureCreator <command> [options]
```

Options that take a value are specified as `--option value`. Options marked as *repeatable* may be specified several
times or as a comma-separated list. An unknown command or option, for example `FeatureCreator help`, causes the usage
summary to be displayed.

#### `extract`: template extraction

```bash
FeatureCreator extract --project <path> --features <directory|package> [options]
```

| Option                  | Required | Default                 | Description                                                                                         |
|-------------------------|:--------:|-------------------------|-----------------------------------------------------------------------------------------------------|
| `--project <path>`      | yes      |                         | Root directory of the project to be analysed.                                                       |
| `--features <location>` | yes      |                         | Directory that contains the features (relative to the project or absolute) **or** a package such as `com.example.features`, which is resolved in the main source roots of the project. |
| `--feature <id>`        |          | all discovered          | Restricts the analysis to the specified features. An identifier is a path relative to the features directory (`feature_1`, `group_1/feature_1`) or a unique directory name. *Repeatable.* |
| `--exclude <id>`        |          |                         | Excludes the specified features. *Repeatable.*                                                      |
| `--depth <n>`           |          | automatic               | Treats the directories located exactly `n` levels below the features directory as features.        |
| `--min-support <0..1>`  |          | `0.5`                   | Share of the reference features that must contain an element for the element to be considered a convention. |
| `--out <file>`          |          | `feature.template.yaml` | Template file to be created. The file must not exist.                                               |
| `--report <file>`       |          |                         | Additionally saves the report to the specified file. The file must not exist.                       |

The reference features are discovered according to the following rules:

- Without `--depth`, the topmost directories below the features location that contain `.kt` files are treated as
  features. Directory names that recur in several features (`ui/`, `model/`, `data/` and similar) are treated as layers
  rather than features. A nested directory that has the characteristics of a feature (it contains sources and layer
  subdirectories) is treated as a separate reference feature.
- With `--depth <n>`, the directories located exactly `n` levels below are treated as features if they contain Kotlin
  sources.
- Hidden directories, `build`, `generated`, `node_modules` and test source sets (`test`, `androidTest`,
  `testFixtures`) are ignored.
- If the features are not selected explicitly with `--feature`, directories that share no file with the other reference
  features are excluded, and a warning is issued.
- At least **two** reference features with Kotlin sources are required.

The threshold is the number of reference features that must contain an element:
`required = max(2, ⌈min-support × number of reference features⌉)`. For example, with 3 reference features and the
default value `0.5`, an element must be present in 2 of them, and with `1.0` it must be present in all of them.

Examples:

```bash
# Automatic discovery by package
FeatureCreator extract --project . --features com.example.features

# Three selected features, a stricter threshold, and the report saved to a file
FeatureCreator extract --project . --features app/src/main/kotlin/com/example/features \
  --feature feature_1,feature_2,feature_3 --min-support 0.7 --report build/extract-report.txt

# Features grouped in subdirectories: group_1/feature_1, group_1/feature_2, group_2/feature_3, ...
FeatureCreator extract --project . --features com.example.features --depth 2 --exclude group_2/feature_3
```

#### `validate`: template validation

```bash
FeatureCreator validate --spec <template.yaml>
```

The command parses the template strictly and verifies it against all rules described in
[Template format](#template-format-spec-v3). It is recommended after a template has been edited manually. On success,
the command prints `Valid feature template v3: N files`.

#### `generate`: feature generation

```bash
FeatureCreator generate --spec <template.yaml> --name <UpperCamelCase> [options]
```

| Option                 | Required                  | Description                                                                                   |
|------------------------|---------------------------|-----------------------------------------------------------------------------------------------|
| `--spec <file>`        | yes                       | The template to be applied.                                                                   |
| `--name <Name>`        | yes\*                     | Feature name in UpperCamelCase, for example `MyFeature`. Equivalent to `--set featureName=<Name>`. |
| `--package <name>`     | if it cannot be inferred  | The package that contains the feature packages (`basePackage`), for example `com.example.features`. |
| `--set <name=value>`   |                           | Value of any other template variable. *Repeatable.*                                          |
| `--output <directory>` | together with `--write`   | The features directory. The feature is created in a new subdirectory of this directory.      |
| `--write`              |                           | Writes the files. Without this option, the command performs a **dry run** and prints the complete plan. |

\* A value must be supplied for every required template variable. Templates created by `extract` always require
`featureName`.

If the template uses `basePackage` and `--package` is not specified, the package is inferred from `--output`, provided
that this directory is located inside `src/<set>/kotlin/…` or `src/<set>/java/…`.

Generation is aborted if the feature directory already exists. Existing files are never overwritten.

```bash
# Preview
FeatureCreator generate --spec feature.template.yaml --name MyFeature --package com.example.features

# Writing (the package is inferred from the output path)
FeatureCreator generate --spec feature.template.yaml --name MyFeature \
  --output app/src/main/kotlin/com/example/features --write
```

### Exit codes

| Code | Meaning                                                                                                                   |
|:----:|---------------------------------------------------------------------------------------------------------------------------|
| `0`  | Successful completion. This code is also returned when the interactive mode is terminated.                                |
| `1`  | Input/output error, for example an unreadable file or insufficient permissions.                                           |
| `2`  | Invalid usage or input: an unknown command or option, an invalid template or value, an existing output file or directory, or an extraction that produced no template. In the case of invalid usage, the usage summary is printed to stderr. |

## Extraction report

`extract` always prints a report. With `--report`, the report is also saved to a file. Names in the report are shown
for `featureName = Feature`, so `FeatureViewModel` denotes `{{ featureName.pascal }}ViewModel`.

```
FEATURE TEMPLATE EXTRACTION
Project    /work/my-app
Features   app/src/main/kotlin/com/example/features · 3 references found automatically
Threshold  an element is kept when at least 2 of 3 references contain it

REFERENCES
  feature_1   7 files  stem Feature1
  feature_2   8 files  stem Feature2
  feature_3   8 files  stem Feature3

FILES
  kept       3/3  FeatureViewModel.kt
  ...
  dropped    1/3  model/FeatureMapper.kt

RESULT  template ready for review · 7 files · 3 slots · 30 dropped · 0 removed by references · 0 warnings
```

| Section                              | Meaning and required action                                                                                |
|--------------------------------------|------------------------------------------------------------------------------------------------------------|
| **REFERENCES**                       | Each reference feature with its number of files and the derived feature name (stem). The stems should be verified. |
| **FILES**                            | Every file name found in the reference features, the number of features that contain it, and whether it is included in the template. |
| **ERRORS**                           | The reasons why no template could be produced. No file is written.                                         |
| **SLOTS**                            | Locations that are present in every feature but implemented differently, such as a function body or `when` branches. They must be completed manually after generation. |
| **TO PROVIDE IN THE TARGET PROJECT** | Declarations named after the feature that the generated code uses but does not create, for example `R.string.feature_title`. They must be added to the target project. |
| **REMOVED BY REFERENCES**            | Common code that was removed because it refers to declarations that the template does not create.          |
| **WARNINGS**                         | Unsupported constructs, generalisations, and files skipped because of syntax errors.                       |
| **DROPPED**                          | Feature-specific elements: present in too few features or too different to be generalised.               |

The last line of the report states the scope of the analysis: the comparison is performed at the syntax level, and the
template is not compiled against the target project.

## Template format (spec v3)

The template is a YAML file that describes the **structure** of each file (package, imports and a tree of
declarations) rather than its raw text. This keeps the template readable and suitable for review as a diff, makes every
field verifiable, and allows the renderer to produce consistently formatted Kotlin code.

```yaml
version: 3
kind: feature
source:                      # features from which the template was derived (informational)
  features: [feature_1, feature_2, feature_3]
  minSupport: 0.5
variables:
  featureName: { type: feature-name, required: true }
  basePackage: { type: package, required: true }
output:
  root: "{{ featureName.snake }}"          # name of the feature directory
files:
- path: "model/{{ featureName.pascal }}State.kt"
  structure:
    packageName: "{{ basePackage }}.{{ featureName.lower }}.model"
    declarations:
    - kind: class
      name: "{{ featureName.pascal }}State"
      modifiers: [data]
      constructor:
      - { name: isLoading, type: Boolean, default: "false", property: val }
      - { name: error, type: String?, default: "null", property: val }
- path: "ui/{{ featureName.pascal }}Screen.kt"
  structure:
    packageName: "{{ basePackage }}.{{ featureName.lower }}.ui"
    imports:
    - androidx.compose.runtime.Composable
    declarations:
    - kind: function
      name: "{{ featureName.pascal }}Content"
      visibility: private
      annotations: ["@Composable"]
      parameters:
      - { name: state, type: "{{ featureName.pascal }}State" }
      body:
        slot: true                          # differs between the features, completed after generation
```

### Variables and placeholders

Placeholders have the form `{{ variable }}` or `{{ variable.transform }}`. They are permitted in `output.root`, in file
paths and in all code fields (names, types, default values, annotations, imports, packages, supertypes and bodies).

| Variable type  | Value constraints                           | Placeholders                                                     |
|----------------|---------------------------------------------|------------------------------------------------------------------|
| `feature-name` | Letters and digits in UpperCamelCase        | A transform is mandatory: `pascal`, `camel`, `snake`, `kebab`, `upperSnake`, `lower` |
| `package`      | A valid Kotlin package name                 | `{{ name }}` or `{{ name.raw }}`                                 |
| `string`       | Any non-blank text                          | `{{ name }}` or `{{ name.raw }}`                                 |

Forms of the feature name for `--name MyFeature`:

| Transform    | Result       | Typical use                       |
|--------------|--------------|-----------------------------------|
| `pascal`     | `MyFeature`  | classes, interfaces, files        |
| `camel`      | `myFeature`  | properties, functions, parameters |
| `snake`      | `my_feature` | resource names, directories       |
| `kebab`      | `my-feature` | routes, tags                      |
| `upperSnake` | `MY_FEATURE` | constants                         |
| `lower`      | `myfeature`  | packages, directories             |

`extract` defines `featureName` and, if the template uses the features package, `basePackage`. Additional variables of
type `string` can be added manually and supplied with `--set name=value`.

### Declarations

Each entry in `declarations` (and in `members`) has a `kind`:

| `kind`       | Principal fields                                                                                              |
|--------------|---------------------------------------------------------------------------------------------------------------|
| `class`      | `modifiers` (`data`, `sealed`, `enum`, `open`, `abstract`, `inner`, `value`, `annotation`, `final`), `typeParameters`, `constructor`, `constructorAnnotations`, `constructorVisibility`, `supertypes`, `members` |
| `interface`  | `modifiers` (`sealed`, `fun`), `typeParameters`, `supertypes`, `members`                                      |
| `object`     | `modifiers` (`data`, `companion`), `supertypes`, `members`                                                    |
| `function`   | `modifiers` (`override`, `open`, `abstract`, `suspend`, `inline`, …), `typeParameters`, `receiverType`, `parameters`, `returns`, `body` |
| `property`   | `modifiers` (`override`, `const`, `lateinit`, …), `type`, `mutable`, one of `initializer` / `delegate` / `getter`, `setterVisibility` |
| `typealias`  | `type`, `typeParameters`                                                                                      |
| `enum-entry` | `arguments` (only within an `enum class`)                                                                     |
| `init`       | `body` (only within a class or an object)                                                                     |

All kinds additionally accept `name`, `visibility` (`public`, `internal`, `protected`, `private`) and `annotations`.
Parameters have `name` and `type` and, optionally, `default`, `property` (`val`/`var`, constructor parameters only),
`visibility`, `modifiers` and `annotations`.

The body of a function or of an `init` block contains **exactly one** of the following fields:

| Body               | Rendered as                                                                     |
|--------------------|---------------------------------------------------------------------------------|
| `empty: true`      | `{}`. Permitted only for the return type `Unit`.                                |
| `return: <expr>`   | An expression body: `= <expr>`                                                  |
| `code: <block>`    | A block body containing the specified statements.                               |
| `slot: true`       | A location to be completed manually: `{}`, or `= TODO()` if the function returns a value. |

`validate` and `generate` reject inconsistent templates, for example a constructor on an interface, a `data class`
without constructor properties, a concrete function without a body, a property with both an initializer and a delegate,
an unknown placeholder, an absolute path or a path containing `..`, or a duplicate file path. Unknown and duplicate YAML
keys are also treated as errors.

## Architecture

FeatureCreator is based on the **hexagonal architecture** (ports and adapters) with a layering that follows the
principles of **Clean Architecture**. The domain layer does not depend on the CLI, YAML or the Kotlin compiler and
performs no input/output. Work with external technologies is concentrated in the adapters, and the application layer
accesses them through ports. All components are assembled in a single composition root.

![Architecture layers: adapters, application, domain](img/eng/structure.png)

### Layers

| Layer           | Package                     | Responsibility                                                                                           |
|-----------------|-----------------------------|----------------------------------------------------------------------------------------------------------|
| **Domain**      | `domain.model`              | Immutable data: the template (`FeatureSpec`, `KotlinFileSpec`), reference features, extraction results and generation plans. |
|                 | `domain.port`               | The interfaces on which the application depends: discovery, extraction, codec, generator and writer.    |
|                 | `domain.service`            | Pure rules: template validation, the placeholder engine and name forms, and validation of the Kotlin structure. |
| **Application** | `application`               | Use cases (`TemplateExtractionUseCase`, `FeatureGenerationUseCase`), defined as interfaces with default implementations that call the corresponding ports. |
| **Adapters**    | `adapter.cli`               | Argument parsing, command dispatch, the interactive session, text reports and the `main` entry point.    |
|                 | `adapter.analysis`          | Discovery of reference features on disk and the extraction engine.                                      |
|                 | `adapter.dsl.yaml`          | Strict YAML serialization and deserialization of templates based on Jackson.                             |
|                 | `adapter.generation`        | Placeholder resolution, rendering of the structural model into Kotlin code, and syntax verification of the result. |
|                 | `adapter.io`                | Atomic writing of a generation plan to disk.                                                             |
|                 | `adapter.kotlin`            | A thin wrapper around the PSI parser and the lexer of the Kotlin compiler.                               |

The composition root is [`Main.kt`](src/main/kotlin/com/danylom73/adapter/cli/Main.kt). The object graph is assembled
manually, without a dependency injection framework, because the graph is small and its explicit construction keeps all
dependencies transparent.

### Project structure

```
FeatureCreator/
├── build.gradle.kts                  # Kotlin JVM and application plugins, dependencies, toolchain
├── settings.gradle.kts               # Foojay toolchain resolver
├── gradle/wrapper/                   # Gradle 9.6 wrapper
└── src/main/kotlin/com/danylom73/
    ├── domain/
    │   ├── model/                    # FeatureSpec, KotlinFileSpec, References, TemplateExtraction, GenerationPlan
    │   ├── port/                     # FeaturePorts.kt
    │   └── service/                  # FeatureSpecValidator, FeatureTemplateEngine, KotlinStructureValidator
    ├── application/                  # TemplateExtractionUseCase, FeatureGenerationUseCase
    └── adapter/
        ├── cli/                      # Main, CliApplication, CliCommand, CliTerminal, InteractiveSession, report/
        ├── analysis/                 # KotlinReferenceDiscovery
        │   └── extraction/           # KotlinTemplateExtractor, Generalizer, ReferenceIntegrity, Naming,
        │                             # Alignment, CodeText, TemplateModel, Findings
        ├── dsl/yaml/                 # JacksonYamlFeatureSpecCodec
        ├── generation/               # KotlinFeatureGenerator, KotlinStructureRenderer
        ├── io/                       # AtomicFeatureWriter
        └── kotlin/                   # KotlinParser, KotlinIndent
```

### Extraction pipeline

![Extraction pipeline](img/eng/extract-flow.png)

1. **Parsing.** Each file of the reference features is parsed into a syntax tree by the embedded Kotlin compiler. Files
   with syntax errors are skipped with a warning.
2. **Name learning.** The stem of each feature name, for example `MyFeature` in `MyFeatureViewModel`, is derived from
   the names of declarations and files. All of its occurrences in code, paths and packages are replaced with
   placeholders of the corresponding form.
3. **File alignment.** Files of different features are matched by their normalized names. Only files that a sufficient
   number of features contain are included in the template.
4. **Generalization.** Declarations, parameters, annotations and statements are matched across the features and merged
   by majority vote. Code that differs between the features becomes a slot.
5. **Reference consistency.** Common code that refers to declarations absent from the template is removed. The
   procedure is repeated until the template is internally consistent.
6. **Per-file verification.** Each template file is generated on a trial basis with sample values. Files that would
   produce invalid Kotlin code are excluded with a warning.
7. **Requirements and imports.** Declarations named after the feature that the template does not create (for example,
   string resources) are recorded in the report as requirements for the target project. Imports are rebuilt from the
   names that are actually used.
8. **Self-check.** The complete template is generated with sample values and verified again. The template is written
   to a file only if this check succeeds, whereas the report is printed in either case.

Identical input always produces an identical template, byte for byte.

### Generation pipeline

![Generation pipeline](img/eng/generate-flow.png)

1. **Template decoding.** The YAML file is parsed strictly into the template structure. Unknown and duplicate keys are
   treated as errors.
2. **Template validation.** The format version, file paths, placeholders and declaration structure are validated.
3. **Value validation.** The feature name must be in UpperCamelCase, and the package name must be valid. All required
   variables must also have values.
4. **Placeholder resolution.** Placeholders in paths and code are replaced with the values of the variables in the
   required form.
5. **Structure validation.** The resulting declarations are checked for valid identifiers and the absence of
   duplicates.
6. **Code rendering.** The structure is converted into formatted Kotlin code with sorted imports. Slots are rendered as
   empty bodies, `{}` or `= TODO()`.
7. **Syntax verification.** The generated code is parsed by the Kotlin compiler. Any syntax error stops generation.

The result is the **generation plan**: the list of files of the new feature together with their contents. Without
`--write`, a **preview** is performed, and the plan is only displayed. With `--write`, **file writing** is performed:
the files are created in a hidden staging directory and moved into place atomically, so existing files are never
overwritten and a failure never leaves a partially written feature.

### Design principles and decisions

- **Dependency inversion.** Use cases depend on domain ports, which are implemented by adapters. The extraction
  algorithm, the YAML library or the output target can therefore be replaced without changes to the domain.
- **Structure instead of text.** Spec v3 stores declarations rather than raw source code. Consequently, every field can
  be validated, placeholders can be verified before generation, and the formatting of the output is consistent. For
  this reason, the earlier text-based versions of the format were replaced.
- **Evidence-based decisions.** No element is inferred without evidence. An element is retained only if a sufficient
  number of reference features agree on it. All other elements are reported together with their location and the
  reason for their exclusion.
- **Verification before writing.** Both extraction and generation parse their own output with the parser of the Kotlin
  compiler.
- **Determinism.** A stable order is used throughout: sorted paths and imports and a fixed alignment order. Templates
  can therefore be stored under version control and reviewed as ordinary diffs.
- **Minimal dependencies.** Argument parsing and dependency wiring are implemented without frameworks. As a result, the
  behaviour of the tool remains explicit, and no unnecessary libraries are added to the project.

## Technology stack

| Technology                                                                                       | Version | Purpose                                                                                    |
|--------------------------------------------------------------------------------------------------|---------|--------------------------------------------------------------------------------------------|
| [Kotlin](https://kotlinlang.org/) (JVM)                                                          | 2.4.10  | Implementation language.                                                                   |
| JDK toolchain                                                                                    | 23      | Compilation target and runtime environment (Java 23 or later is required at run time).    |
| [Gradle](https://gradle.org/) with Kotlin DSL                                                    | 9.6.0   | Build system, `application` plugin (`run`, `installDist`, `distZip`), wrapper.             |
| [`kotlin-compiler-embeddable`](https://kotlinlang.org/docs/)                                     | 2.4.10  | `KotlinCoreEnvironment`, `KtPsiFactory` (PSI parsing), `KotlinLexer` (tokens, indentation). |
| [Jackson](https://github.com/FasterXML/jackson) `dataformat-yaml` and `module-kotlin`            | 2.22.2  | Strict reading and writing of templates in YAML (based on SnakeYAML).                      |

## Limitations

- Only Kotlin sources (`.kt`) are analysed. Java files, XML resources, Gradle files and assets are not included in
  templates. Resources required by the generated code are listed in the *To provide in the target project* section of
  the report.
- At least two reference features are required to distinguish conventions from feature-specific code.
- The analysis is syntactic and does not include type resolution. The generated code is therefore guaranteed to be
  syntactically valid, but the tool does not verify that it compiles together with the target project.
- Comments and the original formatting of the reference features are not preserved. The output is formatted by the
  renderer.
- The following constructs are reported as warnings and are not included in templates: secondary constructors, enum
  entries with bodies, properties with custom setter bodies, and getters with block bodies.
- A generated feature is always created in a new directory. Adding files to an existing feature is not supported.

## License

FeatureCreator is distributed under the MIT License. The full text is in the [LICENSE](LICENSE) file.

The release archive also contains third-party libraries, including the Kotlin compiler, kotlinx.coroutines, Jackson
and SnakeYAML. They are distributed under their own licenses, which for all of them is the Apache License 2.0.
