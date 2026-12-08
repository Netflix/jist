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

package com.netflix.tools.jist;

import module java.base;

import javax.lang.model.element.ModuleElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.util.JavacTask;

/** Reads release-selected platform descriptors through javac's public model APIs. */
final class ReleasePlatform {
    private static final Map<String, Map<String, ModuleDescriptor>> MODULES = new ConcurrentHashMap<>();

    private ReleasePlatform() {}

    static Map<String, ModuleDescriptor> modules(String release) throws IOException {
        try {
            return MODULES.computeIfAbsent(release, _ -> {
                try {
                    return load(release);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    private static Map<String, ModuleDescriptor> load(String release) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            // An empty unit initializes the platform without compiling project code.
            var source = new SimpleJavaFileObject(URI.create("string:///Platform.java"), JavaFileObject.Kind.SOURCE) {
                @Override
                public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return "";
                }
            };
            var task = (JavacTask) compiler.getTask(null, manager, diagnostics,
                    List.of("--release", release, "--add-modules", "ALL-SYSTEM", "-proc:none", "-Xlint:-incubating"),
                    null, List.of(source));
            try {
                task.analyze();
                var descriptors = new LinkedHashMap<String, ModuleDescriptor>();
                for (var module : task.getElements().getAllModuleElements()) {
                    if (module.isUnnamed()) continue;
                    var descriptor = descriptor(module);
                    descriptors.put(descriptor.name(), descriptor);
                }
                for (var diagnostic : diagnostics.getDiagnostics()) {
                    if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                        throw new IOException(diagnostic.getMessage(Locale.ROOT));
                    }
                }
                return Map.copyOf(descriptors);
            } finally {
                // Completing the empty task closes javac's release-platform file manager.
                task.generate();
            }
        }
    }

    private static ModuleDescriptor descriptor(ModuleElement module) {
        var name = module.getQualifiedName().toString();
        var builder = module.isOpen() ? ModuleDescriptor.newOpenModule(name) : ModuleDescriptor.newModule(name);
        for (var directive : module.getDirectives()) {
            switch (directive) {
                case ModuleElement.RequiresDirective requires -> {
                    var modifiers = EnumSet.noneOf(ModuleDescriptor.Requires.Modifier.class);
                    if (requires.isStatic()) modifiers.add(ModuleDescriptor.Requires.Modifier.STATIC);
                    if (requires.isTransitive()) modifiers.add(ModuleDescriptor.Requires.Modifier.TRANSITIVE);
                    builder.requires(modifiers, requires.getDependency().getQualifiedName().toString());
                }
                case ModuleElement.ExportsDirective exports -> {
                    var packageName = exports.getPackage().getQualifiedName().toString();
                    var targets = exports.getTargetModules();
                    if (targets == null) builder.exports(packageName);
                    else builder.exports(packageName, moduleNames(targets));
                }
                case ModuleElement.OpensDirective opens -> {
                    var packageName = opens.getPackage().getQualifiedName().toString();
                    var targets = opens.getTargetModules();
                    if (targets == null) builder.opens(packageName);
                    else builder.opens(packageName, moduleNames(targets));
                }
                // Service binding is not part of compilation graph resolution.
                default -> {}
            }
        }
        return builder.build();
    }

    private static Set<String> moduleNames(List<? extends ModuleElement> modules) {
        return modules.stream().map(module -> module.getQualifiedName().toString()).collect(Collectors.toSet());
    }
}
