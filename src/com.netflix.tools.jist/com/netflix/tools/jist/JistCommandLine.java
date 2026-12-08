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

import java.util.regex.Pattern;

import com.netflix.tools.jist.CommandLine.Cardinality;
import com.netflix.tools.jist.CommandLine.Completion;
import com.netflix.tools.jist.CommandLine.CompletionRequest;
import com.netflix.tools.jist.CommandLine.ConfigurationException;
import com.netflix.tools.jist.CommandLine.ParsedArguments;
import com.netflix.tools.jist.CommandLine.ToolInvocation;
import com.netflix.tools.jist.CommandLine.ToolOption;

final class JistCommandLine {
    private static final JistCommandLine INSTANCE = new JistCommandLine();

    private final ToolOption classPath = option("--class-path", "PATH", "Where to find unnamed-module classes", "-classpath", "-cp");
    private final ToolOption modulePath = option("--module-path", "PATH", "Where to find application modules", "-p");
    private final ToolOption upgradeModulePath = option("--upgrade-module-path", "PATH", "Modules replacing system or application modules");
    private final ToolOption patchModule = option("--patch-module", "MODULE=PATH", "Patch module classes or sources");
    private final ToolOption sourcePath = option("--source-path", "PATH", "Where to find source files", "-sourcepath");
    private final ToolOption moduleSourcePath = option("--module-source-path", "PATH", "Sources for multiple modules");
    private final ToolOption system = option("--system", "JDK|none", "System module location");
    private final ToolOption excludeApplicationClasses = flag("--exclude-application-classes", "Exclude application classes from searches");
    private final ToolOption excludeSystemModules = flag("--exclude-system-modules", "Exclude system modules from searches");
    private final ToolOption excludePath = option("--exclude-path", "PATH", "Exclude input paths from searches, not resolution");
    private final ToolOption module = option("--module", "MODULE[,MODULE...]", "Selected compilation modules", "-m");
    private final ToolOption addModules = option("--add-modules", "MODULE[,MODULE...]", "Root modules");
    private final ToolOption addExports = option("--add-exports", "MODULE/PACKAGE=TARGET", "Add a module export");
    private final ToolOption addReads = option("--add-reads", "MODULE=TARGET", "Add a module read edge");
    private final ToolOption limitModules = option("--limit-modules", "MODULE[,MODULE...]", "Restrict observable modules");
    private final ToolOption release = option("--release", "RELEASE", "Use Java SE APIs for resolution and attribution; does not select matching JDK source");
    private final ToolOption moduleVersion = option("--module-version", "VERSION", "Set the module version");
    private final ToolOption destination = option("-d", "DIRECTORY", "Write class files to DIRECTORY");
    private final ToolOption enablePreview = flag("--enable-preview", "Enable preview language features");
    private final ToolOption visibility = ToolOption.builder("--visibility")
            .argument("VISIBILITY")
            .choices("public", "protected", "package", "private", "all")
            .description("Include declarations with this visibility")
            .build();
    private final ToolOption kind = ToolOption.builder("--kind")
            .alias("-k")
            .argument("KIND")
            .choices("module", "package", "type", "class", "interface", "enum",
                    "record", "annotation", "method", "field")
            .description("Include symbols of this kind; for --usages, filter containing declarations")
            .build();
    private final ToolOption expression = option("--regexp", "EXPRESSION", "Search declaration names with a regular expression; repeatable", "-e");
    private final ToolOption ignoreCase = flag("--ignore-case", "Ignore case when matching declaration names", "-i");
    private final ToolOption referencedTypes = option("--referenced-types", "TYPE|SOURCE-OR-CLASS-FILE", "List types referenced by a class or source file");
    private final ToolOption usages = flag("--usages", "Find semantic usages of a type or member");
    private final ToolOption subtypes = option("--subtypes", "TYPE", "Find extending or implementing types");
    private final ToolOption supertypes = option("--supertypes", "TYPE", "Find parent types");
    private final ToolOption overrides = option("--overrides", "MEMBER", "Find overriding method declarations");
    private final ToolOption callers = option("--callers", "TYPE-OR-MEMBER", "Find calls to a member or a type's declared executables");
    private final ToolOption callees = option("--callees", "TYPE-OR-MEMBER", "Find calls from a member or a type's declared executables");
    private final ToolOption direct = flag("--direct", "Include only direct relationships");
    private final ToolOption source = ToolOption.builder("--context")
            .alias("-c")
            .hiddenAlias("--source")
            .hiddenAlias("-s")
            .argument("SCOPE")
            .choices("none", "body", "signature", "doc", "definition", "symbol",
                    "type", "unit")
            .description("Show source context at the selected scope")
            .build();
    private final ToolOption color = ToolOption.builder("--color")
            .argument("WHEN")
            .choices("auto", "always", "never")
            .description("Control colored output")
            .build();
    private final ToolOption format = ToolOption.builder("--format")
            .argument("FORMAT")
            .choices("text", "json")
            .description("Select the output format")
            .build();
    private final ToolOption heading = flag("--heading", "Group results under source headings");
    private final ToolOption noHeading = flag("--no-heading", "Keep one complete result per line");
    private final ToolOption listOnly = flag("-l", "Print matching symbols only");
    private final ToolOption showOrigin = flag("--show-origin", "Show the origin of each result");
    private final ToolOption lineNumber = flag("--line-number", "Show source line numbers", "-n");
    private final ToolOption noLineNumber = flag("--no-line-number", "Suppress source line numbers", "-N");
    private final ToolOption breakMatches = flag("--break", "Separate non-consecutive source matches");
    private final ToolOption noBreak = flag("--no-break", "Do not separate non-consecutive source matches");
    private final ToolOption pretty = flag("--pretty", "Use headings and color");
    private final ToolOption help = flag("--help", "Print this help message", "-h", "-?");
    private final CommandLine commandLine = CommandLine.builder()
            .description("Search symbols and semantic relationships in the selected compilation context")
            .options(
                    classPath,
                    modulePath,
                    upgradeModulePath,
                    patchModule,
                    sourcePath,
                    moduleSourcePath,
                    system,
                    excludeApplicationClasses,
                    excludeSystemModules,
                    excludePath,
                    module,
                    addModules,
                    addExports,
                    addReads,
                    limitModules,
                    release,
                    moduleVersion,
                    destination,
                    enablePreview,
                    visibility,
                    kind,
                    expression,
                    ignoreCase,
                    referencedTypes,
                    usages,
                    subtypes,
                    supertypes,
                    overrides,
                    callers,
                    callees,
                    direct,
                    source,
                    color,
                    format,
                    heading,
                    noHeading,
                    listOnly,
                    showOrigin,
                    lineNumber,
                    noLineNumber,
                    breakMatches,
                    noBreak,
                    pretty,
                    help)
            .operand("SYMBOL|SOURCE-OR-CLASS-FILE", "Symbol name or prefix, list-mode wildcard, source file, or class file", Cardinality.ZERO_OR_ONE)
            .workingDirectory()
            .argumentFiles()
            .javaToolOptions()
            .version(Jist.class.getModule())
            .completion()
            .build();

    private JistCommandLine() {}

    static JistCommandLine instance() {
        return INSTANCE;
    }

    int isSupportedOption(String option) {
        return commandLine.isSupportedOption(option);
    }

    OptionalInt runVersion(PrintWriter out, String... arguments) {
        return commandLine.runVersion("jist", out, arguments);
    }

    OptionalInt runCompletion(PrintWriter out, PrintWriter err,
            Function<CompletionRequest, List<Completion>> completer, Path workingDirectory,
            String... arguments) {
        try {
            return commandLine.runCompletion(out, err, request -> {
                var prepared = commandLine.prepare("jist", request.invocation(), err);
                return completer.apply(new CompletionRequest(prepared, request.current()));
            }, new ToolInvocation(workingDirectory, List.of(arguments)));
        } catch (ConfigurationException e) {
            err.println("Error: " + parseMessage(e.getMessage()));
            return OptionalInt.of(1);
        }
    }

    List<Completion> complete(CompletionRequest request) {
        return commandLine.complete(request);
    }

    boolean completesOptionValue(CompletionRequest request) {
        var arguments = request.invocation().arguments();
        if (arguments.isEmpty()) {
            return false;
        }
        int optionsEnd = arguments.lastIndexOf("--");
        if (optionsEnd >= 0) {
            return false;
        }
        return commandLine.isSupportedOption(arguments.getLast()) > 0;
    }

    Set<SymbolKind> relationshipCompletionKinds(CompletionRequest request) {
        var arguments = request.invocation().arguments();
        if (arguments.isEmpty() || arguments.contains("--")) {
            return Set.of();
        }
        var option = arguments.getLast();
        if (overrides.names().contains(option) || callers.names().contains(option) || callees.names().contains(option)) {
            return Set.of(SymbolKind.METHOD);
        }
        return subtypes.names().contains(option) || supertypes.names().contains(option)
                ? Set.of(SymbolKind.TYPE)
                : Set.of();
    }

    Options parse(String... arguments) throws ToolException {
        try {
            return parse(commandLine.parse(arguments));
        } catch (ConfigurationException e) {
            throw new ToolException(1, parseMessage(e.getMessage()));
        } catch (IllegalArgumentException e) {
            throw new ToolException(1, parseMessage(e.getMessage()));
        }
    }

    Options parse(Path workingDirectory, PrintWriter diagnostics, String... arguments) throws ToolException {
        try {
            return parse(commandLine.parse("jist", new ToolInvocation(workingDirectory, List.of(arguments)),
                    diagnostics));
        } catch (ConfigurationException e) {
            throw new ToolException(1, parseMessage(e.getMessage()));
        } catch (IllegalArgumentException e) {
            throw new ToolException(1, parseMessage(e.getMessage()));
        }
    }

    private Options parse(ParsedArguments parsed) throws ToolException {
        String target = parsed.operands().isEmpty() ? null : parsed.operands().getFirst();
        if (target != null && target.contains("::")) {
            throw new ToolException(1, "Invalid symbol target '" + target + "'; use '.' between a type and member");
        }

        var kinds = new LinkedHashSet<SymbolKind>();
        for (String value : parsed.values(kind)) {
            kinds.add(SymbolKind.parse(value));
        }
        String selectedSource = last(parsed, source);
        SourceScope sourceScope = selectedSource == null ? null : SourceScope.parse(selectedSource);
        var selectedVisibility = Visibility.parse(parsed.values(visibility));
        ColorMode colorMode = ColorMode.AUTO;
        Boolean selectedHeading = null;
        boolean selectedLineNumber = true;
        boolean selectedBreakMatches = false;
        var colorValues = parsed.values(color).iterator();
        for (ToolOption occurrence : parsed.optionOccurrences()) {
            if (occurrence == color) {
                colorMode = ColorMode.parse(colorValues.next());
            } else if (occurrence == heading) {
                selectedHeading = Boolean.TRUE;
            } else if (occurrence == noHeading) {
                selectedHeading = Boolean.FALSE;
            } else if (occurrence == lineNumber) {
                selectedLineNumber = true;
            } else if (occurrence == noLineNumber) {
                selectedLineNumber = false;
            } else if (occurrence == breakMatches) {
                selectedBreakMatches = true;
            } else if (occurrence == noBreak) {
                selectedBreakMatches = false;
            } else if (occurrence == pretty) {
                colorMode = ColorMode.ALWAYS;
                selectedHeading = Boolean.TRUE;
            }
        }

        return new Options(
                last(parsed, classPath),
                last(parsed, sourcePath),
                last(parsed, modulePath),
                last(parsed, upgradeModulePath),
                parsed.values(patchModule),
                parsed.values(moduleSourcePath),
                target,
                parsed.values(expression).stream()
                        .map(value -> Pattern.compile(value, parsed.contains(ignoreCase)
                                ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0))
                        .toList(),
                parsed.contains(ignoreCase),
                last(parsed, system),
                parsed.contains(excludeApplicationClasses),
                parsed.contains(excludeSystemModules),
                last(parsed, excludePath),
                last(parsed, release),
                last(parsed, module),
                merge(parsed.values(addModules)),
                parsed.values(addExports),
                parsed.values(addReads),
                last(parsed, limitModules),
                selectedVisibility,
                Set.copyOf(kinds),
                parsed.contains(usages),
                parsed.values(subtypes),
                parsed.values(supertypes),
                parsed.values(overrides),
                parsed.values(callers),
                parsed.values(callees),
                last(parsed, referencedTypes),
                parsed.contains(direct),
                sourceScope,
                colorMode,
                Optional.ofNullable(last(parsed, format)).map(OutputFormat::parse).orElse(OutputFormat.TEXT),
                selectedHeading,
                parsed.contains(listOnly),
                parsed.contains(showOrigin),
                selectedLineNumber,
                selectedBreakMatches,
                parsed.contains(help));
    }

    private static String last(ParsedArguments parsed, ToolOption option) {
        List<String> values = parsed.values(option);
        return values.isEmpty() ? null : values.getLast();
    }

    private static String merge(List<String> values) {
        return values.isEmpty() ? null : String.join(",", values);
    }

    private static String parseMessage(String message) {
        int requires = message.indexOf(" requires ");
        return requires < 0 ? message : message.substring(0, requires) + " requires a value";
    }

    private static ToolOption flag(String name, String description, String... aliases) {
        return ToolOption.flag(name, description, aliases);
    }

    private static ToolOption option(String name, String argument, String description,
            String... aliases) {
        return ToolOption.option(name, argument, description, aliases);
    }
}
