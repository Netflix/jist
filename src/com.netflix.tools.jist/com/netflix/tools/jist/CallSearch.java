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

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePathScanner;

final class CallSearch implements Closeable {
    private final Options options;
    private final SearchEnvironment environment;
    private final JavaAnalysis analysis;
    private final Map<String, Set<String>> visiblePackages;
    private final boolean readsUnnamed;
    private final Set<String> selectedModules;
    private final Set<String> incoming = new HashSet<>();
    private final Set<String> outgoing = new HashSet<>();
    private final Set<String> finalOwners = new HashSet<>();
    private final Set<String> emitted = new HashSet<>();
    private final Set<String> sourceLines = new HashSet<>();

    private CallSearch(Options options, SearchEnvironment environment, JavaAnalysis analysis) throws IOException, ToolException {
        this.options = options;
        this.environment = environment;
        this.analysis = analysis;
        var modules = environment.modules();
        var packages = new HashMap<>(modules.applicationPackages());
        packages.putAll(modules.systemPackages());
        this.visiblePackages = Map.copyOf(packages);
        this.readsUnnamed = SearchEnvironment.readsUnnamedModule(options);
        this.selectedModules = Set.copyOf(SearchEnvironment.selectedModules(options));
    }

    static CallSearch open(Options options, SearchEnvironment environment) throws IOException, ToolException {
        environment.prepareClassPath();
        var analysis = JavaAnalysis.open(options, environment, List.of());
        try {
            var search = new CallSearch(options, environment, analysis);
            search.select(options.callers(), search.incoming);
            search.select(options.callees(), search.outgoing);
            return search;
        } catch (IOException | ToolException | RuntimeException | Error e) {
            analysis.close();
            throw e;
        }
    }

    private void select(List<String> targets, Set<String> selected) throws IOException, ToolException {
        for (var target : targets) {
            boolean found = false;
            for (var selection : SymbolTargets.resolve(options, environment, target, Set.of(SymbolKind.TYPE, SymbolKind.METHOD), true)) {
                found |= select(selection, selected);
            }
            if (!found) {
                throw ToolException.notFound("Executable not found: " + target);
            }
        }
    }

    private boolean select(SymbolSelection selection, Set<String> selected)
            throws IOException, ToolException {
        var type = analysis.resolveType(selection.path());
        var member = selection.member();
        boolean found = false;
        var members = member == null || member.equals("new")
                ? type.getEnclosedElements()
                : analysis.elements().getAllMembers(type);
        for (var element : members) {
            if (element instanceof ExecutableElement method && matches(member, method)) {
                selected.add(analysis.key(method));
                var owner = (TypeElement) method.getEnclosingElement();
                if (owner.getModifiers().contains(Modifier.FINAL)) {
                    finalOwners.add(owner.getQualifiedName().toString());
                }
                found = true;
            }
        }
        return found;
    }

    private static boolean matches(String member, ExecutableElement method) {
        if (member == null) return true;
        if (member.equals("new")) return method.getKind() == ElementKind.CONSTRUCTOR;
        return method.getSimpleName().contentEquals(member);
    }

    private boolean mayMatchIncoming(String owner, String methodName) {
        return incoming.stream().anyMatch(key -> {
            int separator = key.indexOf('#');
            if (!key.startsWith("#" + methodName + "(", separator)) return false;
            if (key.startsWith(owner + "#")) return true;
            return !methodName.equals("<init>") && !finalOwners.contains(key.substring(0, separator));
        });
    }

    void search(PrintWriter out) throws IOException, ToolException {
        try (var sources = environment.sources()) {
            sources.prepareOrdinarySources();
            var needles = new HashSet<String>();
            for (var key : incoming) {
                int separator = key.indexOf('#');
                var name = key.substring(separator + 1, key.indexOf('('));
                needles.add(name.equals("<init>") ? key.substring(0, separator).replace('.', '/') : name);
            }
            for (var key : outgoing) {
                needles.add(key.substring(0, key.indexOf('#')).replace('.', '/'));
            }
            CompiledInputs.scan(options, environment, (input, size) -> {
                var bytes = CompiledInputs.readAllBytes(input, size);
                return mentionsTarget(bytes, needles) ? bytes : null;
            }, (bytes, location) -> compiled(bytes, location, sources, out));
            var candidates = new LinkedHashMap<URI, SourceCandidate>();
            for (var root : sources.explicitPaths()) {
                if (!environment.searches(root)) continue;
                try (var files = Files.walk(root)) {
                    var iterator = files.filter(path -> path.toString().endsWith(".java"))
                            .filter(path -> !path.getFileName().toString().equals("module-info.java")).iterator();
                    while (iterator.hasNext()) {
                        var file = iterator.next();
                        if (!environment.includesSource(root, file)) continue;
                        var bytes = Files.readAllBytes(file);
                        if (mayContainSelectedCall(new String(bytes, StandardCharsets.UTF_8))) {
                            candidates.putIfAbsent(file.toUri(), new SourceCandidate(file, bytes));
                        }
                    }
                }
            }
            source(candidates, out);
        }
    }

    private boolean visible(JavaAnalysis context, ExecutableElement method, boolean source) {
        var visibility = options.visibility() != null ? options.visibility() : source ? Visibility.ALL : Visibility.LIBRARY;
        return visibleOwner(context, (TypeElement) method.getEnclosingElement())
                && visibility.visibleModifiers(method.getModifiers(), false);
    }

    private boolean visibleOwner(JavaAnalysis context, TypeElement owner) {
        var module = context.elements().getModuleOf(owner);
        if (module == null || module.isUnnamed()) {
            if (!readsUnnamed) return false;
        } else if (!selectedModules.contains(module.getQualifiedName().toString())) {
            var packages = visiblePackages.getOrDefault(module.getQualifiedName().toString(), Set.of());
            if (!packages.contains(context.elements().getPackageOf(owner).getQualifiedName().toString())) return false;
        }
        return true;
    }

    private boolean edge(JavaAnalysis context, ExecutableElement caller, ExecutableElement callee,
            String unit, String file, String origin, int line, String site, boolean source, PrintWriter out) {
        boolean callerMatch = incoming.contains(context.key(callee)) && visible(context, caller, source);
        boolean calleeMatch = outgoing.contains(context.key(caller)) && visible(context, callee, source);
        return edge(context.key(caller), context.signature(caller), context, callee,
                callerMatch, calleeMatch, unit, file, origin, line, site, out);
    }

    private boolean edge(String callerKey, String callerSignature, JavaAnalysis context, ExecutableElement callee,
            boolean callerMatch, boolean calleeMatch, String unit, String file, String origin, int line,
            String site, PrintWriter out) {
        if (!callerMatch && !calleeMatch) return false;
        var calleeKey = context.key(callee);
        if (options.listOnly()) {
            if (callerMatch) symbol(callerKey, callerSignature, origin, out);
            if (calleeMatch && emitted.add(calleeKey) && out instanceof Output.SymbolOutput output) {
                try {
                    output.symbol(SymbolKind.METHOD, context.signature(callee),
                            context.typeLocation((TypeElement) callee.getEnclosingElement()), null);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return true;
        }
        if (!emitted.add(origin + ":" + site + ":" + callerKey + ":" + calleeKey)) {
            return true;
        }
        if (out instanceof Output.OriginOutput output) {
            output.classOrigin(unit, origin);
            if (file != null) output.sourceOrigin(unit, file, origin);
        }
        var prefix = file != null && line > 0 ? unit + "(" + file + ":" + line + "): " : unit + ": ";
        var calleeSignature = context.signature(callee);
        if (out instanceof Output.CallOutput output) output.call(callerSignature, calleeSignature);
        out.println(prefix + callerSignature + " -> " + calleeSignature);
        return true;
    }

    private void symbol(String key, String signature, String origin, PrintWriter out) {
        if (emitted.add(key) && out instanceof Output.SymbolOutput output) {
            output.symbol(SymbolKind.METHOD, signature, origin);
        }
    }

    private boolean mayContainSelectedCall(String source) {
        for (var key : incoming) {
            if (source.contains(sourceNeedle(key))) return true;
        }
        for (var key : outgoing) {
            if (source.contains(sourceNeedle(key))) return true;
        }
        return false;
    }

    private static String sourceNeedle(String key) {
        int memberStart = key.indexOf('#') + 1;
        int memberEnd = key.indexOf('(', memberStart);
        var member = key.substring(memberStart, memberEnd);
        if (!member.equals("<init>")) return member;
        int ownerEnd = memberStart - 1;
        return key.substring(key.lastIndexOf('.', ownerEnd - 1) + 1, ownerEnd);
    }

    private void source(Map<URI, SourceCandidate> candidates, PrintWriter out) throws IOException, ToolException {
        if (candidates.isEmpty()) return;
        try (var context = JavaAnalysis.open(options, environment,
                candidates.values().stream().map(SourceCandidate::file).toList())) {
            for (var unit : context.units()) {
                var candidate = candidates.get(unit.getSourceFile().toUri());
                if (candidate == null) continue;
                var file = candidate.file();
                var positions = context.trees().getSourcePositions();
                new TreePathScanner<Void, ExecutableElement>() {

                    @Override
                    public Void visitClass(ClassTree tree, ExecutableElement caller) {
                        var element = context.trees().getElement(getCurrentPath());
                        if (element instanceof TypeElement type
                                && (type.getNestingKind() == NestingKind.LOCAL || type.getNestingKind() == NestingKind.ANONYMOUS)) return null;
                        return super.visitClass(tree, null);
                    }

                    @Override
                    public Void visitMethod(MethodTree tree, ExecutableElement caller) {
                        var element = context.trees().getElement(getCurrentPath());
                        super.visitMethod(tree, element instanceof ExecutableElement method ? method : null);
                        return null;
                    }

                    private void invocation(Tree tree, ExecutableElement caller) {
                        if (caller == null) return;
                        var element = context.trees().getElement(getCurrentPath());
                        if (!(element instanceof ExecutableElement callee)) return;
                        long position = positions.getStartPosition(unit, tree);
                        long end = positions.getEndPosition(unit, tree);
                        if (position < 0 || end < 0) return;
                        int line = (int) unit.getLineMap().getLineNumber(position);
                        var owner = (TypeElement) caller.getEnclosingElement();
                        while (owner.getEnclosingElement() instanceof TypeElement parent) owner = parent;
                        var name = owner.getQualifiedName().toString();
                        var fileName = file.getFileName().toString();
                        var origin = file.toUri().toString();
                        if (edge(context, caller, callee, name, fileName, origin, line,
                                Long.toString(position), true, out)) {
                            enrich(name, fileName, new SourceUnit(origin,
                                    candidate.bytes(), true, file, null), line, out);
                        }
                    }

                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree tree, ExecutableElement caller) {
                        invocation(tree, caller);
                        return super.visitMethodInvocation(tree, caller);
                    }

                    @Override
                    public Void visitNewClass(NewClassTree tree, ExecutableElement caller) {
                        invocation(tree, caller);
                        return super.visitNewClass(tree, caller);
                    }
                }.scan(unit, null);
            }
            context.checkDiagnostics();
        }
    }

    private record SourceCandidate(Path file, byte[] bytes) {}

    private static boolean mentionsTarget(byte[] bytes, Set<String> needles) {
        var constants = new String(bytes, StandardCharsets.ISO_8859_1);
        for (var needle : needles) {
            if (constants.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private void compiled(byte[] bytes, Supplier<String> origin, SourceLookup sources, PrintWriter out)
            throws IOException, ToolException {
        var model = ClassFile.of().parse(bytes);
        var internal = model.thisClass().asInternalName();
        var name = SearchEnvironment.listedClassName(internal + ".class");
        if (name == null || internal.equals("module-info") || sources.hasOrdinarySource(model)) return;
        var lambdas = new HashMap<String, MethodModel>();
        for (var method : model.methods()) {
            if (method.code().isEmpty()) continue;
            for (var element : method.code().orElseThrow()) {
                if (element instanceof InvokeDynamicInstruction dynamic) {
                    for (var argument : dynamic.bootstrapArgs()) {
                        if (argument instanceof DirectMethodHandleDesc handle && handle.methodName().startsWith("lambda$")
                                && handle.owner().descriptorString().equals("L" + internal + ";")) {
                            lambdas.put(handle.methodName() + handle.lookupDescriptor(), method);
                        }
                    }
                }
            }
        }
        String location = null;
        for (var method : model.methods()) {
            var lexical = method;
            var visited = new HashSet<MethodModel>();
            while (lexical.flags().has(AccessFlag.SYNTHETIC) && visited.add(lexical)) {
                var parent = lambdas.get(lexical.methodName().stringValue() + lexical.methodType().stringValue());
                if (parent == null) break;
                lexical = parent;
            }
            if (lexical.flags().has(AccessFlag.SYNTHETIC) || lexical.methodName().stringValue().equals("<clinit>") || method.code().isEmpty()) continue;
            var code = method.code().orElseThrow();
            var callerKey = name + "#" + lexical.methodName().stringValue() + lexical.methodType().stringValue();
            var visibility = options.visibility() != null ? options.visibility() : Visibility.LIBRARY;
            int bci = 0;
            for (var element : code) {
                if (!(element instanceof Instruction instruction)) continue;
                if (instruction instanceof InvokeInstruction invoke) {
                    var owner = invoke.owner().asInternalName().replace('/', '.').replace('$', '.');
                    var methodName = invoke.name().stringValue();
                    var callerPrefix = name + "#" + lexical.methodName().stringValue();
                    if (mayMatchIncoming(owner, methodName)
                            || outgoing.stream().anyMatch(key -> key.startsWith(callerPrefix + "("))) {
                        var callee = analysis.method(owner, methodName, invoke.type().stringValue());
                        if (!incoming.contains(analysis.key(callee)) && outgoing.stream().noneMatch(key -> key.startsWith(callerPrefix + "("))) {
                            bci += instruction.sizeInBytes();
                            continue;
                        }
                        var callerOwner = analysis.elements().getTypeElement(name);
                        if (callerOwner == null) {
                            throw new ToolException(2, "Cannot resolve caller type: " + name);
                        }
                        boolean callerMatch = incoming.contains(analysis.key(callee))
                                && visibleOwner(analysis, callerOwner) && visibility.visible(lexical.flags());
                        boolean calleeMatch = outgoing.contains(callerKey) && visible(analysis, callee, false);
                        var sourceFile = model.findAttribute(Attributes.sourceFile()).map(value -> value.sourceFile().stringValue()).orElse(null);
                        int packageEnd = internal.lastIndexOf('/');
                        var unit = packageEnd < 0 ? "" : internal.substring(0, packageEnd + 1).replace('/', '.');
                        unit += sourceFile == null ? internal.substring(packageEnd + 1).split("\\$")[0] : sourceFile.replaceFirst("\\.java$", "");
                        int line = line(code, bci);
                        if (location == null) {
                            location = origin.get();
                        }
                        if (edge(callerKey, compiledSignature(name, lexical), analysis, callee,
                                callerMatch, calleeMatch, unit, sourceFile, location, line,
                                method.methodName().stringValue() + method.methodType().stringValue() + ":" + bci, out)
                                && enrichedSource()) {
                            int slash = internal.lastIndexOf('/');
                            var relative = (slash < 0 ? "" : internal.substring(0, slash + 1)) + sourceFile;
                            enrich(unit, sourceFile, sources.find(relative, location, internal + ".class"), line, out);
                        }
                    }
                }
                bci += instruction.sizeInBytes();
            }
        }
    }

    private static String compiledSignature(String owner, MethodModel method) {
        var name = method.methodName().stringValue();
        var descriptor = MethodTypeDesc.ofDescriptor(method.methodType().stringValue());
        return Arrays.stream(descriptor.parameterArray())
                .map(type -> qualifiedType(type.descriptorString()))
                .collect(Collectors.joining(",", owner + "." + (name.equals("<init>") ? "new" : name) + "(", ")"));
    }

    private static String qualifiedType(String descriptor) {
        int dimensions = 0;
        while (descriptor.charAt(dimensions) == '[') dimensions++;
        var component = descriptor.substring(dimensions);
        var name = component.startsWith("L")
                ? component.substring(1, component.length() - 1).replace('/', '.').replace('$', '.')
                : java.lang.constant.ClassDesc.ofDescriptor(component).displayName();
        return name + "[]".repeat(dimensions);
    }

    private boolean enrichedSource() {
        return !options.listOnly() && options.source() != SourceScope.NONE && options.source() != SourceScope.SIGNATURE;
    }

    private void enrich(String unit, String file, SourceUnit source, int line, PrintWriter out) {
        if (!enrichedSource()) return;
        if (source == null) {
            if (out instanceof Output.SourceWarningOutput warnings) warnings.sourceUnavailable(unit);
            return;
        }
        var model = SourceModel.parse(source.bytes());
        var span = SourceModel.SourceSpan.lines(line, line);
        if (options.source() == SourceScope.UNIT) {
            span = SourceModel.SourceSpan.lines(1, model.contentLineCount());
        } else if (options.source() != SourceScope.BODY && source.javaSource()) {
            var attributions = model.structure(file, Visibility.ALL, true).attribution();
            var candidates = attributions.entrySet().stream()
                    .filter(entry -> options.source() != SourceScope.TYPE || !entry.getKey().contains("#"))
                    .map(Map.Entry::getValue)
                    .filter(value -> value.declaration().present() && value.declaration().startLine() <= line && line <= value.declaration().endLine());
            var comparator = Comparator.comparingInt((SourceModel.Attribution value) -> value.declaration().endLine() - value.declaration().startLine());
            var selected = (options.source() == SourceScope.TYPE ? candidates.max(comparator) : candidates.min(comparator)).orElse(null);
            if (selected != null) {
                span = options.source() == SourceScope.DOC ? selected.signature() : selected.declaration();
                if (selected.documentation().present()) {
                    span = SourceModel.SourceSpan.lines(selected.documentation().startLine(), span.endLine());
                }
            }
        }
        if (!span.present()) return;
        for (int n = span.startLine(); n <= span.endLine() && n <= model.contentLineCount(); n++) {
            if (sourceLines.add(source.origin() + ":" + n)) {
                DeclarationSearch.printSourceLine(out, unit, file, source.origin(), n, model.line(n));
            }
        }
    }

    private static int line(CodeModel code, int bci) {
        int line = -1;
        int start = -1;
        var table = code.findAttribute(Attributes.lineNumberTable()).orElse(null);
        if (table != null) {
            for (var entry : table.lineNumbers()) {
                if (entry.startPc() <= bci && entry.startPc() >= start) {
                    start = entry.startPc();
                    line = entry.lineNumber();
                }
            }
        }
        return line;
    }

    @Override
    public void close() throws IOException {
        analysis.close();
    }
}
