# NullGuard for Gradle

Use release `2.0.1` from Maven Central. The integration resolves the CLI
and its runtime dependencies separately. An authenticated GitHub Packages mirror
of `2.0.0` is also available; see [registry setup](../docs/github-packages.md).

## Install from Maven Central

Use **plugin ID `com.arinits.nullguard`, version `2.0.1`** in your Java
project's `plugins` block. It is a build tool; no application `implementation`
dependency is needed. Gradle resolves the marker
`com.arinits.nullguard:com.arinits.nullguard.gradle.plugin:2.0.1` automatically,
then the plugin resolves `com.arinits.nullguard:nullguard-cli:2.0.1` separately.
Both plugin resolution and tool dependency resolution need Maven Central.

Merge Maven Central into plugin resolution in `settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
}
```

Then in `build.gradle.kts`:

```kotlin
plugins {
    java
    id("com.arinits.nullguard") version "2.0.1"
}
repositories { mavenCentral() }
nullguard {
    failBuild.set(false)
    failThreshold.set("HIGH")
}
```

Groovy equivalents (`settings.gradle`, then `build.gradle`):

```groovy
pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
}
```

```groovy
plugins {
    id 'java'
    id 'com.arinits.nullguard' version '2.0.1'
}
repositories { mavenCentral() }
nullguard {
    failBuild.set(false)
    failThreshold.set('HIGH')
}
```

Run `./gradlew nullguard`. No Maven installation, CLI download, local repository
or NullGuard checkout is needed. This release is published to
Maven Central, not the Gradle Plugin Portal, so the pluginManagement repository
entry is required.

Open `build/reports/nullguard/nullguard-dashboard-latest.html`. The integration
creates a searchable offline HTML report from the CLI JSON; JSON and SARIF are
in the same directory. Use Java 21 or newer to run the analyzer. Existing Java-library/Spring Boot
plugins can supply the Java source sets; do not apply Java twice. Kotlin sources
are not analyzed by this integration.

## Development/composite builds

The source project currently uses version `2.0.1`; unreleased source changes are
not part of the published release artifacts. To test development changes locally, run
`mvn install` at the repository root first to install the matching CLI. Add
`mavenLocal()` to the consuming project's dependency repositories so it can resolve
that CLI. For this source integration build, replace the settings plugin repository
block with `pluginManagement { includeBuild("/path/to/null-guard/nullguard-gradle-plugin") }`
and omit the version in the plugins DSL. Alternatively, run `./gradlew publishToMavenLocal`
in the integration directory and configure `mavenLocal()` for plugin resolution.

## Configuration

Building the current source checkout requires JDK 25. The published 2.0.1
analyzer can run on Java 21 or newer. For this source build, configure the
`nullguard` task with a Java 25 or newer toolchain. The published 2.0.1 plugin
inherits the application's Java toolchain, so configure the task's
`javaLauncher` explicitly when the application uses Java 17.

```kotlin
tasks.named<JavaExec>("nullguard") {
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(25))
    })
}
```

| Option | Default | Purpose |
| --- | --- | --- |
| `toolVersion` | `2.0.1` | CLI artifact version to resolve |
| `failBuild` | `false` | Enable the hotspot build gate |
| `failThreshold` | `CRITICAL` | LOW, MEDIUM/MODERATE, HIGH, CRITICAL |
| `baseline` | unset | Reviewed gate IDs in a version 1 JSON baseline (source build) |
| `failOnApiCve` | `false` | Gate reviewed affected methods on endpoint paths (source build) |
| `failOnIncomplete` | `false` | Fail when Java source analysis is incomplete or missing (source build) |
| `runOnCheck` | `false` | Include analysis in `check` |
| `reportDirectory` | `build/reports/nullguard` | Per-project report location |
| `excludes` | empty | Ant patterns relative to Java source roots |
| `maxHeapSize` | `2g` | Analyzer JVM heap limit |

Kotlin DSL example:

```kotlin
nullguard {
    runOnCheck.set(true)
    failBuild.set(false) // Review findings before opting into enforcement.
    excludes.addAll("**/generated/**", "**/legacy/**")
    maxHeapSize.set("2g")
    reportDirectory.set(layout.buildDirectory.dir("reports/nullguard"))
}
```

Report-only mode suppresses hotspot policy failures, not analysis errors. The
hotspot gate does not fail on every individual null warning. An A grade or an
empty hotspot list does not establish that every method is null-safe.

`nullguardTool` resolves the normal CLI JAR and its runtime dependencies.
Gradle caches each dependency separately, allowing reuse between versions and
projects. The development analyzer no longer includes Maven runtime libraries. Application compile
dependencies are passed separately through `--classpath`. No Maven installation
or global CLI JAR is needed in consuming projects.

## Multiple roots and generated sources

Since release 2.0.1, main Java sources are analyzed **in place**.
The CLI receives the original project directory and a small
`build/tmp/nullguard/source-manifest.properties` file containing selected source
paths and source roots. No Java source contents are copied. Exclusions are applied
before that list is written, and reports link to the original files. Multiple roots
retain their own paths, including generated source folders outside the project.

Use CLI and Gradle plugin 2.0.1 together. Published 2.0.0 still uses source staging. Existing old `build/tmp/nullguard/sources` folders are not
used by 2.0.1 and may be removed as ordinary build output.

To try this with an existing service without editing its build file, first build
this checkout's CLI with `mvn -pl nullguard-cli -am package`, then run in the service:

```sh
./gradlew -Dnullguard.checkout=/path/to/null-guard \
  -I /path/to/null-guard/nullguard-gradle-plugin/scripts/development-runtime.gradle nullguard
```

That development helper selects both the local plugin and its matching standalone
CLI. The analyzer logs the original service directory as `Source path`; only the
source-path manifest and analysis reports are generated under `build/`.


Custom source roots declared in `sourceSets.main.java` are picked up automatically.
For a separate generator, wire its task explicitly and add its file tree:

```kotlin
tasks.named<com.arinits.nullguard.gradle.NullGuardTask>("nullguard") {
    dependsOn("generateJava")
    sourceFiles.from(fileTree(layout.buildDirectory.dir("generated/custom-java")))
    sourceRoots.from(layout.buildDirectory.dir("generated/custom-java"))
}
```

No main Java inputs means `NO-SOURCE`. Generated sources requiring annotation
processing are not automatically produced by this task; run/wire their generator.
The task does not compile the current application. Compile dependencies on other
Gradle projects retain their normal Gradle build dependencies.

## Multi-project builds

Apply the plugin to each Java subproject you want analyzed, with repositories
available through your normal project/settings repository configuration.

```sh
./gradlew :access-core:nullguard
./gradlew nullguard
```

The first command analyzes one subproject. Gradle's unqualified task selection
runs matching `nullguard` tasks across subprojects. Reports remain per project;
this version does not produce a combined cross-module graph or dashboard.

## Try a locally built analyzer

Run `mvn clean install` in NullGuard, make `mavenLocal()` available in the consuming
build and select the locally built analyzer version with `toolVersion`. Prefer
immutable Central releases for shared CI.

## Build and release the integration

```sh
cd nullguard-gradle-plugin
./gradlew check
./gradlew publishToMavenLocal
```

Local publication includes the implementation JAR and Gradle plugin marker.
It does not publish to Maven Central or the Gradle Plugin Portal. The Central release workflow separately stages and signs these Gradle publications
with `-PcentralRelease`, then bundles them with the Maven reactor publications.
The integration is an independent Gradle build; Maven's reactor does not build it.

Reports contain timestamps and absolute source URIs, so remote build caching is
disabled. Gradle input/output tracking and configuration-cache reuse are supported.

## Verification and product follow-ups

Functional tests cover Groovy and Kotlin DSL, multiple roots, exclusions, compile
classpath forwarding, original source paths across multiple roots, per-subproject reports, no-source projects,
opt-in check wiring, policy failure propagation and configuration-cache reuse.
An integration test resolves the published 1.0.0 CLI from Maven Central and checks
that a seeded null dereference appears in SARIF. An HTML test covers unsafe
finding text without relying on a browser or remote assets.

Useful next capabilities, separate from this implementation:

- Baselines and explicit suppressions so teams can focus on new findings.
- Pull request annotations derived from SARIF, with confidence and source evidence.
- A combined multi-module report and source-root mapping for editor links.
- Gradle Plugin Portal discovery in addition to Maven Central installation.
- Kotlin-source analysis only after dedicated parser and semantic support exists.

Verified locally on JDK 17 with Gradle 8.14.4 and 9.7.1: all 8 tests pass,
including plugin validation. A separate Spring Boot REST guide Gradle project
also analyzed successfully (5 modeled methods, 2 findings using analyzer 1.0.0),
with JSON/SARIF/HTML output. The local Maven plugin marker/implementation can be
consumed through the normal versioned plugins DSL without a composite build.
CI additionally checks JDK 17/21 against both Gradle versions.

## SpotBugs fails with `NoClassDefFoundError: org/apache/commons/lang3/Strings`

Application dependency management can affect the published 2.0.0 plugin's
`nullguardTool` configuration. For example, Spring's dependency-management plugin
can downgrade the Commons Lang version required by SpotBugs/BCEL. This is an
analyzer runtime conflict, not a finding in your application's code.

Release 2.0.1 selects the standalone CLI classifier with transitive
resolution disabled. Its bundled dependencies are isolated from application BOMs.
Upgrade the plugin to 2.0.1 to use this fix; published 2.0.0 remains unchanged.

If you must keep plugin 2.0.0, merge this workaround into `build.gradle.kts`:

```kotlin
configurations.named("nullguardTool") {
    isTransitive = false
    withDependencies {
        clear()
        add(project.dependencies.create(
            "com.arinits.nullguard:nullguard-cli:2.0.1:jar-with-dependencies"
        ))
    }
}
```

Alternatively, with a NullGuard checkout and a CLI built from that checkout, run
without editing the service. This helper now selects the local plugin and CLI
and analyzes original sources directly, removing source staging as well as the
runtime conflict:

```sh
./gradlew -I /path/to/null-guard/nullguard-gradle-plugin/scripts/isolated-runtime.gradle nullguard
```

The workaround changes the analyzer runtime only. Your application's dependencies
and its analysis auxiliary classpath remain unchanged. Do not add scanner runtime
libraries to application `implementation` dependencies to resolve this error.

## Task is UP-TO-DATE and reports are not refreshed

Gradle may skip the published 2.0.1 task when its inputs and outputs are unchanged.
Existing reports remain in `build/reports/nullguard/`, but that invocation does
not update their timestamps or fetch current advisory data.

The development task now always executes, including when configuration cache is
reused. Until that fix is released, add this to the consuming build:

```kotlin
tasks.named("nullguard") {
    outputs.upToDateWhen { false }
}
```

For a single forced refresh without changing the build, use
`./gradlew nullguard --rerun-tasks`. This still analyzes sources directly and
writes reports; it does not execute application tests.
