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
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.ToolProvider;

import com.netflix.tools.jist.Jist;
import com.netflix.tools.json.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonOutputTest {
    @Test
    void successfulSearchReportsItsExitCode() {
        var result = run("--source", "none", "java.lang.String.length");

        assertEquals(0, result.code(), result.error());
        assertEquals("", result.error());
        var output = Json.parse(result.output());
        assertEquals("jist", output.get("format").asString());
        assertEquals(1, output.get("version").asInt());
        assertEquals(0, output.get("exitCode").asInt());
        assertTrue(output.get("diagnostics").asList().isEmpty());
        assertFalse(output.get("results").asList().isEmpty());
    }

    @Test
    void attachedSystemSourceRetainsModuleIdentity(@TempDir Path directory) throws Exception {
        var sources = directory.resolve("sources.zip");
        try (var output = new java.util.jar.JarOutputStream(Files.newOutputStream(sources))) {
            for (var entry : List.of("java.base/module-info.java", "java.base/java/lang/String.java")) {
                output.putNextEntry(new java.util.jar.JarEntry(entry));
                output.write((entry.endsWith("module-info.java") ? "module java.base {}\n"
                        : "package java.lang;\npublic final class String {}\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        for (var kind : List.of("module", "type")) {
            var target = kind.equals("module") ? "java.base" : "java.lang.String";
            var result = run("--source-path", sources.toString(), "--kind", kind, "--source", "unit", "--show-origin", target);
            assertEquals(0, result.code(), result.error());
            assertEquals("", result.error());
            var rows = Json.parse(result.output()).get("results").asList();
            assertFalse(rows.isEmpty());
            for (var row : rows) {
                var origin = row.get("origin");
                assertEquals("system", origin.get("kind").asString());
                assertEquals("java.base", origin.get("module").asString());
                assertEquals(Path.of(System.getProperty("java.home")).toAbsolutePath().normalize().toString(), origin.get("system").asString());
                assertTrue(origin.get("location").asString().contains("sources.zip!/"), result.output());
                assertTrue(origin.get("resource").asString().endsWith(".class"));
                var prefix = "java.base@" + origin.get("version").asString() + (kind.equals("module") ? "(" : "/");
                assertTrue(row.get("text").asString().startsWith(prefix), result.output());
            }
        }
    }

    @Test
    void sourcePayloadOmitsRenderedPrefixes(@TempDir Path directory) throws Exception {
        var source = directory.resolve("Example.java");
        var lines = List.of("package example;", "", "public class Example {", "    public int answer() { return 42; }", "}");
        Files.writeString(source, String.join("\n", lines) + "\n");
        var result = run("--context", "unit", source.toString());
        assertEquals(0, result.code(), result.error());
        var rows = Json.parse(result.output()).get("results").asList();
        assertEquals(lines, rows.stream().map(row -> row.get("content").asString()).toList());
        assertTrue(rows.stream().allMatch(row -> row.tryGet("text").isPresent()), result.output());
    }

    @Test
    void sourceLocationIsIndependentOfSourceContents(@TempDir Path directory) throws Exception {
        var source = directory.resolve("Example.java");
        var lines = List.of(
                "package example;",
                "public class Example {",
                "    public String description(boolean present) {",
                "        return present ? name(): null;",
                "    }",
                "    String name() { return \"other.Unit(Other.java:17): text\"; }",
                "}");
        Files.writeString(source, String.join("\n", lines) + "\n");

        var result = run("--context", "unit", source.toString());
        assertEquals(0, result.code(), result.error());
        var rows = Json.parse(result.output()).get("results").asList();
        assertEquals(lines.size(), rows.size(), result.output());
        for (int index = 0; index < lines.size(); index++) {
            var row = rows.get(index);
            assertEquals("example.Example", row.get("unit").asString(), result.output());
            assertEquals(index + 1, row.get("origin").get("line").asInt(), result.output());
            assertEquals(lines.get(index), row.get("content").asString(), result.output());
        }
    }

    @Test
    void callEndpointsAreStructuredAndDoNotLeakIntoSourceRows(@TempDir Path directory) throws Exception {
        var source = directory.resolve("example/Caller.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package example;
                public class Caller {
                    public java.time.Clock clock() {
                        return java.time.Clock.systemUTC();
                    }
                }
                """);
        var result = run("--source-path", directory.toString(), "--exclude-system-modules",
                "--callers", "java.time.Clock.systemUTC", "--context", "definition");
        assertEquals(0, result.code(), result.error());
        var rows = Json.parse(result.output()).get("results").asList();
        var calls = rows.stream().filter(row -> row.tryGet("caller").isPresent()).toList();
        assertEquals(1, calls.size(), result.output());
        assertEquals("example.Caller.clock()", calls.getFirst().get("caller").asString());
        assertEquals("java.time.Clock.systemUTC()", calls.getFirst().get("callee").asString());
        assertTrue(rows.stream().anyMatch(row -> row.get("content").asString().contains("return java.time.Clock.systemUTC();")
                && row.tryGet("caller").isEmpty()), result.output());
    }

    @ParameterizedTest
    @ValueSource(strings = {"signature", "doc", "definition", "symbol", "type", "unit", "body"})
    void sourceContextIdentifiesSelectedNestedOverloads(String scope, @TempDir Path directory) throws Exception {
        var source = directory.resolve("Outer.java");
        var lines = List.of(
                "package example;",
                "public class Outer {",
                "    public static class Inner {",
                "        /** Run without input. */",
                "        public void run() {",
                "            helper();",
                "        }",
                "        /** Run with input. */",
                "        public void run(String value) {",
                "            helper();",
                "        }",
                "        private void helper() {}",
                "    }",
                "}");
        Files.writeString(source, String.join("\n", lines) + "\n");
        var classes = Files.createDirectory(directory.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-g", "-d", classes.toString(), source.toString()));
        var archive = directory.resolve("sources.zip");
        try (var fileSystem = FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            var attached = fileSystem.getPath("/example/Outer.java");
            Files.createDirectories(attached.getParent());
            Files.copy(source, attached);
        }

        for (boolean compiled : List.of(false, true)) {
            if (!compiled && scope.equals("body")) continue;
            var arguments = new ArrayList<>(List.of("--no-heading", "--kind", "method", "--context", scope));
            if (compiled) {
                arguments.addAll(List.of("--class-path", classes.toString(), "--source-path", archive.toString(),
                        "example.Outer.Inner.run"));
            } else {
                arguments.add(source + ".Inner.run");
            }
            var result = run(arguments.toArray(String[]::new));
            assertEquals(0, result.code(), result.error());
            assertEquals("", result.error());
            var rows = Json.parse(result.output()).get("results").asList();
            var declarations = rows.stream().flatMap(row -> row.tryGet("declarations").stream())
                    .flatMap(value -> value.asList().stream()).toList();
            assertEquals(2, declarations.size(), result.output());
            var sourceInfo = rows.getFirst().get("source");
            assertEquals(lines.size(), sourceInfo.get("lineCount").asInt());
            assertEquals(rows.getFirst().get("origin").get("location").asString(), sourceInfo.get("location").asString());
            int firstLine = rows.getFirst().get("origin").get("line").asInt();
            assertEquals(firstLine, sourceInfo.get("range").get("startLine").asInt());
            assertEquals(firstLine, sourceInfo.get("range").get("endLine").asInt());
            assertEquals(List.of("example.Outer.Inner.run()", "example.Outer.Inner.run(String)"),
                    declarations.stream().map(value -> value.get("symbol").asString()).toList());
            for (int index = 0; index < declarations.size(); index++) {
                var declaration = declarations.get(index);
                assertEquals("method", declaration.get("kind").asString());
                assertEquals(5 + index * 4, declaration.get("range").get(0).asInt());
                assertEquals(7 + index * 4, declaration.get("range").get(1).asInt());
            }
            assertTrue(rows.stream().allMatch(row -> row.get("unit").asString().equals("example.Outer")), result.output());
            assertEquals(rows.size(), rows.stream().map(row -> row.get("origin").get("line").asInt()).distinct().count(), result.output());
            if (scope.equals("unit")) {
                assertEquals(lines, rows.stream().map(row -> row.get("content").asString()).toList());
            }
            var plain = run(false, arguments.toArray(String[]::new));
            assertEquals(0, plain.code(), plain.error());
            assertEquals(plain.output(), rows.stream().map(row -> row.get("text").asString() + "\n")
                    .collect(java.util.stream.Collectors.joining()), result.output());
        }
    }

    @Test
    void declarationIdentityIsIndependentOfHierarchySourceDepth(@TempDir Path directory) throws Exception {
        var api = directory.resolve("Api.java");
        Files.writeString(api, "package example; public interface Api { void run(java.util.List<String> values); }\n");
        var source = directory.resolve("Outer.java");
        Files.writeString(source, """
                package example;
                import java.util.List;
                public class Outer {
                    public static class Inner implements Api {
                        public void run(List<String> values) {}
                    }
                }
                """);
        var classes = Files.createDirectory(directory.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-g", "-d", classes.toString(), api.toString(), source.toString()));
        var archive = directory.resolve("sources.zip");
        try (var fileSystem = FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            Files.createDirectories(fileSystem.getPath("/example"));
            for (var file : List.of(api, source)) {
                Files.copy(file, fileSystem.getPath("/example/" + file.getFileName()));
            }
        }
        for (var scope : List.of("signature", "doc", "definition", "symbol", "type", "unit", "body")) {
            var result = run("--class-path", classes.toString(), "--source-path", archive.toString(),
                    "--exclude-system-modules", "--overrides", "example.Api.run", "--context", scope);
            assertEquals(0, result.code(), result.error());
            assertEquals("", result.error());
            var declarations = Json.parse(result.output()).get("results").asList().stream()
                    .flatMap(row -> row.tryGet("declarations").stream()).flatMap(value -> value.asList().stream()).toList();
            assertEquals(1, declarations.size(), result.output());
            var declaration = declarations.getFirst();
            assertEquals("example.Outer.Inner.run(List<String>)", declaration.get("symbol").asString(), scope);
            assertEquals("method", declaration.get("kind").asString());
            assertEquals(5, declaration.get("range").get(0).asInt());
            assertEquals(5, declaration.get("range").get(1).asInt());
        }
    }

    @Test
    void declarationMetadataTracksEachCompilationUnit(@TempDir Path directory) throws Exception {
        var sources = Files.createDirectories(directory.resolve("example"));
        for (var name : List.of("First", "Second")) {
            Files.writeString(sources.resolve(name + ".java"), "package example;\npublic class " + name
                    + " {\n    public void run() {}\n" + (name.equals("Second") ? "    void helper() {}\n" : "") + "}\n");
        }
        var result = run("--source-path", directory.toString(), "--exclude-system-modules",
                "--kind", "method", "-e", "^run$", "--context", "unit");
        assertEquals(0, result.code(), result.error());
        var rows = Json.parse(result.output()).get("results").asList();
        var selected = rows.stream().filter(row -> row.tryGet("declarations").isPresent()).toList();
        assertEquals(2, selected.size(), result.output());
        for (var row : selected) {
            var declarations = row.get("declarations").asList();
            assertEquals(1, declarations.size(), result.output());
            assertEquals(row.get("unit").asString() + ".run()", declarations.getFirst().get("symbol").asString());
            assertEquals(row.get("unit").asString().equals("example.First") ? 4 : 5,
                    row.get("source").get("lineCount").asInt());
            assertEquals(row.get("origin").get("location").asString(), row.get("source").get("location").asString());
            assertEquals(3, declarations.getFirst().get("range").get(0).asInt());
            assertEquals(3, declarations.getFirst().get("range").get(1).asInt());
        }
    }

    @Test
    void missingTargetsHaveDistinctDiagnostics() {
        for (var arguments : List.of(
                List.of("missing.Type"),
                List.of("MissingType"),
                List.of("missing/Type.java"),
                List.of("--referenced-types", "missing/Type.class"),
                List.of("--callers", "missing.Type.method"),
                List.of("--supertypes", "missing.Type"),
                List.of("--subtypes", "missing.Type"),
                List.of("--overrides", "java.lang.String.missing"),
                List.of("--usages", "java.lang.String.missing"))) {
            var result = run(arguments.toArray(String[]::new));

            assertFailure(result, 1, "not_found");
            assertTrue(Json.parse(result.output()).get("results").asList().isEmpty(), result.output());
        }
    }

    @Test
    void invalidQueriesAreNotReportedAsMissingTargets() {
        var result = run("--direct", "java.lang.String");

        assertFailure(result, 1, "error");
        assertEquals("Error: --direct requires a relationship selection\n", result.error());
    }

    @Test
    void emptySearchIsSuccessful() {
        var result = run("--exclude-system-modules", "--callers", "java.lang.String.length");

        assertEquals(0, result.code(), result.error());
        var output = Json.parse(result.output());
        assertEquals(0, output.get("exitCode").asInt());
        assertTrue(output.get("results").asList().isEmpty());
        assertTrue(output.get("diagnostics").asList().isEmpty());
    }

    @Test
    void resolutionFailuresAreNotReportedAsMissingTargets() {
        var result = run("--add-modules", "missing.module", "java.lang.String");

        assertFailure(result, 1, "error");
        assertTrue(result.error().contains("Cannot resolve modules"), result.error());
    }

    @Test
    void unexpectedExceptionsAreIncludedWithoutReplacingTheStackTrace(@TempDir Path directory) throws Exception {
        var file = directory.resolve("Broken.class");
        Files.writeString(file, "not a ClassFile");

        var result = run(file.toString());

        assertEquals(2, result.code(), result.error());
        var output = Json.parse(result.output());
        assertEquals(2, output.get("exitCode").asInt());
        var diagnostic = output.get("diagnostics").asList().getFirst();
        assertEquals("error", diagnostic.get("kind").asString());
        assertTrue(result.error().startsWith(diagnostic.get("message").asString() + "\n"), result.error());
        assertTrue(result.error().contains("\tat "), result.error());
    }

    @Test
    void unreadableArchivesReportSearchErrors(@TempDir Path directory) throws Exception {
        var archive = directory.resolve("broken\"archive.jar");
        Files.writeString(archive, "not an archive");

        var result = run("--class-path", archive.toString(), "--source", "none", "example.Type");

        assertFailure(result, 2, "error");
        assertTrue(result.error().contains(archive.toString()), result.error());
    }

    @Test
    void missingDependenciesAreNotReportedAsMissingTargets(@TempDir Path directory) throws Exception {
        var factory = directory.resolve("Factory.java");
        Files.writeString(factory, """
                package optional;
                public class Factory {
                    public static java.time.Clock systemUTC() { return null; }
                }
                """);
        var caller = directory.resolve("Caller.java");
        Files.writeString(caller, """
                package example;
                public class Caller {
                    public java.time.Clock clock() { return optional.Factory.systemUTC(); }
                }
                """);
        var classes = Files.createDirectories(directory.resolve("classes"));
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            assertTrue(compiler.getTask(null, manager, null, List.of("-g", "-d", classes.toString()), null,
                    manager.getJavaFileObjects(factory, caller)).call());
        }
        Files.delete(classes.resolve("optional/Factory.class"));

        var result = run("--class-path", classes.toString(), "--exclude-system-modules",
                "--callers", "java.time.Clock.systemUTC");

        assertFailure(result, 1, "error");
        assertTrue(result.error().contains("optional.Factory"), result.error());
    }

    @Test
    void searchFailuresPreserveAlreadyEmittedResults(@TempDir Path directory) throws Exception {
        var caller = directory.resolve("Caller.java");
        Files.writeString(caller, """
                package example;
                public class Caller {
                    public java.time.Clock clock() { return java.time.Clock.systemUTC(); }
                }
                """);
        var classes = Files.createDirectories(directory.resolve("classes"));
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            assertTrue(compiler.getTask(null, manager, null, List.of("-g", "-d", classes.toString()), null,
                    manager.getJavaFileObjects(caller)).call());
        }
        var sources = Files.createDirectories(directory.resolve("src/example"));
        Files.writeString(sources.resolve("Broken.java"), """
                package example;
                class Broken {
                    Missing value;
                    java.time.Clock clock() { return java.time.Clock.systemUTC(); }
                }
                """);

        var result = run("--class-path", classes.toString(), "--source-path", directory.resolve("src").toString(),
                "--exclude-system-modules", "--callers", "java.time.Clock.systemUTC");

        assertFailure(result, 2, "error");
        var rows = Json.parse(result.output()).get("results").asList();
        assertEquals(1, rows.size(), result.output());
        assertTrue(rows.getFirst().get("text").asString().contains(
                "example.Caller.clock() -> java.time.Clock.systemUTC()"), result.output());
    }

    private static void assertFailure(Result result, int exitCode, String kind) {
        assertEquals(exitCode, result.code(), result.error());
        var output = Json.parse(result.output());
        assertEquals(exitCode, output.get("exitCode").asInt());
        var diagnostics = output.get("diagnostics").asList();
        assertEquals(1, diagnostics.size(), result.output());
        var diagnostic = diagnostics.getFirst();
        assertEquals(kind, diagnostic.get("kind").asString());
        assertEquals("Error: " + diagnostic.get("message").asString() + "\n", result.error());
    }

    private static Result run(String... arguments) {
        return run(true, arguments);
    }

    private static Result run(boolean json, String... arguments) {
        var options = new ArrayList<>(List.of("--limit-modules", "java.base"));
        if (json) options.addAll(List.of("--format", "json"));
        options.addAll(List.of(arguments));
        var output = new StringWriter();
        var error = new StringWriter();
        int code = new Jist().run(new PrintWriter(output), new PrintWriter(error), options.toArray(String[]::new));
        return new Result(code, output.toString(), error.toString());
    }

    private record Result(int code, String output, String error) {}
}
