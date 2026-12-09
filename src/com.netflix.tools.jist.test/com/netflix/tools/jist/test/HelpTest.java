/*
 * Copyright 2026 Netflix, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.netflix.tools.jist.test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import javax.tools.OptionChecker;

import com.netflix.tools.jist.Visibility;
import com.netflix.tools.jist.Jist;
import com.netflix.tools.jist.Options;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpTest {

    @Test
    void implementationPackageIsExportedOnlyToTests() {
        var module = Jist.class.getModule();
        var packageName = Jist.class.getPackageName();

        assertFalse(module.isExported(packageName));
        assertTrue(module.isExported(packageName, getClass().getModule()));
    }

    @Test
    void providerDeclaresItsResolutionProjection() throws Exception {
        try (var input = Jist.class.getModule().getResourceAsStream("META-INF/com.netflix.tools/tools/jist.properties")) {
            assertNotNull(input);
            var properties = new Properties();
            properties.load(input);
            assertEquals(Set.of("type", "options", "compile-time", "warmup"), properties.stringPropertyNames());
            assertEquals("list", properties.getProperty("type"));
            assertEquals(
                    Set.of("module-path", "upgrade-module-path", "patch-module", "module-source-path", "module=list", "add-modules", "release", "enable-preview", "add-exports", "add-reads", "system"),
                    Set.of(properties.getProperty("options").split(",")));
            assertEquals("true", properties.getProperty("compile-time"));
            assertEquals("--aot-warmup", properties.getProperty("warmup"));
        }
    }

    @Test
    void providesDelegatedCompletionThroughTheStandardOptionCheckerConvention() {
        var jist = new Jist();
        var checker = assertInstanceOf(OptionChecker.class, jist);
        var output = new StringWriter();
        var error = new StringWriter();

        assertEquals(0, checker.isSupportedOption("__complete"));
        for (var option : List.of("--context", "-c", "--source", "-s")) {
            assertEquals(1, checker.isSupportedOption(option), option);
        }
        assertEquals(1, checker.isSupportedOption("-classpath"));
        assertEquals(1, checker.isSupportedOption("--visibility"));
        assertEquals(1, checker.isSupportedOption("--format"));
        assertEquals(1, checker.isSupportedOption("-C"));
        assertEquals(0, checker.isSupportedOption("--version"));
        assertEquals(0, checker.isSupportedOption("--exclude-application-classes"));
        assertEquals(0, checker.isSupportedOption("--exclude-system-modules"));
        assertEquals(1, checker.isSupportedOption("--exclude-path"));
        for (var option : List.of("--module-path", "-p", "--upgrade-module-path", "--patch-module",
                "--module-source-path", "--module", "-m", "--add-modules", "--add-reads", "--add-exports",
                "--limit-modules", "--system", "--release")) {
            assertEquals(1, checker.isSupportedOption(option), option);
        }

        int exitCode = jist.run(false, new PrintWriter(output, true), new PrintWriter(error, true), "__complete",
                "--source", "si");

        assertEquals(0, exitCode, error.toString());
        assertEquals(List.of("signature\tShow source context at the selected scope", ":0"),
                output.toString()
                      .lines()
                      .toList());
        assertEquals("", error.toString());
    }

    @Test
    void contextOptionsPreserveScopesTargetsAndLastOptionWins() throws Exception {
        for (var name : List.of("--context", "-c", "--source", "-s")) {
            for (var scope : List.of("none", "body", "signature", "doc", "definition", "symbol", "type", "unit")) {
                for (var arguments : List.of(new String[] {name, scope, "example.Store.save"},
                        new String[] {name + "=" + scope, "example.Store.save"})) {
                    var options = Options.parse(arguments);
                    assertEquals(scope.toUpperCase(java.util.Locale.ROOT), String.valueOf(options.source()));
                    assertEquals("example.Store.save", options.target());
                }
            }
        }
        for (var arguments : List.of(new String[] {"--source", "type", "-c", "unit"},
                new String[] {"--context", "type", "-s", "unit"})) {
            assertEquals("UNIT", String.valueOf(Options.parse(arguments).source()));
        }
    }

    @Test
    void advertisesContextWithoutAdvertisingCompatibilityAliases() {
        var jist = new Jist();
        var output = new StringWriter();
        var error = new StringWriter();
        assertEquals(0, jist.run(false, new PrintWriter(output), new PrintWriter(error), "--help"), error.toString());
        assertTrue(output.toString().contains("-c, --context"), output.toString());
        assertFalse(output.toString().contains("--source <"), output.toString());
        output.getBuffer().setLength(0);
        assertEquals(0, jist.run(false, new PrintWriter(output), new PrintWriter(error), "__complete", "-"), error.toString());
        var names = output.toString().lines().map(line -> line.split("\\t", 2)[0]).toList();
        assertTrue(names.containsAll(List.of("--context", "-c")), output.toString());
        assertFalse(names.contains("--source"), output.toString());
        assertFalse(names.contains("-s"), output.toString());
    }

    @Test
    void completesSymbolOperandsSemantically() {
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output, true), new PrintWriter(error, true), "__complete",
                "--source", "symbol", "Str");

        assertEquals(0, exitCode, error.toString());
        assertTrue(output.toString()
                         .lines()
                         .anyMatch(line -> line.startsWith("java.lang.String\t")),
                output.toString());
        assertEquals("", error.toString());
    }

    @Test
    void conflictingOptionsRetainLastOptionWinsSemantics() throws Exception {
        var options = Options.parse(
                new String[] {"--visibility", "private", "--visibility", "public", "--no-heading", "--heading", "--no-line-number", "--line-number",
                        "--break", "--no-break", "--pretty", "--color", "never"});

        assertEquals(Set.of(Visibility.Level.PRIVATE, Visibility.Level.PUBLIC), options.visibility().levels());
        assertEquals(Boolean.TRUE, options.heading());
        assertTrue(options.lineNumber());
        assertFalse(options.breakMatches());
        assertEquals("NEVER", String.valueOf(options.color()));
    }

    @Test
    void performsAotWarmup() {
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), "--aot-warmup");

        assertEquals(0, exitCode, error.toString());
        assertEquals("", output.toString());
        assertEquals("", error.toString());
    }

    @Test
    void activatesProjectOptionsFromTheInvocationDirectory(@TempDir Path directory) throws Exception {
        Path options = Files.createDirectories(directory.resolve(".java-tool-options"));
        Files.writeString(options.resolve("jist.args"), "--help\n");
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error),
                "--source", "none", "-C", directory.toString());

        assertEquals(0, exitCode, error.toString());
        assertTrue(output.toString().startsWith("Usage: jist "), output.toString());
        assertEquals("jist: picked up options from .java-tool-options/jist.args\n", error.toString());
    }

    @Test
    void activatesProjectOptionsForCompletion(@TempDir Path directory) throws Exception {
        Path options = Files.createDirectories(directory.resolve(".java-tool-options"));
        Files.writeString(options.resolve("jist.args"), "--source\n");
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), directory,
                "__complete", "");

        assertEquals(0, exitCode, error.toString());
        assertTrue(output.toString().contains("none\tShow source context at the selected scope\n"), output.toString());
        assertEquals("jist: picked up options from .java-tool-options/jist.args\n", error.toString());
    }

    @Test
    void ambiguousProjectOptionsSuggestWorkingDirectoryOption(@TempDir Path directory) throws Exception {
        Path options = Files.createDirectories(directory.resolve(".java-tool-options"));
        Files.createDirectories(directory.resolve("app/src/main"));
        Files.createDirectories(directory.resolve("app/src/test"));
        Files.createDirectories(options.resolve("app/src/main"));
        Files.createDirectories(options.resolve("app/src/test"));
        Files.writeString(options.resolve("app/src/main/jist.args"), "main\n");
        Files.writeString(options.resolve("app/src/test/jist.args"), "test\n");
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), directory);

        assertEquals(1, exitCode, error.toString());
        assertEquals("", output.toString());
        assertTrue(error.toString().contains("select one with -C:"), error.toString());
        assertTrue(error.toString().contains("  -C app/src/main"), error.toString());
        assertTrue(error.toString().contains("  -C app/src/test"), error.toString());
    }

    @Test
    void optionsWithMissingValuesReportUsageErrors() {
        for (var option : new String[] {
            "--class-path",
            "-classpath",
            "-cp",
            "--module-path",
            "-p",
            "--upgrade-module-path",
            "--patch-module",
            "--source-path",
            "-sourcepath",
            "--module-source-path",
            "--system",
            "--module",
            "-m",
            "--add-modules",
            "--add-exports",
            "--add-reads",
            "--limit-modules",
            "--visibility",
            "--format",
            "--context",
            "-c",
            "-e",
            "--regexp",
            "--subtypes",
            "--supertypes",
            "--overrides",
            "--release",
            "--module-version",
            "-d"
        }) {
            var output = new StringWriter();
            var error = new StringWriter();

            int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), option);

            assertEquals(1, exitCode, option);
            assertEquals("", output.toString(), option);
            assertEquals("Error: " + option + " requires a value\n", error.toString(), option);
        }
    }

    @Test
    void printsVersion() {
        var output = new StringWriter();
        var error = new StringWriter();
        String version = Jist.class.getModule()
                .getDescriptor()
                .rawVersion()
                .orElse("dev");

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), "--version");

        assertEquals(0, exitCode);
        assertEquals("jist " + version + "\n", output.toString());
        assertEquals("", error.toString());
    }

    @Test
    void helpIsFormattedAndWrittenToStandardOutput() {
        var output = new StringWriter();
        var error = new StringWriter();

        int exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), "--help");

        assertEquals(0, exitCode);
        assertEquals(
                """
                Usage: jist [options] [<symbol|source-or-class-file>]

                Search symbols and semantic relationships in the selected compilation context.

                Input:
                  <symbol|source-or-class-file>           Exact simple name, qualified symbol
                                                            prefix, list-mode wildcard name pattern,
                                                            source file, or class file
                  @<file>                                 Read options from file
                  -C <directory>                          Run in the specified directory
                  -cp, -classpath, --class-path <path>    Where to find unnamed-module classes
                  -p, --module-path <path>                Where to find application modules
                  --upgrade-module-path <path>            Modules replacing system or application modules
                  --patch-module <M=path>                 Patch module classes or sources; repeatable for distinct modules
                  -sourcepath, --source-path <path>       Where to find source files
                                                            (directories and source jars, searched
                                                            in order as with javac)
                  --module-source-path <path>             Sources for multiple modules
                                                            (root, wildcard pattern, or M=path as with javac)

                Module resolution:
                  --system <jdk>|none                     System module location
                                                            (default: running JDK)
                  --exclude-application-classes            Exclude application classes from searches
                  --exclude-system-modules                 Exclude system modules from searches
                  --release <release>                     Use Java SE APIs for resolution and attribution
                                                            (does not select matching JDK source)
                  -m, --module <M,...>                    Selected compilation modules
                  --add-modules <M,...>                   Root modules (default: java.se)
                                                            (also ALL-SYSTEM, ALL-MODULE-PATH)
                  --add-exports <M/P=T>                   Export package P in module M to T
                  --add-reads <M=T>                       Add a read edge from module M to T
                  --limit-modules <M,...>                 Restrict all observable modules

                Visibility:
                  --visibility <visibility>              Include declarations with this visibility;
                                                            repeatable: public, protected, package,
                                                            private, or all

                Search:
                  -e, --regexp <expression>               Search declaration simple names by Java regular expression
                                                            (unanchored; repeatable expressions form a union)
                  -i, --ignore-case                      Ignore case when matching declaration names
                  --exclude-path <path>                   Exclude input paths from searches, not resolution
                                                            (path-separator-delimited, as with --class-path)
                  -k, --kind <kind>                       Include symbols of this kind; repeatable
                                                            for --usages, filter containing declarations
                                                            module, package, type, class, interface,
                                                            enum, record, annotation, method, or field

                Relationships:
                  --referenced-types <target>             List types referenced by a class or source file
                  --usages                                Find semantic usages of a type or member
                  --subtypes <type>                       Find extending or implementing types; repeatable
                  --supertypes <type>                     Find parent types; repeatable
                  --overrides <member>                    Find overriding method declarations; repeatable
                  --callers <type-or-member>              Find calls to selected executables; repeatable
                  --callees <type-or-member>              Find calls from selected executables; repeatable
                  --direct                                Include only direct relationships

                Output:
                  --heading                               Group results under source headings
                  --no-heading                            Keep one complete result per line
                  --color <when>                          Color: auto, always, or never
                  --format <format>                       Output format: text or json
                  --pretty                                Use headings and color
                  -l                                      Print matching symbols only
                  --show-origin                           Show the origin of each result
                  -N, --no-line-number                    Suppress source line numbers
                  --break                                 Separate non-consecutive source matches

                Source context:
                  -c, --context <scope>                   Show source context at the selected scope
                                                            none, body, signature (default), doc,
                                                            definition, symbol, type, or unit
                  -h, -?, --help                          Print this help message
                  --version                               Print version information
                """,
                output.toString());
        assertEquals("", error.toString());
    }
}
