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

import java.lang.classfile.ClassModel;
import java.util.regex.Pattern;

import com.sun.source.tree.ClassTree;

public record Options(
        String classPath,
        String sourcePath,
        String modulePath,
        String upgradeModulePath,
        List<String> patchModules,
        List<String> moduleSourcePaths,
        String target,
        List<Pattern> expressions,
        boolean ignoreCase,
        String system,
        boolean excludeApplicationClasses,
        boolean excludeSystemModules,
        String excludePath,
        String release,
        String module,
        String addModules,
        List<String> addExports,
        List<String> addReads,
        String limitModules,
        Visibility visibility,
        Set<SymbolKind> kinds,
        boolean usages,
        List<String> subtypes,
        List<String> supertypes,
        List<String> overrides,
        List<String> callers,
        List<String> callees,
        String referencedTypes,
        boolean direct,
        SourceScope source,
        ColorMode color,
        OutputFormat format,
        Boolean heading,
        boolean listOnly,
        boolean showOrigin,
        boolean lineNumber,
        boolean breakMatches,
        boolean help) {

    boolean calls() {
        return !callers.isEmpty() || !callees.isEmpty();
    }

    boolean hierarchy() {
        return !subtypes.isEmpty() || !supertypes.isEmpty() || !overrides.isEmpty();
    }

    boolean relationships() {
        return hierarchy() || calls();
    }

    boolean listsMethods() {
        return kinds.contains(SymbolKind.METHOD);
    }

    boolean listsFields() {
        return kinds.contains(SymbolKind.FIELD);
    }

    boolean listsModules() {
        return kinds.contains(SymbolKind.MODULE);
    }

    boolean listsPackages() {
        return kinds.contains(SymbolKind.PACKAGE);
    }

    boolean listsTypes() {
        return kinds.isEmpty() || kinds.contains(SymbolKind.TYPE) || kinds.stream().anyMatch(SymbolKind::isType);
    }

    boolean listsOnlyTypes() {
        return listsOnlyTypes(kinds);
    }

    static boolean listsOnlyTypes(Set<SymbolKind> kinds) {
        return !kinds.isEmpty() && kinds.stream().allMatch(SymbolKind::isType);
    }

    boolean listsType(ClassModel model) {
        return kinds.isEmpty() || kinds.contains(SymbolKind.TYPE) || listsType(SymbolKind.classKind(model));
    }

    boolean listsType(SymbolKind kind) {
        return kind != null && (kinds.isEmpty() || kinds.contains(SymbolKind.TYPE) || kinds.contains(kind));
    }

    boolean listsType(ClassTree tree) {
        if (kinds.isEmpty()) {
            return true;
        }
        return kinds.stream().anyMatch(kind -> kind.matches(tree));
    }

    boolean requiresClassModel(String className) {
        return listsTypes()
                || listsMethods()
                || listsFields()
                || listsPackages() && (className.equals("package-info") || className.endsWith(".package-info"))
                || listsModules() && className.equals("module-info");
    }

    Options withKinds(Set<SymbolKind> selectedKinds) {
        return withTargetAndKinds(target, selectedKinds);
    }

    Options targetSearch(String selectedTarget, Set<SymbolKind> selectedKinds) {
        return new Options(
                classPath,
                sourcePath,
                modulePath,
                upgradeModulePath,
                patchModules,
                moduleSourcePaths,
                selectedTarget,
                List.of(),
                false,
                system,
                false,
                false,
                null,
                release,
                module,
                addModules,
                addExports,
                addReads,
                limitModules,
                Visibility.ALL,
                Set.copyOf(selectedKinds),
                usages,
                subtypes,
                supertypes,
                overrides,
                callers,
                callees,
                referencedTypes,
                direct,
                source,
                color,
                format,
                heading,
                listOnly,
                showOrigin,
                lineNumber,
                breakMatches,
                help);
    }

    Options withSource(SourceScope selectedSource) {
        return new Options(
                classPath,
                sourcePath,
                modulePath,
                upgradeModulePath,
                patchModules,
                moduleSourcePaths,
                target,
                expressions,
                ignoreCase,
                system,
                excludeApplicationClasses,
                excludeSystemModules,
                excludePath,
                release,
                module,
                addModules,
                addExports,
                addReads,
                limitModules,
                visibility,
                kinds,
                usages,
                subtypes,
                supertypes,
                overrides,
                callers,
                callees,
                referencedTypes,
                direct,
                selectedSource,
                color,
                format,
                heading,
                listOnly,
                showOrigin,
                lineNumber,
                breakMatches,
                help);
    }

    Options withTargetAndKinds(String selectedTarget, Set<SymbolKind> selectedKinds) {
        return new Options(
                classPath,
                sourcePath,
                modulePath,
                upgradeModulePath,
                patchModules,
                moduleSourcePaths,
                selectedTarget,
                expressions,
                ignoreCase,
                system,
                excludeApplicationClasses,
                excludeSystemModules,
                excludePath,
                release,
                module,
                addModules,
                addExports,
                addReads,
                limitModules,
                visibility,
                Set.copyOf(selectedKinds),
                usages,
                subtypes,
                supertypes,
                overrides,
                callers,
                callees,
                referencedTypes,
                direct,
                source,
                color,
                format,
                heading,
                listOnly,
                showOrigin,
                lineNumber,
                breakMatches,
                help);
    }

    public static Options parse(String[] args) throws ToolException {
        return JistCommandLine.instance().parse(args);
    }

    static void printUsage(PrintWriter out) {
        out
                .print("""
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
                """);
        out.flush();
    }
}
