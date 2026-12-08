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
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

import com.netflix.tools.jist.Jist;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UsageSelectionTest {
    private static Path sources;
    private static Path classes;
    private static Path sourceJar;

    @BeforeAll
    static void prepare(@TempDir Path directory) throws Exception {
        sources = Files.createDirectories(directory.resolve("src"));
        classes = Files.createDirectories(directory.resolve("classes"));
        sourceJar = directory.resolve("sources.jar");
        var file = sources.resolve("example/Example.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package example;
                import java.lang.annotation.*;

                @Retention(RetentionPolicy.RUNTIME)
                @Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR,
                         ElementType.FIELD, ElementType.PARAMETER})
                @interface Marker {}

                @Marker
                @interface Composed {}

                @Marker
                class Example {
                    @Marker Object field;
                    Class<?> literal = Marker.class;

                    /** Creates an example. */
                    @Marker
                    Example() {
                        field = new Object();
                    }

                    /** Creates a value. */
                    @Marker
                    Object create(@Marker Object value) {
                        Class<?> annotationClass = Marker.class;
                        return value;
                    }

                    void parameterOnly(@Marker Object value) {
                    }

                    Class<?> referenceOnly() {
                        return Marker.class;
                    }

                    @Composed
                    void composed() {
                    }

                    static class Nested {
                        @Marker
                        void nested() {
                        }
                    }
                }

                @Marker
                interface Contract {
                    @Marker
                    void accept();

                    @Marker
                    void accept(String value);
                }
                """);
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            assertTrue(compiler.getTask(null, manager, null, List.of("-g", "-d", classes.toString()), null,
                    manager.getJavaFileObjects(file)).call());
        }
        try (var jar = new JarOutputStream(Files.newOutputStream(sourceJar))) {
            jar.putNextEntry(new JarEntry("example/Example.java"));
            jar.write(Files.readAllBytes(file));
            jar.closeEntry();
        }
    }

    @Test
    void methodKindSelectsContainingMethodsNotTheTargetKind() {
        var result = run(true, "--kind", "method");
        assertEquals(0, result.exitCode(), result.error());
        assertEquals(List.of(
                "    @Marker",
                "    @Marker",
                "    Object create(@Marker Object value) {",
                "        Class<?> annotationClass = Marker.class;",
                "    void parameterOnly(@Marker Object value) {",
                "        return Marker.class;",
                "        @Marker",
                "    @Marker",
                "    @Marker"), textLines(result.output()));
    }

    @Test
    void concreteTypeKindsAndRepeatedKindsSelectAUnion() {
        var annotations = run(true, "--kind", "annotation");
        var interfaces = run(true, "--kind", "interface");
        var classes = run(true, "--kind", "class");
        var types = run(true, "--kind", "type");
        var fields = run(true, "--kind", "field");
        var union = run(true, "--kind", "type", "--kind", "field");
        for (var result : List.of(annotations, interfaces, classes, types, fields, union)) {
            assertEquals(0, result.exitCode(), result.error());
        }
        assertEquals(List.of("@Marker"), textLines(annotations.output()));
        assertEquals(List.of("@Marker"), textLines(interfaces.output()));
        assertEquals(List.of("@Marker"), textLines(classes.output()));
        assertEquals(3, types.output().lines().count());
        assertEquals(List.of("    @Marker Object field;", "    Class<?> literal = Marker.class;"),
                textLines(fields.output()));
        assertEquals(5, union.output().lines().count());
    }

    @Test
    void signatureContextShowsTheContainingDeclarationWithoutItsBody() {
        var result = run(true, "--kind", "method", "--context", "signature");
        assertEquals(0, result.exitCode(), result.error());
        var text = result.output();
        assertTrue(text.contains("Example() {"), text);
        assertTrue(text.contains("Object create(@Marker Object value) {"), text);
        assertTrue(text.contains("void parameterOnly(@Marker Object value) {"), text);
        assertTrue(text.contains("Class<?> referenceOnly() {"), text);
        assertTrue(text.contains("void nested() {"), text);
        assertTrue(text.contains("void accept();"), text);
        assertTrue(text.contains("void accept(String value);"), text);
        assertFalse(text.contains("return Marker.class;"), text);
        assertFalse(text.contains("return value;"), text);
        assertFalse(text.contains("field = new Object();"), text);
        assertFalse(text.contains("void composed()"), text);
        assertEquals(1, text.lines().filter(line -> line.contains("Object create(")).count(), text);
    }

    @Test
    void documentationContextIncludesJavadocAndTheSignature() {
        var result = run(true, "--kind", "method", "--context", "doc");
        assertEquals(0, result.exitCode(), result.error());
        assertTrue(result.output().contains("/** Creates a value. */"), result.output());
        assertTrue(result.output().contains("/** Creates an example. */"), result.output());
        assertTrue(result.output().contains("Object create(@Marker Object value) {"), result.output());
        assertFalse(result.output().contains("return value;"), result.output());
    }

    @Test
    void methodAndFieldFiltersAlsoWorkForOrdinaryTypesInCompiledInputs() {
        var arguments = new ArrayList<>(List.of("--usages", "--exclude-system-modules", "--class-path",
                classes.toString(), "--kind", "method", "java.lang.Object"));
        var methods = invoke(arguments);
        arguments.set(arguments.indexOf("method"), "field");
        var fields = invoke(arguments);
        assertEquals(0, methods.exitCode(), methods.error());
        assertEquals(0, fields.exitCode(), fields.error());
        assertTrue(methods.output().contains("example.Example.new"), methods.output());
        assertTrue(methods.output().contains("example.Example.create"), methods.output());
        assertFalse(methods.output().contains("example.Example.field"), methods.output());
        assertTrue(fields.output().contains("example.Example.field"), fields.output());
        assertFalse(fields.output().contains("example.Example.create"), fields.output());
    }

    @Test
    void compiledAnnotationsAndParametersParticipateInUsageSearch() {
        var result = run(false, "--kind", "method");
        assertEquals(0, result.exitCode(), result.error());
        for (var symbol : List.of("Example.new", "Example.create", "Example.parameterOnly", "Example.referenceOnly",
                "Example.Nested.nested", "Contract.accept")) {
            assertTrue(result.output().contains("example." + symbol), result.output());
        }
        assertFalse(result.output().contains("example.Example.composed"), result.output());
    }

    @Test
    void archiveSourceShowsEachOverloadedAnnotatedDeclaration() {
        var result = run(false, "--source-path", sourceJar.toString(), "--kind", "method", "--context", "signature");
        assertEquals(0, result.exitCode(), result.error());
        assertTrue(result.output().contains("void accept();"), result.output());
        assertTrue(result.output().contains("void accept(String value);"), result.output());
        assertTrue(result.output().contains("Object create(@Marker Object value) {"), result.output());
        assertFalse(result.output().contains("return value;"), result.output());
    }

    @Test
    void sourceDirectoriesAndArchivesSelectTheSameDeclarations() {
        for (var kind : List.of("method", "field", "type", "annotation", "interface", "class")) {
            for (var scope : List.of("signature", "doc")) {
                var directory = run(true, "--kind", kind, "--context", scope);
                var archive = run(false, "--source-path", sourceJar.toString(), "--kind", kind, "--context", scope);
                assertEquals(0, directory.exitCode(), directory.error());
                assertEquals(0, archive.exitCode(), archive.error());
                assertEquals(textLines(directory.output()).stream().sorted().toList(),
                        textLines(archive.output()).stream().sorted().toList(), kind + "/" + scope);
            }
        }
    }

    @Test
    void annotationReferencesAreReportedWithoutAKindFilter() {
        var result = run(false);
        assertEquals(0, result.exitCode(), result.error());
        assertTrue(result.output().contains("example.Example.parameterOnly"), result.output());
        assertTrue(result.output().contains("example.Contract.accept"), result.output());
        assertTrue(result.output().contains("example.Composed"), result.output());
    }

    @Test
    void sourceOnlyAnnotationsUseTheSameKindAndContextOptions(@TempDir Path directory) throws Exception {
        var source = directory.resolve("example/Marker.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package example;
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.SOURCE)
                @interface Marker {}
                class Example {
                    @Marker
                    void method() {
                        System.out.println("body");
                    }
                }
                """);
        var result = invoke(List.of("--usages", "--exclude-system-modules", "--class-path", directory.resolve("empty").toString(),
                "--source-path", directory.toString(), "--kind", "method", "--context", "signature", "example.Marker"));
        assertEquals(0, result.exitCode(), result.error());
        assertEquals(List.of("    @Marker", "    void method() {"), textLines(result.output()));
    }

    @Test
    void compiledUsageMetadataIncludesAnnotationValuesAndTypeAnnotations(@TempDir Path directory) throws Exception {
        var source = directory.resolve("Declarations.java");
        var output = Files.createDirectories(directory.resolve("classes"));
        Files.writeString(source, """
                package metadata;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @interface Tag {
                    Class<?>[] types() default {Referenced.class};
                    Mode mode() default Mode.ON;
                    Nested nested() default @Nested(Referenced.class);
                }
                @interface Nested { Class<?> value(); }
                @Retention(RetentionPolicy.CLASS)
                @Target(ElementType.TYPE_USE)
                @interface Qualifier {}
                class Referenced {}
                enum Mode { ON }
                class Consumer {
                    @Tag(types = {Referenced.class}, mode = Mode.ON, nested = @Nested(Referenced.class))
                    @Qualifier Object method(@Tag Object parameter) { return parameter; }
                }
                """);
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            assertTrue(compiler.getTask(null, manager, null, List.of("-d", output.toString()), null,
                    manager.getJavaFileObjects(source)).call());
        }
        for (var target : List.of("metadata.Tag", "metadata.Referenced", "metadata.Mode.ON", "metadata.Nested",
                "metadata.Tag.types", "metadata.Qualifier")) {
            var result = invoke(List.of("--usages", "--exclude-system-modules", "--class-path", output.toString(),
                    "--kind", "method", target));
            assertEquals(0, result.exitCode(), result.error());
            assertTrue(result.output().contains("metadata.Consumer.method"), target + ": " + result.output());
            if (target.equals("metadata.Referenced")) {
                assertTrue(result.output().contains("metadata.Tag.types"), result.output());
                assertTrue(result.output().contains("metadata.Tag.nested"), result.output());
            }
        }
    }

    @Test
    void targetCompletionIsIndependentOfContainingDeclarationKinds() {
        var result = invoke(List.of("__complete", "--system", "none", "--class-path", classes.toString(),
                "--visibility", "all", "--usages", "--kind", "method", "example.Mar"));
        assertEquals(0, result.exitCode(), result.error());
        assertTrue(result.output().contains("example.Marker"), result.output());
    }

    @Test
    void jsonPreservesTheSelectedUsageContext() {
        var text = run(true, "--kind", "method", "--context", "signature");
        var json = run(true, "--kind", "method", "--context", "signature", "--format", "json");
        assertEquals(0, text.exitCode(), text.error());
        assertEquals(0, json.exitCode(), json.error());
        assertTrue(json.output().contains("\"exitCode\":0"), json.output());
        for (var line : textLines(text.output())) {
            assertTrue(json.output().contains("\"content\":\"" + line + "\""), json.output());
        }
        assertFalse(json.output().contains("return Marker.class;"), json.output());
    }

    private static Result run(boolean withSource, String... options) {
        var args = new ArrayList<>(List.of("--usages", "--exclude-system-modules", "--class-path", classes.toString()));
        if (withSource) args.addAll(List.of("--source-path", sources.toString()));
        args.addAll(List.of(options));
        args.add("example.Marker");
        return invoke(args);
    }

    private static List<String> textLines(String output) {
        return output.lines().map(line -> line.substring(line.indexOf(": ") + 2)).toList();
    }

    private static Result invoke(List<String> arguments) {
        var output = new StringWriter();
        var error = new StringWriter();
        var exitCode = new Jist().run(false, new PrintWriter(output), new PrintWriter(error), arguments.toArray(String[]::new));
        return new Result(exitCode, output.toString(), error.toString());
    }

    private record Result(int exitCode, String output, String error) {}
}
